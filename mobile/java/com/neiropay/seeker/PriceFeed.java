package com.neiropay.seeker;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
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

    private static final Pattern IDS = Pattern.compile("[1-9A-HJ-NP-Za-km-z]{32,44}(,[1-9A-HJ-NP-Za-km-z]{32,44})*");
    private final PriceWindow prices = new PriceWindow(android.os.SystemClock::elapsedRealtime);

    String priceResponse(String ids) throws Exception {
        if (ids == null || ids.length() > 6000 || !IDS.matcher(ids).matches())
            throw new IOException("Invalid price request");
        // Arbitrary lists must never evict or reuse the operator's SOL/NEIRO price.
        if (!Engine.DEFAULT_PRICE_IDS.equals(ids)) return fetchPrice(ids);
        return prices.read(() -> {
            String body = fetchPrice(ids);
            JSONObject response = new JSONObject(body);
            for (String mint : ids.split(",")) {
                JSONObject token = response.optJSONObject(mint);
                double usd = token == null ? 0 : token.optDouble("usdPrice", 0);
                if (!Double.isFinite(usd) || usd <= 0) throw new IOException("Price feed returned an invalid price.");
            }
            return body;
        });
    }

    HttpsURLConnection request(String ids) throws IOException {
        HttpsURLConnection c = (HttpsURLConnection) new URL(endpoint() + "?ids=" + ids).openConnection();
        c.setUseCaches(false); c.setInstanceFollowRedirects(false); c.setConnectTimeout(5000); c.setReadTimeout(10000);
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
