package com.neiropay.seeker;

import android.util.Base64;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import com.neovisionaries.ws.client.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.*;
import org.json.JSONObject;

/** One authenticated outbound link. Only stock public Kora calls can cross it. */
final class Relay implements AutoCloseable {
    interface Status { void update(String state); }
    static final Set<String> METHODS = Set.of("liveness", "getVersion", "getConfig", "getBlockhash", "getPayerSigner", "getSupportedTokens", "estimateTransactionFee", "signTransaction", "signAndSendTransaction");
    private static final Set<String> FAST_METHODS = Set.of("liveness", "getVersion", "getConfig", "getPayerSigner", "getSupportedTokens");
    final String origin, payer, token;
    final Callable<Object> readListing;
    final boolean sharedRoutes;
    final int koraPort;
    final Runnable onNetworkReady;
    final Earnings earnings;
    volatile boolean payments;
    interface MembershipCheck { boolean allows(Relay source) throws Exception; }
    private final MembershipCheck membershipCheck;
    synchronized void setPayments(boolean allowed) { if (payments != allowed) { payments = allowed; dropSocket(); } }
    static final String DEFAULT_ORIGIN = "https://relay.neiropay.com";
    static String savedOrigin(String value) {
        if (value == null || value.isEmpty() || value.equals("NeiroPay")) return DEFAULT_ORIGIN;
        String normalized = origin(value);
        if (normalized.equals("https://seeker.neiropay.com")
            || (normalized.startsWith("https://op-") && normalized.endsWith(".neiropay.com"))) {
            return DEFAULT_ORIGIN;
        }
        return normalized;
    }
    static String publicUrl(String origin, byte[] address, boolean sharedRoutes) {
        if (sharedRoutes || DEFAULT_ORIGIN.equals(origin)) return origin + "/" + MainActivity.base58(address);
        return publicUrl(origin, address);
    }
    static String publicUrl(String origin, byte[] address) {
        if (DEFAULT_ORIGIN.equals(origin)) return origin + "/" + MainActivity.base58(address);
        return origin + "/kora/" + MainActivity.base58(address);
    }

    final OperatorKey key;
    final RelayIdentity identity;
    final Status status;
    final Thread thread;
    final ConnectivityManager network;
    private final Object reconnectLock = new Object();
    private boolean wakeReconnect;
    private void wakeUp() {
        synchronized (reconnectLock) {
            wakeReconnect = true;
            reconnectLock.notifyAll();
        }
    }
    final ConnectivityManager.NetworkCallback networkChange = new ConnectivityManager.NetworkCallback() {
        private Network previous;
        private boolean seenNetwork;
        public void onAvailable(Network n) {
            boolean recovered = seenNetwork && (previous == null || !previous.equals(n));
            if (previous != null && !previous.equals(n)) dropSocket();
            previous = n;
            seenNetwork = true;
            wakeUp();
            if (recovered && onNetworkReady != null) onNetworkReady.run();
        }
        public void onLost(Network n) {
            if (n.equals(previous)) { previous = null; dropSocket(); }
        }
    };
    void dropSocket() { WebSocket ws = current; if (ws != null) try { ws.getSocket().close(); } catch (Exception ignored) {} }

