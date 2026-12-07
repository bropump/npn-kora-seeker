package com.neiropay.seeker;

import android.content.Context;
import android.os.SystemClock;
import com.neovisionaries.ws.client.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.HttpsURLConnection;

final class Engine {
    static { System.loadLibrary("neiro_seeker"); }
    static final String DEFAULT_PRICE_IDS = "So11111111111111111111111111111111111111112," + Chain.NEIRO;
    private static final long PRICE_HOT_MS = 5_000L;
    private static final long PRICE_SWR_MS = 10_000L;
    private static final long PRICE_STALE_FALLBACK_MS = 25_000L;
    private static final int PRICE_CACHE_LIMIT = 64;
    private static final long WS_IDLE_CLOSE_MS = 30_000L;

    private static final class CachedPrice {
        final String body;
        final long fetchedAt;
        CachedPrice(String body, long fetchedAt) {
            this.body = body;
            this.fetchedAt = fetchedAt;
        }
    }

    private static final ConcurrentHashMap<String, CachedPrice> priceCache = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, CompletableFuture<String>> priceInFlight = new ConcurrentHashMap<>();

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

        SignatureWsSession(String wsUrl, boolean managed) throws Exception {
            this.wsUrl = wsUrl;
            this.ws = connectSocket(wsUrl, managed);
        }

        private WebSocket connectSocket(String url, boolean managed) throws Exception {
            WebSocket socket = buildSocket(url, managed, false);
            try {
                socket.connect();
            } catch (OpeningHandshakeException e) {
                if (managed && e.getStatusLine() != null && e.getStatusLine().getStatusCode() == 401) {
                    socket = buildSocket(url, true, true);
                    socket.connect();
                } else {
                    throw e;
                }
            }
            try { socket.getSocket().setTcpNoDelay(true); } catch (Exception ignored) {}
            return socket;
        }

