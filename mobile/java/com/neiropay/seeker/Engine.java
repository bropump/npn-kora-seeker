package com.neiropay.seeker;

import android.content.Context;
import android.os.SystemClock;
import com.neovisionaries.ws.client.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

final class Engine {
    static { System.loadLibrary("neiro_seeker"); }
    static final String DEFAULT_PRICE_IDS = "So11111111111111111111111111111111111111112," + Chain.NEIRO;
    private static final long WS_IDLE_CLOSE_MS = 30_000L;

    private static volatile PriceFeed priceFeed = PriceFeed.npn();

    private static final Object WS_LOCK = new Object();
    private static final ConcurrentHashMap<String, SignatureWsSession> wsPool = new ConcurrentHashMap<>();
    private static final ScheduledExecutorService wsIdleCloser = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "npn-ws-idle");
        t.setDaemon(true);
        return t;
    });

    private static final class PendingSub {
        final CompletableFuture<String> done = new CompletableFuture<>();
        volatile long subId = -1L;
        volatile boolean cancelled;
    }

    private static final class SignatureWsSession {
        final String wsUrl;
        final WebSocket ws;
        final AtomicInteger nextId = new AtomicInteger(1);
        final ConcurrentHashMap<Integer, PendingSub> pendingAck = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, PendingSub> activeSubs = new ConcurrentHashMap<>();
        private int activeCount;
        private boolean closed;
        private ScheduledFuture<?> idleCloseTask;

        SignatureWsSession(String wsUrl) throws Exception {
            this.wsUrl = wsUrl;
            this.ws = connectSocket(wsUrl);
        }

        private WebSocket connectSocket(String url) throws Exception {
            WebSocket socket = buildSocket(url);
            socket.connect();
            try { socket.getSocket().setTcpNoDelay(true); } catch (Exception ignored) {}
            return socket;
        }

        private WebSocket buildSocket(String url) throws Exception {
            WebSocket socket = new WebSocketFactory().setConnectionTimeout(4000).createSocket(url);
            socket.setPingInterval(20000).setFrameQueueSize(32).setMaxPayloadSize(65536);
            socket.addListener(new WebSocketAdapter() {
                @Override public void onTextMessage(WebSocket w, String text) {
                    handleMessage(text);
                }
                @Override public void onDisconnected(WebSocket w, WebSocketFrame s, WebSocketFrame c, boolean byServer) {
                    closeNow("fallback:disconnected");
                }
                @Override public void onError(WebSocket w, WebSocketException cause) {
                    closeNow("fallback:error");
                }
            });
            return socket;
        }

        private void handleMessage(String text) {
            try {
                JSONObject m = new JSONObject(text);
                if (m.has("id") && !m.isNull("id")) {
                    int id = m.optInt("id", -1);
                    PendingSub sub = pendingAck.remove(id);
                    if (sub == null) return;
                    if (m.has("error") || !m.has("result")) {
                        sub.done.complete("fallback:subscribe_rejected");
                        return;
                    }
                    long subId = m.optLong("result", -1L);
                    if (subId < 0L) {
                        sub.done.complete("fallback:invalid_sub");
                        return;
                    }
                    sub.subId = subId;
                    if (sub.cancelled) {
                        sendUnsubscribe(subId);
                    } else {
                        activeSubs.put(subId, sub);
                    }
                    return;
                }
                if ("signatureNotification".equals(m.optString("method"))) {
                    JSONObject params = m.optJSONObject("params");
                    if (params == null) return;
                    long subId = params.optLong("subscription", -1L);
                    PendingSub sub = activeSubs.remove(subId);
                    if (sub == null) return;
                    JSONObject result = params.optJSONObject("result");
                    JSONObject value = result != null ? result.optJSONObject("value") : null;
                    if (value == null || !value.has("err")) {
                        sub.done.complete("fallback:malformed_notification");
                        return;
                    }
                    if (value.isNull("err")) {
                        sub.done.complete("ok");
                    } else {
                        sub.done.complete("err:" + value.get("err").toString());
                    }
                }
            } catch (Exception ignored) {}
        }

        synchronized boolean tryReserve() {
            if (closed || !ws.isOpen()) return false;
            if (idleCloseTask != null) {
                idleCloseTask.cancel(false);
                idleCloseTask = null;
            }
            activeCount++;
            return true;
        }

        synchronized void release() {
            if (activeCount > 0) activeCount--;
            if (activeCount == 0 && !closed) {
                if (idleCloseTask != null) idleCloseTask.cancel(false);
                idleCloseTask = wsIdleCloser.schedule(this::closeIfIdle, WS_IDLE_CLOSE_MS, TimeUnit.MILLISECONDS);
            }
        }

        private void closeIfIdle() {
            closeNow("fallback:idle_closed", true);
        }

        void closeNow(String reason) {
            closeNow(reason, false);
        }

        private void closeNow(String reason, boolean idleOnly) {
            synchronized (this) {
                if (closed || (idleOnly && activeCount > 0)) return;
                closed = true;
                if (idleCloseTask != null) {
                    idleCloseTask.cancel(false);
                    idleCloseTask = null;
                }
            }
            wsPool.remove(wsUrl, this);
            for (PendingSub sub : pendingAck.values()) sub.done.complete(reason);
            pendingAck.clear();
            for (PendingSub sub : activeSubs.values()) sub.done.complete(reason);
            activeSubs.clear();
            try { ws.disconnect(); } catch (Exception ignored) {}
        }

        void sendUnsubscribe(long subId) {
            if (subId < 0L || closed || !ws.isOpen()) return;
            try {
                int id = nextId.getAndIncrement();
                String payload = new JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", id)
                    .put("method", "signatureUnsubscribe")
                    .put("params", new JSONArray().put(subId))
                    .toString();
                ws.sendText(payload);
            } catch (Exception ignored) {}
        }

        String waitForSignature(String signature, String commitment, int timeoutMs) {
            int reqId = nextId.getAndIncrement();
            PendingSub sub = new PendingSub();
            pendingAck.put(reqId, sub);
            try {
                String payload = new JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", reqId)
                    .put("method", "signatureSubscribe")
                    .put("params", new JSONArray()
                        .put(signature)
                        .put(new JSONObject().put("commitment", commitment)))
                    .toString();
                ws.sendText(payload);
                return sub.done.get(Math.max(1000, timeoutMs), TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                return "fallback:timeout";
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return "fallback:interrupted";
            } catch (Exception e) {
                return "fallback:send";
            } finally {
                sub.cancelled = true;
                pendingAck.remove(reqId, sub);
                long id = sub.subId;
                if (id >= 0L && activeSubs.remove(id, sub)) {
                    sendUnsubscribe(id);
                }
                release();
            }
        }
    }

    private static SignatureWsSession acquireWs(String rpcUrl) throws Exception {
        if (rpcUrl == null || rpcUrl.isEmpty()) return null;
        ProviderRpc.requireHttps(rpcUrl);
        String wsUrl = "wss://" + rpcUrl.substring(8);
        SignatureWsSession existing = wsPool.get(wsUrl);
        if (existing != null && existing.tryReserve()) return existing;
        synchronized (WS_LOCK) {
            existing = wsPool.get(wsUrl);
            if (existing != null && existing.tryReserve()) return existing;
            SignatureWsSession fresh = new SignatureWsSession(wsUrl);
            if (!fresh.tryReserve()) {
                fresh.closeNow("fallback:closed");
                return null;
            }
            wsPool.put(wsUrl, fresh);
            return fresh;
        }
    }

    static String waitSignature(String rpcUrl, String signature, String commitment, int timeoutMs) {
        if (signature == null || signature.length() < 64 || signature.length() > 88) {
            return "fallback:invalid_signature";
        }
        String level = ("processed".equals(commitment) || "finalized".equals(commitment)) ? commitment : "confirmed";
        try {
            SignatureWsSession session = acquireWs(rpcUrl);
            if (session == null) return "fallback:unsupported";
            return session.waitForSignature(signature, level, timeoutMs);
        } catch (Exception e) {
            android.util.Log.d("NpnSigWs", "WS confirmation fallback: " + e.getClass().getSimpleName());
            return "fallback:connect";
        }
    }

    static void closeSignatureWs() {
        for (SignatureWsSession session : wsPool.values()) {
            session.closeNow("fallback:shutdown");
        }
        wsPool.clear();
    }

    static native byte[] deriveWallet(byte[] input, boolean words);
    static String cloudAccessToken(String account) throws Exception { return CloudKms.accessToken(account); }
    static native byte[] privySign(Context context, byte[] credentials, byte[] expectedAddress, byte[] input, boolean transaction) throws java.security.GeneralSecurityException;
    static native String run(Context context, String config, String rpc, String genesis, OperatorKey signer, byte[] key, String apiToken, String listingSeed, String redisUrl);
    static native String managedCachePolicy(String policy);
    static native boolean checkCache(String policy, String redisUrl);
    static native String setupWire(byte[] payer, String blockhash, byte[] terms, byte[] signature, long rent, boolean writeRecord, boolean includeAta, String seed);
    static native String feeAddress(byte[] payer);
    static native String transferDraft(String source, String destination, String blockhash, long amount, boolean token);
    static native String priceCheck(Context ctx);

    static synchronized void reloadPriceFeed(Context context) throws Exception {
        priceFeed = PriceFeedSettings.load(context).activeFeed();
    }

    // Diagnostics run in the activity process. Kora runs in the separate operator process.
    static synchronized String verifyPriceFeed(Context context, PriceFeed feed) throws Exception {
        feed.priceResponse(DEFAULT_PRICE_IDS);
        PriceFeed previous = priceFeed;
        priceFeed = feed;
        try { return priceCheck(context); }
        finally { priceFeed = previous; }
    }

    static void prewarmPrices() {
        PriceFeed current = priceFeed;
        Chain.IO.execute(() -> {
            try { current.priceResponse(DEFAULT_PRICE_IDS); }
            catch (Exception unavailable) { /* Quotes retry on demand. */ }
        });
    }

    static String priceResponse(String ids) throws Exception {
        return priceFeed.priceResponse(ids);
    }

    static native String swapDraft(String payer, String block, String seed, long amount, long minimum, long rent, boolean unwrap);
    static native String describeTransaction(String wire, String feeRecipient);
    static native void stop();
}
