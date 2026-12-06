package com.neiropay.seeker;

import android.os.SystemClock;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

final class Chain {
    static final String TOKEN_PROGRAM = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA";
    static final String DEFAULT_RPC = ManagedRpc.URL;
    static final String NEIRO = "CTg3ZgYx79zrE1MteDVkmkcGniiFrK1hJ6yiabropump";
    private static final long MAINNET_CACHE_TTL_MS = 5 * 60_000L;
    private static final int CACHE_LIMIT = 32;
    private static final int RENT_CACHE_LIMIT = 128;

    private static final class VerifiedMainnet {
        final long verifiedAt;
        final long slot;
        VerifiedMainnet(long verifiedAt, long slot) {
            this.verifiedAt = verifiedAt;
            this.slot = slot;
        }
    }

    private static final ConcurrentHashMap<String, VerifiedMainnet> mainnetCache = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> rentCache = new ConcurrentHashMap<>();

    static final ExecutorService IO = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "npn-rpc");
        t.setDaemon(true);
        return t;
    });

    static <T> T await(Future<T> future) throws Exception {
        try {
            return future.get();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new IOException(cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("RPC call interrupted", e);
        }
    }

    static void requireHttps(String url) {
        android.net.Uri u = android.net.Uri.parse(url);
        if (!"https".equals(u.getScheme()) || u.getHost() == null || u.getUserInfo() != null)
            throw new IllegalArgumentException("Enter an HTTPS mainnet RPC URL.");
    }

    static long checkMainnet(String url) throws Exception {
        requireHttps(url);
        VerifiedMainnet cached = mainnetCache.get(url);
        if (cached != null && SystemClock.elapsedRealtime() - cached.verifiedAt < MAINNET_CACHE_TTL_MS) {
            return cached.slot;
        }
        return checkMainnetFresh(url);
    }

    static long checkMainnetFresh(String url) throws Exception {
        requireHttps(url);
        if (!OperatorKey.MAINNET.equals(callRaw(url, "getGenesisHash", new JSONArray())))
            throw new IllegalArgumentException("This RPC is on a different Solana network. Select mainnet.");
        JSONObject result = (JSONObject) callRaw(url, "getAccountInfo",
            new JSONArray().put(NEIRO).put(new JSONObject().put("encoding", "jsonParsed").put("commitment", "confirmed")));
        JSONObject mint = result.optJSONObject("value");
        if (mint == null || !TOKEN_PROGRAM.equals(mint.optString("owner")))
            throw new IllegalArgumentException("RPC did not return the mainnet NEIRO mint.");
        JSONObject parsed = mint.getJSONObject("data").getJSONObject("parsed");
        JSONObject info = parsed.getJSONObject("info");
        if (!"mint".equals(parsed.getString("type")) || !info.getBoolean("isInitialized") || info.getInt("decimals") != 6)
            throw new IllegalArgumentException("RPC returned an invalid NEIRO mint.");
        long slot = result.getJSONObject("context").getLong("slot");
        if (mainnetCache.size() >= CACHE_LIMIT) mainnetCache.clear();
        mainnetCache.put(url, new VerifiedMainnet(SystemClock.elapsedRealtime(), slot));
        return slot;
    }

    static long rentExemption(String url, int size) throws Exception {
        if (size < 0) throw new IllegalArgumentException("Invalid rent size");
        String key = url + '\0' + size;
        Long cached = rentCache.get(key);
        if (cached != null) return cached;
        long rent = ((Number) callRaw(url, "getMinimumBalanceForRentExemption", new JSONArray().put(size))).longValue();
        if (rent <= 0) throw new IOException("Invalid rent exemption response");
        if (rentCache.size() >= RENT_CACHE_LIMIT) rentCache.clear();
        rentCache.put(key, rent);
        return rent;
    }

    static Object call(String url, String method, Object params) throws Exception {
        if ("getMinimumBalanceForRentExemption".equals(method) && params instanceof JSONArray) {
            JSONArray arr = (JSONArray) params;
            if (arr.length() >= 1 && arr.opt(0) instanceof Number) {
                int size = arr.getInt(0);
                if (size >= 0) return rentExemption(url, size);
            }
        }
        return callRaw(url, method, params);
    }

    private static Object callRaw(String url, String method, Object params) throws Exception {
        JSONObject request = new JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", method).put("params", params);
        if (ManagedRpc.URL.equals(url)) {
            JSONObject response = new JSONObject(ManagedRpc.send(request.toString()));
            if (response.has("error")) throw new IOException("Managed RPC rejected " + method);
            return response.get("result");
        }
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(false); c.setConnectTimeout(6000); c.setReadTimeout(12000);
        c.setRequestMethod("POST"); c.setDoOutput(true); c.setRequestProperty("Content-Type", "application/json");
        byte[] payload = request.toString().getBytes(StandardCharsets.UTF_8);
        c.setFixedLengthStreamingMode(payload.length);
        boolean ok = false;
        try {
            try (OutputStream out = c.getOutputStream()) { out.write(payload); }
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("Solana RPC HTTP " + code);
            String body;
            try (InputStream in = c.getInputStream()) {
                byte[] data = in.readNBytes(1_000_001);
                if (data.length > 1_000_000) throw new IOException("RPC response too large");
                body = new String(data, StandardCharsets.UTF_8);
            }
            ok = true;
            JSONObject reply = new JSONObject(body);
            if (reply.has("error")) throw new IOException("Solana RPC rejected " + method);
            return reply.get("result");
        } finally {
            if (!ok) c.disconnect();
        }
    }
}
