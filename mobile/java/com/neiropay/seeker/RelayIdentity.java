package com.neiropay.seeker;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.ProviderException;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.bouncycastle.math.ec.rfc8032.Ed25519;
import org.json.JSONObject;

/** Stable installation identity for the public route. The operator wallet remains the payer. */
final class RelayIdentity {
    static final String NODE_ROUTES = "relayNodeRoutes";
    static final String NODE = "relayNode";
    static final String LEGACY_PAYER = "legacyRelayPayer";
    private static final String HARDWARE_ALIAS = "npn.installation.relay.ed25519.v2";
    private static final String WRAP_ALIAS = "npn.installation.relay.wrap.v2";
    private static final String FALLBACK_FILE = "relay-identity-v2.json";

    private static volatile RelayIdentity cached;
    private final HardwareEd25519 hardware;
    private final JSONObject wrapped;
    final String id;

    private RelayIdentity(HardwareEd25519 hardware, JSONObject wrapped, String id) {
        this.hardware = hardware;
        this.wrapped = wrapped;
        this.id = id;
    }

    static synchronized RelayIdentity get(Context ctx) throws Exception {
        if (cached != null) return cached;
        Context app = ctx.getApplicationContext();
        // The Activity and foreground service run in separate processes; never race key generation.
        try (RandomAccessFile file = new RandomAccessFile(new File(app.getNoBackupFilesDir(), "relay-identity.lock"), "rw");
             FileLock lock = file.getChannel().lock()) {
            if (cached != null) return cached;
            AtomicFile fallback = new AtomicFile(new File(app.getNoBackupFilesDir(), FALLBACK_FILE));
            if (fallback.getBaseFile().exists()) {
                JSONObject entry = loadWrapped(fallback);
                cached = new RelayIdentity(null, entry, entry.getString("id"));
                return cached;
            }
            try {
                HardwareEd25519 hw = new HardwareEd25519(HARDWARE_ALIAS);
                cached = new RelayIdentity(hw, null, MainActivity.base58(hw.address));
                return cached;
            } catch (HardwareEd25519.UnsupportedHardware | java.security.NoSuchAlgorithmException | ProviderException unavailable) {
                cleanupUnusableAlias();
                JSONObject entry = createWrapped(fallback);
                cached = new RelayIdentity(null, entry, entry.getString("id"));
                return cached;
            }
        }
    }

    private static void cleanupUnusableAlias() {
        try {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            if (store.containsAlias(HARDWARE_ALIAS)) store.deleteEntry(HARDWARE_ALIAS);
        } catch (Exception ignored) {}
    }

