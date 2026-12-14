package com.neiropay.seeker;

import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

/** Protects operator configuration that may contain private RPC access tokens. */
final class SettingsVault {
    private static final String ALIAS = "neiropay.operator.settings";
    static final String AAD_SETTINGS = "npn-settings-v1";
    static final String AAD_SESSION = "npn-operator-session-v1";
    static final String AAD_PRICE_FEED = "npn-price-feed-v1";

    private static SecretKey key(boolean create) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        SecretKey existing = (SecretKey) ks.getKey(ALIAS, null);
        if (existing != null) return existing;
        if (!create) throw new IllegalStateException("Saved settings key unavailable");
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build());
        return g.generateKey();
    }

    static String seal(JSONObject values) throws Exception {
        return seal(values, AAD_SETTINGS);
    }

    static String seal(JSONObject values, String context) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key(true));
        if (context != null && !context.isEmpty()) {
            c.updateAAD(context.getBytes(StandardCharsets.UTF_8));
        }
        String iv = Base64.encodeToString(c.getIV(), Base64.NO_WRAP);
        String data = Base64.encodeToString(c.doFinal(values.toString().getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        return iv + "." + data;
    }

    static void save(SharedPreferences prefs, JSONObject values) throws Exception {
        if (!prefs.edit().putString("protectedSettings", seal(values, AAD_SETTINGS)).commit()) {
            throw new IllegalStateException("Could not save settings");
        }
    }

    static JSONObject loadOperator(android.content.Context context) throws Exception {
        return load(context.getSharedPreferences("settings", 0));
    }

    static JSONObject load(SharedPreferences prefs) throws Exception {
        String encoded = prefs.getString("protectedSettings", null);
        if (encoded == null) return new JSONObject();
        return open(encoded, AAD_SETTINGS);
    }

    static JSONObject open(String encoded) throws Exception {
        return open(encoded, AAD_SETTINGS);
    }

    static JSONObject open(String encoded, String context) throws Exception {
        if (encoded == null || encoded.isEmpty()) throw new IllegalArgumentException("Invalid settings payload");
        String[] parts = encoded.split("\\.", -1);
        if (parts.length != 2 || parts[0].isEmpty() || parts[1].isEmpty()) throw new IllegalArgumentException("Invalid settings format");
        byte[] iv = Base64.decode(parts[0], Base64.NO_WRAP);
        if (iv.length != 12) throw new IllegalArgumentException("Invalid settings IV length");
        byte[] data = Base64.decode(parts[1], Base64.NO_WRAP);
        if (data.length < 16) throw new IllegalArgumentException("Invalid settings ciphertext");
        SecretKey secretKey = key(false);
        if (context != null && !context.isEmpty()) {
            try {
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(128, iv));
                c.updateAAD(context.getBytes(StandardCharsets.UTF_8));
                return new JSONObject(new String(c.doFinal(data), StandardCharsets.UTF_8));
            } catch (AEADBadTagException legacy) {
                // Backwards-compatible fallback for pre-0.31.0 files encrypted without AAD.
            }
        }
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(128, iv));
        return new JSONObject(new String(c.doFinal(data), StandardCharsets.UTF_8));
    }
}