        private WebSocket buildSocket(String url, boolean managed, boolean forceReenroll) throws Exception {
            WebSocket socket = new WebSocketFactory().setConnectionTimeout(4000).createSocket(url);
            socket.setPingInterval(20000).setFrameQueueSize(32).setMaxPayloadSize(65536);
            if (managed) {
                for (Map.Entry<String, String> h : ManagedRpc.wsHeaders(forceReenroll).entrySet()) {
                    socket.addHeader(h.getKey(), h.getValue());
                }
            }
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
                    if (value == null) {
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
            synchronized (this) {
                if (closed || activeCount > 0) return;
            }
            closeNow("fallback:idle_closed");
        }

        void closeNow(String reason) {
            synchronized (this) {
                if (closed) return;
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
        boolean managed = ManagedRpc.URL.equals(rpcUrl);
        String wsUrl;
        if (managed) {
            wsUrl = "wss://rpc.neiropay.app/ws";
        } else if (rpcUrl.startsWith("https://")) {
            wsUrl = "wss://" + rpcUrl.substring(8);
        } else {
            return null;
        }
        SignatureWsSession existing = wsPool.get(wsUrl);
        if (existing != null && existing.tryReserve()) return existing;
        synchronized (WS_LOCK) {
            existing = wsPool.get(wsUrl);
            if (existing != null && existing.tryReserve()) return existing;
            SignatureWsSession fresh = new SignatureWsSession(wsUrl, managed);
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

    static native String run(Context context, String config, String rpc, String genesis, OperatorKey signer, byte[] key, String apiToken, String jupiterKey);
    static native String ownerTransfer(OperatorKey key, byte[] payer, String recipient, String blockhash, long amount, boolean token);
    static native String setupWire(byte[] payer, String blockhash, byte[] terms, byte[] signature, long rent, boolean writeRecord, boolean includeAta);
    static native String feeAddress(byte[] payer);
    static native String transferDraft(String source, String destination, String blockhash, long amount, boolean token);
    static native String priceCheck(Context ctx);

    static void prewarmPrices() {
        refreshPriceAsync(DEFAULT_PRICE_IDS);
    }

    static String priceResponse(String ids) throws Exception {
        if (ids == null || ids.length() > 6000 || !ids.matches("[1-9A-HJ-NP-Za-km-z]{32,44}(,[1-9A-HJ-NP-Za-km-z]{32,44})*"))
            throw new IOException("Invalid price request");
        long now = SystemClock.elapsedRealtime();
        CachedPrice cached = priceCache.get(ids);
        if (cached != null) {
            long age = now - cached.fetchedAt;
            if (age < PRICE_HOT_MS) {
                return cached.body;
            }
            if (age < PRICE_SWR_MS) {
                refreshPriceAsync(ids);
                return cached.body;
            }
        }
        try {
            return fetchPriceCoalesced(ids);
        } catch (Exception e) {
            if (cached != null && SystemClock.elapsedRealtime() - cached.fetchedAt < PRICE_STALE_FALLBACK_MS) {
                return cached.body;
            }
            throw e;
        }
    }

    private static void refreshPriceAsync(String ids) {
        CompletableFuture<String> created = new CompletableFuture<>();
        if (priceInFlight.putIfAbsent(ids, created) != null) return;
        Chain.IO.execute(() -> {
            try {
                String body = fetchPrice(ids);
                if (priceCache.size() >= PRICE_CACHE_LIMIT) priceCache.clear();
                priceCache.put(ids, new CachedPrice(body, SystemClock.elapsedRealtime()));
                created.complete(body);
            } catch (Throwable t) {
                created.completeExceptionally(t);
            } finally {
                priceInFlight.remove(ids, created);
            }
        });
    }

    private static String fetchPriceCoalesced(String ids) throws Exception {
        CompletableFuture<String> created = new CompletableFuture<>();
        CompletableFuture<String> existing = priceInFlight.putIfAbsent(ids, created);
        if (existing != null) {
            try {
                return existing.get(15, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof Exception) throw (Exception) cause;
                throw new IOException("Price request failed", cause);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Price request interrupted", e);
            }
        }
        try {
            CachedPrice recheck = priceCache.get(ids);
            if (recheck != null && SystemClock.elapsedRealtime() - recheck.fetchedAt < PRICE_HOT_MS) {
                created.complete(recheck.body);
                return recheck.body;
            }
            String body = fetchPrice(ids);
            if (priceCache.size() >= PRICE_CACHE_LIMIT) priceCache.clear();
            priceCache.put(ids, new CachedPrice(body, SystemClock.elapsedRealtime()));
            created.complete(body);
            return body;
        } catch (Throwable t) {
            created.completeExceptionally(t);
            if (t instanceof Exception) throw (Exception) t;
            if (t instanceof Error) throw (Error) t;
            throw new IOException("Price request failed", t);
        } finally {
            priceInFlight.remove(ids, created);
        }
    }

    private static String fetchPrice(String ids) throws Exception {
        HttpsURLConnection c = (HttpsURLConnection) new URL("https://price.neiropay.app/price/v3?ids=" + ids).openConnection();
        c.setInstanceFollowRedirects(false); c.setConnectTimeout(5000); c.setReadTimeout(10000);
        c.setRequestProperty("Accept", "application/json");
        boolean ok = false;
        try {
            if (c.getResponseCode() != 200) throw new IOException("Price HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                byte[] data = in.readNBytes(65537);
                if (data.length > 65536) throw new IOException("Price response too large");
                ok = true;
                return new String(data, StandardCharsets.UTF_8);
            }
        } finally {
            if (!ok) c.disconnect();
        }
    }

    static native String swapDraft(String payer, String block, String seed, long amount, long minimum, long rent, boolean unwrap);
    static native String describeTransaction(String wire, String feeRecipient);
    static String managedRpc(String json) throws Exception {
        try { return ManagedRpc.send(json); }
        catch (Exception e) {
            android.util.Log.w("NpnManagedRpc", "Transport failure: " + e.getClass().getSimpleName());
            throw e;
        }
    }
    static native void stop();
}