    private static SecretKey wrapKey(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(WRAP_ALIAS, null);
        if (existing != null) return existing;
        if (!create) throw new GeneralSecurityException("Relay identity wrapping key unavailable");
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build());
        return gen.generateKey();
    }

    private static byte[] wrapAad(String id) {
        return ("relay-identity-v2:" + id).getBytes(StandardCharsets.US_ASCII);
    }

    private static JSONObject createWrapped(AtomicFile file) throws Exception {
        byte[] seed = new byte[32];
        WalletBackup.RANDOM.nextBytes(seed);
        try {
            String nodeId = MainActivity.base58(WalletBackup.publicKey(seed));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, wrapKey(true));
            cipher.updateAAD(wrapAad(nodeId));
            Base64.Encoder b64 = Base64.getEncoder();
            JSONObject entry = new JSONObject()
                .put("id", nodeId)
                .put("iv", b64.encodeToString(cipher.getIV()))
                .put("sealed", b64.encodeToString(cipher.doFinal(seed)));
            FileOutputStream out = file.startWrite();
            try {
                out.write(entry.toString().getBytes(StandardCharsets.UTF_8));
                file.finishWrite(out);
            } catch (Exception e) {
                file.failWrite(out);
                throw e;
            }
            return entry;
        } finally {
            Arrays.fill(seed, (byte) 0);
        }
    }

    private static JSONObject loadWrapped(AtomicFile file) throws Exception {
        JSONObject entry;
        try {
            entry = new JSONObject(new String(file.readFully(), StandardCharsets.UTF_8));
        } catch (FileNotFoundException missing) {
            throw new GeneralSecurityException("Relay identity file unavailable", missing);
        }
        byte[] seed = unwrapSeed(entry);
        try {
            String expected = entry.getString("id");
            if (!expected.equals(MainActivity.base58(WalletBackup.publicKey(seed)))) {
                throw new GeneralSecurityException("Relay identity mismatch");
            }
            return entry;
        } finally {
            Arrays.fill(seed, (byte) 0);
        }
    }

    private static byte[] unwrapSeed(JSONObject entry) throws Exception {
        String nodeId = entry.getString("id");
        Base64.Decoder b64 = Base64.getDecoder();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, wrapKey(false), new GCMParameterSpec(128, b64.decode(entry.getString("iv"))));
        cipher.updateAAD(wrapAad(nodeId));
        byte[] seed = cipher.doFinal(b64.decode(entry.getString("sealed")));
        if (seed.length != 32) {
            Arrays.fill(seed, (byte) 0);
            throw new GeneralSecurityException("Invalid relay identity key");
        }
        return seed;
    }

    private byte[] sign(byte[] bytes) throws Exception {
        if (hardware != null) return hardware.sign(bytes);
        byte[] seed = unwrapSeed(wrapped);
        try {
            byte[] sig = new byte[64];
            Ed25519.sign(seed, 0, bytes, 0, bytes.length, sig, 0);
            return sig;
        } finally {
            Arrays.fill(seed, (byte) 0);
        }
    }

    static String url(String origin, String node) { return origin + "/n/" + node; }

    static byte[] message(String origin, String node, String payer, String nonce) {
        if (!Relay.origin(origin).equals(origin) || origin.isEmpty() || !nonce.matches("[A-Za-z0-9_-]{43}"))
            throw new IllegalArgumentException("Invalid relay challenge.");
        Listing.key(node);
        Listing.key(payer);
        if (node.equals(payer)) throw new IllegalArgumentException("Relay identity must be independent of the operator wallet.");
        byte[] bytes = ("\0NPN-Relay/2\n" + origin + "\n" + node + "\n" + payer + "\n" + nonce).getBytes(StandardCharsets.UTF_8);
        bytes[0] = (byte) 0xff;
        return bytes;
    }

    JSONObject authenticate(String origin, OperatorKey wallet, String nonce, boolean payments) throws Exception {
        String payer = MainActivity.base58(wallet.address);
        byte[] bytes = message(origin, id, payer, nonce);
        return new JSONObject().put("type","auth").put("node",id).put("payer",payer)
                .put("nodeSignature",Base64.getEncoder().encodeToString(sign(bytes)))
                .put("walletSignature",Base64.getEncoder().encodeToString(wallet.sign(bytes))).put("payments",payments);
    }

    static boolean preferNode(boolean hasSetting, boolean setting, String previousUrl, String previousWallet) {
        if (hasSetting) return setting;
        if (previousUrl.isEmpty() || previousWallet.isEmpty()) return true;
        // An update must leave an existing wallet-based listing reachable until its owner chooses migration.
        try {
            String path = java.net.URI.create(previousUrl).getRawPath();
            return path != null && path.startsWith("/n/");
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    // A wallet-based listing belongs to its original payer. Other wallets use this installation's route.
    static String legacyPayer(JSONObject settings, JSONObject previous, String active) {
        if (preferNode(settings.has(NODE_ROUTES), settings.optBoolean(NODE_ROUTES),
                previous.optString("url"), previous.optString("payer"))) return "";
        String owner = settings.optString(LEGACY_PAYER);
        if (!owner.isEmpty()) return owner;
        return previous.optString("payer", active);
    }

    private static final String WRONG = "Saved relay identity does not match this installation. Review your relay settings.";
    static void requireIdentity(String savedNode, String actual) throws GeneralSecurityException {
        if (!savedNode.isEmpty() && !savedNode.equals(actual)) throw new GeneralSecurityException(WRONG);
    }
}