    final ExecutorService fastCalls = Executors.newFixedThreadPool(4);
    final ExecutorService signCalls = Executors.newFixedThreadPool(8);
    final Semaphore fastSlots = new Semaphore(8);
    final Semaphore signSlots = new Semaphore(16);
    volatile boolean stopped;
    volatile WebSocket current;
    static String origin(String input) {
        if (input.isEmpty()) return "";
        URI u = URI.create(input);
        if (!"https".equals(u.getScheme()) || u.getHost() == null || u.getUserInfo() != null || u.getRawQuery() != null || u.getFragment() != null ||
           !(u.getPath().isEmpty() || u.getPath().equals("/")) || u.getPort() > 65535 || u.getPort() == 0)
            throw new IllegalArgumentException("Enter an HTTPS relay origin without a path or credentials.");
        return "https://" + u.getHost().toLowerCase(java.util.Locale.ROOT) + (u.getPort() < 0 || u.getPort() == 443 ? "" : ":" + u.getPort());
    }
    Relay(Context context, String origin, OperatorKey key, RelayIdentity identity, String token, int koraPort, boolean payments, boolean sharedRoutes, Status status, Runnable onNetworkReady, MembershipCheck membershipCheck, Callable<Object> readListing) {
        this.identity = identity;
        this.readListing = readListing;
        this.membershipCheck = membershipCheck;
        this.sharedRoutes = sharedRoutes; this.payments = payments; this.origin = origin; this.key = key; this.token = token; this.koraPort = koraPort; this.status = status; this.onNetworkReady = onNetworkReady; this.payer = MainActivity.base58(key.address); this.earnings = Earnings.get(context);
        network = context.getSystemService(ConnectivityManager.class); network.registerDefaultNetworkCallback(networkChange);
        thread = new Thread(this::run, "operator-relay"); thread.start();
    }
    private static String publicError(JSONObject error) {
        if (error.optInt("code") != -32093) return "Operator rejected the request. Check policy, funding or RPC availability.";
        String detail = error.optString("message").toLowerCase(java.util.Locale.ROOT);
        if (detail.contains("pric") || detail.contains("jupiter")) return "Operator could not obtain a token price.";
        if (detail.contains("blockhash")) return "Operator RPC could not find the transaction blockhash.";
        if (detail.contains("simulate")) return "Operator RPC could not simulate the transaction.";
        if (detail.contains("invalid type") || detail.contains("deserialize") || detail.contains("parse") || detail.contains("invalid value")) {
            return "Operator could not decode a Solana RPC response.";
        }
        if (detail.contains("account")) return "Operator RPC could not read a required account.";
        return "Operator could not complete its Solana RPC request.";
    }
    private void run() {
        int delay = 1;
        while (!stopped) {
            synchronized (reconnectLock) { wakeReconnect = false; }
            CountDownLatch ended = new CountDownLatch(1);
            String retryStatus = "Reconnecting";
            final java.util.concurrent.atomic.AtomicBoolean answered = new java.util.concurrent.atomic.AtomicBoolean();
            final java.util.concurrent.atomic.AtomicBoolean authenticated = new java.util.concurrent.atomic.AtomicBoolean();
            final java.util.concurrent.atomic.AtomicLong lastPong = new java.util.concurrent.atomic.AtomicLong(android.os.SystemClock.elapsedRealtime());
            try {
                WebSocket ws = new WebSocketFactory().setConnectionTimeout(8000).createSocket("wss" + origin.substring(5) + "/connect" + (identity != null ? "/n/" + identity.id : (sharedRoutes || origin.equals(DEFAULT_ORIGIN)) ? "/" + payer : ""));
                current = ws; ws.setPingInterval(15000).setFrameQueueSize(20).setMaxPayloadSize(65536);
                ws.addListener(new WebSocketAdapter() {
                    public void onPongFrame(WebSocket w, WebSocketFrame f) { lastPong.set(android.os.SystemClock.elapsedRealtime()); }
                    public void onDisconnected(WebSocket w, WebSocketFrame a, WebSocketFrame b, boolean remote) { ended.countDown(); }
                    public void onTextMessage(WebSocket w, String text) {
                        try {
                            if (stopped || w != current || text.length() > 65536) throw new IllegalStateException();
                            JSONObject m = new JSONObject(text); String type = m.getString("type");
                            if (type.equals("challenge") && answered.compareAndSet(false, true)) {
                                String n = m.getString("nonce"); if (!n.matches("[A-Za-z0-9_-]{43}")) throw new IllegalArgumentException();
                                if (identity != null) {
                                    w.sendText(identity.authenticate(origin,key,n,payments).toString());
                                } else {
                                    byte[] msg = ("\0NeiroPayRelay/1\n" + origin + "\n" + payer + "\n" + n).getBytes(StandardCharsets.UTF_8); msg[0] = (byte) 255;
                                    String sig = Base64.encodeToString(key.sign(msg), Base64.NO_WRAP);
                                    w.sendText(new JSONObject().put("type", "auth").put("payments", payments).put("payer", payer).put("signature", sig).toString());
                                }
                            } else if (type.equals("ready") && answered.get() && !authenticated.get()) {
                                authenticated.set(true); status.update("Connected");
                            } else if (type.equals("request") && authenticated.get()) {
                                String ticket = m.getString("ticket"); JSONObject body = m.getJSONObject("body");
                                String method = body.optString("method");
                                if (!ticket.matches("[a-f0-9-]{36}") || (!METHODS.contains(method) && !method.equals("npnReadListing"))) throw new IllegalArgumentException();
                                boolean fast = FAST_METHODS.contains(method);
                                Semaphore poolSlots = fast ? fastSlots : signSlots;
                                ExecutorService pool = fast ? fastCalls : signCalls;
                                if (!poolSlots.tryAcquire()) throw new IllegalArgumentException();
                                if (!payments && (method.equals("signTransaction") || method.equals("signAndSendTransaction"))) {
                                    poolSlots.release();
                                    JSONObject denied = new JSONObject().put("jsonrpc", "2.0").put("id", body.opt("id")).put("error", new JSONObject().put("code", -32601).put("message", "Operator has not enabled public sponsorship"));
                                    w.sendText(new JSONObject().put("type", "reply").put("ticket", ticket).put("body", denied).toString());
                                    earnings.logEventAsync(payer, method, false, 0L, "", "", 0L, -32601, "");
                                    return;
                                }
                                pool.execute(() -> {
                                    long startedNs = System.nanoTime();
                                    boolean ok = false;
                                    int errCode = 0;
                                    JSONObject reply = null;
                                    try {
                                        try {
                                            if ((method.startsWith("sign") || method.equals("estimateTransactionFee")) &&
                                                (!membershipCheck.allows(Relay.this) || stopped || current != w))
                                                throw new IllegalStateException();
                                            reply = method.equals("npnReadListing")
                                                ? new JSONObject().put("jsonrpc","2.0").put("id",body.get("id")).put("result",readListing.call())
                                                : koraPort > 0
                                                ? Rpc.forwardDirect(koraPort, body, token, 100000)
                                                : Rpc.forward(body, token, 100000);
                                            // Upstream transport errors can include the provider URL. Only return the error code publicly.
                                            if (reply.has("error")) {
                                                errCode = reply.getJSONObject("error").optInt("code", -32000);
                                                reply.put("error", new JSONObject().put("code", errCode).put("message", publicError(reply.getJSONObject("error"))));
                                            } else {
                                                ok = true;
                                            }
                                        } catch (Exception err) {
                                            errCode = -32000;
                                            reply = new JSONObject().put("jsonrpc", "2.0").put("id", body.opt("id")).put("error", new JSONObject().put("code", -32000).put("message", "Local operator unavailable; reconcile prior requests before retry"));
                                        }
                                        if (!stopped && current == w) w.sendText(new JSONObject().put("type", "reply").put("ticket", ticket).put("body", reply).toString());
                                        long latencyMs = Math.max(0L, (System.nanoTime() - startedNs) / 1_000_000L);
                                        String sig = "", feeNeiroRaw = "";
                                        long feeLamports = 0L;
                                        if (ok && reply != null) {
                                            JSONObject res = reply.optJSONObject("result");
                                            if (res != null) {
                                                if ("estimateTransactionFee".equals(method)) {
                                                    JSONObject params = body.optJSONObject("params");
                                                    if (params != null && Chain.NEIRO.equals(params.optString("fee_token")))
                                                        feeNeiroRaw = res.optString("fee_in_token", "");
                                                    feeLamports = res.optLong("fee_in_lamports", 0L);
                                                } else if ("signTransaction".equals(method) || "signAndSendTransaction".equals(method)) {
                                                    sig = res.optString("signature", "");
                                                }
                                            }
                                        }
                                        String eventMethod = method, purpose = "";
                                        boolean quote = method.equals("estimateTransactionFee");
                                        if (quote || (ok && method.startsWith("sign"))) {
                                            JSONObject params=body.optJSONObject("params");
                                            JSONObject result=reply.optJSONObject("result");
                                            String wire=params==null?"":params.optString("transaction");
                                            if (!quote && result!=null) wire=result.optString("signed_transaction",wire);
                                            JSONObject info=Earnings.details(wire,payer);
                                            if (info!=null) {
                                                purpose=info.optString("purpose");
                                                if (!quote && sig.isEmpty()) sig=info.optString("signature");
                                            }
                                            if (quote) eventMethod = Earnings.quoteMethod(info, ok);
                                        }
                                        earnings.logEventAsync(payer, eventMethod, ok, latencyMs, sig, feeNeiroRaw, feeLamports, errCode,purpose);
                                    } catch (Exception ignored) {} finally { poolSlots.release(); }
                                });
                            } else throw new IllegalArgumentException();
                        } catch (Exception e) { w.disconnect(1008, "Invalid relay message"); }
                    }
                });
                ws.connect();
                try { ws.getSocket().setTcpNoDelay(true); } catch (Exception ignored) {}
                long authDeadline = android.os.SystemClock.elapsedRealtime() + 15000;
                while (!stopped && !ended.await(10, TimeUnit.SECONDS)) {
                    long now = android.os.SystemClock.elapsedRealtime();
                    if ((!authenticated.get() && now > authDeadline) || now - lastPong.get() > 50000) { dropSocket(); break; }
                }
            } catch (OpeningHandshakeException e) {
                int code = e.getStatusLine().getStatusCode();
                if (identity != null && (code == 403 || code == 404 || code == 409)) retryStatus = "Verify relay";
            } catch (Exception ignored) {} finally { WebSocket w = current; current = null; if (w != null) w.disconnect(); }
            if (!stopped) {
                status.update(retryStatus); if (authenticated.get()) delay = 1;
                long baseMs = 1000L * delay;
                long sleepMs = Math.max(250L, Math.round(baseMs * (0.75 + ThreadLocalRandom.current().nextDouble() * 0.5)));
                long deadline = android.os.SystemClock.elapsedRealtime() + sleepMs;
                synchronized (reconnectLock) {
                    while (!stopped && !wakeReconnect) {
                        long remaining = deadline - android.os.SystemClock.elapsedRealtime();
                        if (remaining <= 0) break;
                        try { reconnectLock.wait(remaining); } catch (InterruptedException ignored) { break; }
                    }
                    if (wakeReconnect) {
                        wakeReconnect = false;
                        delay = 1;
                    } else {
                        delay = Math.min(30, delay * 2);
                    }
                }
            }
        }
    }
    public void close() {
        stopped = true;
        wakeUp();
        try { network.unregisterNetworkCallback(networkChange); } catch (Exception ignored) {}
        dropSocket();
        thread.interrupt();
        WebSocket w = current; if (w != null) w.disconnect();
        fastCalls.shutdownNow();
        signCalls.shutdownNow();
    }
}
