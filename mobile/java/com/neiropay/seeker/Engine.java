package com.neiropay.seeker;

import android.content.Context;
import android.os.SystemClock;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.HttpsURLConnection;

final class Engine {
    static { System.loadLibrary("neiro_seeker"); }
    static final String DEFAULT_PRICE_IDS = "So11111111111111111111111111111111111111112," + Chain.NEIRO;
    private static final long PRICE_HOT_MS = 5_000L;
    private static final long PRICE_SWR_MS = 10_000L;
    private static final long PRICE_STALE_FALLBACK_MS = 25_000L;
    private static final int PRICE_CACHE_LIMIT = 64;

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

    static native String run(Context context, String config, String rpc, String genesis, OperatorKey signer, byte[] key, String apiToken, String jupiterKey);
    static native String ownerTransfer(OperatorKey key, byte[] payer, String recipient, String blockhash, long amount, boolean token);
    static native String setupWire(byte[] payer, String blockhash, byte[] terms, byte[] signature, long rent, boolean writeRecord, boolean includeAta);
    static native String describeTransaction(String wire, String feeRecipient);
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
    static String managedRpc(String json) throws Exception {
        try { return ManagedRpc.send(json); }
        catch (Exception e) {
            android.util.Log.w("NpnManagedRpc", "Transport failure: " + e.getClass().getSimpleName());
            throw e;
        }
    }
    static native void stop();
}
