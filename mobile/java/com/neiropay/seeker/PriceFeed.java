package com.neiropay.seeker;

import android.os.SystemClock;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** Each provider instance owns its cache and in-flight requests. */
final class PriceFeed {
    static final String NPN = "npn", JUPITER = "jupiter";
    final String provider, apiKey;

    PriceFeed(String provider, String key) {
        if (!NPN.equals(provider) && !JUPITER.equals(provider)) throw new IllegalArgumentException("Choose a price feed.");
        this.provider = provider;
        this.apiKey = JUPITER.equals(provider) ? normalizedKey(key) : "";
    }

    static String normalizedKey(String input) {
        String key = input == null ? "" : input.trim();
        if (!key.matches("[!-~]{1,512}")) throw new IllegalArgumentException("Enter a valid Jupiter API key.");
        return key;
    }

    static PriceFeed npn() { return new PriceFeed(NPN, ""); }
    boolean isJupiter() { return JUPITER.equals(provider); }
    String endpoint() { return isJupiter() ? "https://api.jup.ag/price/v3" : "https://price.neiropay.app/price/v3"; }

    void verifyJupiterKey() throws Exception {
        if (!isJupiter()) throw new IllegalStateException("Select a Jupiter key to verify.");
        String sol = "So11111111111111111111111111111111111111112";
        JSONObject price = new JSONObject(fetchPrice(sol)).optJSONObject(sol);
        double usd = price == null ? 0 : price.optDouble("usdPrice", 0);
        if (!Double.isFinite(usd) || usd <= 0) throw new IOException("Jupiter did not return a SOL price.");
    }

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

    private final ConcurrentHashMap<String, CachedPrice> priceCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<String>> priceInFlight = new ConcurrentHashMap<>();

    String priceResponse(String ids) throws Exception {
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

    void refreshPriceAsync(String ids) {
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

    private String fetchPriceCoalesced(String ids) throws Exception {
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

    HttpsURLConnection request(String ids) throws IOException {
        HttpsURLConnection c = (HttpsURLConnection) new URL(endpoint() + "?ids=" + ids).openConnection();
        c.setInstanceFollowRedirects(false); c.setConnectTimeout(5000); c.setReadTimeout(10000);
        c.setRequestProperty("Accept", "application/json");
        if (isJupiter()) c.setRequestProperty("x-api-key", apiKey);
        return c;
    }

    private String fetchPrice(String ids) throws Exception {
        HttpsURLConnection c = request(ids);
        boolean ok = false;
        try {
            int status = c.getResponseCode();
            if (isJupiter() && (status == 401 || status == 403)) throw new IOException("Jupiter rejected this API key.");
            if (status == 429) throw new IOException("Price feed rate limit reached. Try again shortly.");
            if (status != 200) throw new IOException("Price feed returned HTTP " + status + ".");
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

}
