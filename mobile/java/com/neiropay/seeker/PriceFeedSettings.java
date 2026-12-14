package com.neiropay.seeker;

import android.content.Context;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** The encrypted record keeps the installation’s credential independently of the active feed. */
final class PriceFeedSettings {
    final String provider, jupiterKey;

    PriceFeedSettings(String provider, String key) {
        if (!PriceFeed.NPN.equals(provider) && !PriceFeed.JUPITER.equals(provider))
            throw new IllegalArgumentException("Choose a price feed.");
        this.provider = provider;
        this.jupiterKey = key.isEmpty() && PriceFeed.NPN.equals(provider) ? "" : PriceFeed.normalizedKey(key);
    }

    boolean hasKey() { return !jupiterKey.isEmpty(); }
    PriceFeed activeFeed() { return new PriceFeed(provider, jupiterKey); }
    PriceFeedSettings select(String selected) { return new PriceFeedSettings(selected, jupiterKey); }
    PriceFeedSettings saveKey(String key) {
        return new PriceFeedSettings(provider, PriceFeed.normalizedKey(key));
    }
    PriceFeedSettings deleteKey() { return new PriceFeedSettings(PriceFeed.NPN, ""); }

    private static AtomicFile file(Context ctx) {
        return new AtomicFile(new File(ctx.getNoBackupFilesDir(), "price-feed"));
    }

    static PriceFeedSettings load(Context ctx) throws Exception {
        AtomicFile file = file(ctx);
        byte[] sealed;
        try { sealed = file.readFully(); }
        catch (FileNotFoundException missing) {
            if (!file.getBaseFile().exists()) return new PriceFeedSettings(PriceFeed.NPN, "");
            throw missing;
        }
        JSONObject saved = SettingsVault.open(new String(sealed, StandardCharsets.UTF_8), SettingsVault.AAD_PRICE_FEED);
        return new PriceFeedSettings(saved.getString("provider"), saved.optString("apiKey"));
    }

    void save(Context ctx) throws Exception {
        JSONObject data = new JSONObject().put("provider", provider);
        if (hasKey()) data.put("apiKey", jupiterKey);
        byte[] sealed = SettingsVault.seal(data, SettingsVault.AAD_PRICE_FEED).getBytes(StandardCharsets.UTF_8);
        AtomicFile file = file(ctx);
        FileOutputStream out = file.startWrite();
        try { out.write(sealed); file.finishWrite(out); }
        catch (Exception failure) { file.failWrite(out); throw failure; }
    }

}
