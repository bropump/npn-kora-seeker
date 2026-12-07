package com.neiropay.seeker;

import android.app.Application;
import android.os.SystemClock;
import android.security.keystore.*;
import android.util.AtomicFile;
import android.util.Base64;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Created separately in the UI and operator processes. Enrollment uses an app-private file lock. */
public final class ManagedRpc extends Application {
    static final String URL = "https://rpc.neiropay.app";
    static final String EMPTY_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    public static final class AuthRejectedException extends IOException {
        static final String MESSAGE = "Managed RPC requires the official signed NPN release on a verified Seeker. Enter your own HTTPS mainnet RPC in Settings.";
        AuthRejectedException() { super(MESSAGE); }
    }
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final long SESSION_MARGIN_MS = 30_000L;
    private static final long SESSION_REFRESH_COOLDOWN_MS = 15_000L;

    private static final class KeyEntry {
        final String alias;
        final PrivateKey key;
        KeyEntry(String alias, PrivateKey key) { this.alias = alias; this.key = key; }
    }

    private static final class SessionEntry {
        final SecretKeySpec key;
        final long until;
        SessionEntry(byte[] secret, long until) {
            this.key = new SecretKeySpec(secret, "HmacSHA256");
            this.until = until;
        }
    }

    private static final ThreadLocal<MessageDigest> SHA256 = ThreadLocal.withInitial(() -> {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    });
    private static final ThreadLocal<SecureRandom> RANDOM = ThreadLocal.withInitial(SecureRandom::new);
    private static final ThreadLocal<Mac> HMAC = ThreadLocal.withInitial(() -> {
        try { return Mac.getInstance("HmacSHA256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    });

    private static final Object KEY_LOCK = new Object();
    private static File dir;
    private static volatile String payer;
    private static volatile KeyEntry cachedKeyEntry;
    private static volatile SessionEntry session;
    private static volatile long nextEnrollmentCheck;
    private static volatile long nextSessionRefresh;

    @Override public void onCreate() { super.onCreate(); dir = getNoBackupFilesDir(); }
    private static byte[] utf(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private static String b64(byte[] bytes) { return Base64.encodeToString(bytes, Base64.NO_WRAP); }
    private static String hex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }
    private static String fastNonce() {
        byte[] bytes = new byte[16];
        RANDOM.get().nextBytes(bytes);
        return hex(bytes);
    }
    private static String sha256Hex(byte[] body) {
        MessageDigest md = SHA256.get();
        md.reset();
        return hex(md.digest(body));
    }
    private static String signWithHmac(SecretKeySpec key, byte[] msg) throws Exception {
        Mac mac = HMAC.get();
        mac.init(key);
        return b64(mac.doFinal(msg));
    }
    private static void maybeSaveSession(JSONObject reply) {
        if (reply == null) return;
        String encoded = reply.optString("sessionKey", "");
        long until = reply.optLong("sessionUntil", 0L);
        if (encoded.isEmpty() || until <= System.currentTimeMillis() + SESSION_MARGIN_MS) return;
        try {
            byte[] raw = Base64.decode(encoded, Base64.DEFAULT);
            if (raw.length == 32) {
                session = new SessionEntry(raw, until);
            }
        } catch (IllegalArgumentException ignored) {}
    }

    private static KeyStore store() throws Exception { KeyStore k = KeyStore.getInstance("AndroidKeyStore"); k.load(null); return k; }
    private static PrivateKey loadKey(String alias) throws Exception {
        if (alias == null || alias.isEmpty()) return null;
        KeyEntry entry = cachedKeyEntry;
        if (entry != null && alias.equals(entry.alias)) return entry.key;
        synchronized (KEY_LOCK) {
            entry = cachedKeyEntry;
            if (entry != null && alias.equals(entry.alias)) return entry.key;
            PrivateKey key = (PrivateKey) store().getKey(alias, null);
            if (key != null) {
                cachedKeyEntry = new KeyEntry(alias, key);
                return key;
            }
            if (entry != null && alias.equals(entry.alias)) {
                cachedKeyEntry = null;
            }
            return null;
        }
    }
    private static void cacheKey(String alias, PrivateKey key) {
        synchronized (KEY_LOCK) {
            cachedKeyEntry = new KeyEntry(alias, key);
        }
    }
    private static void clearCachedKey(String alias) {
        synchronized (KEY_LOCK) {
            KeyEntry entry = cachedKeyEntry;
            if (entry != null && (alias == null || alias.isEmpty() || alias.equals(entry.alias))) {
                cachedKeyEntry = null;
            }
        }
    }
    private static String signWithKey(PrivateKey key, byte[] msg) throws Exception {
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(key);
        signer.update(msg);
        return b64(signer.sign());
    }
    private static String signProof(String alias, byte[] msg) throws Exception {
        PrivateKey key = loadKey(alias);
        if (key != null) {
            try {
                return signWithKey(key, msg);
            } catch (GeneralSecurityException | ProviderException stale) {
                clearCachedKey(alias);
            }
        }
        // Another process may have rotated and deleted the old alias; re-read disk once before re-enrolling.
        String diskAlias = current();
        if (!diskAlias.isEmpty() && !diskAlias.equals(alias)) {
            PrivateKey fresh = loadKey(diskAlias);
            if (fresh != null) {
                try {
                    return signWithKey(fresh, msg);
                } catch (GeneralSecurityException | ProviderException stale) {
                    clearCachedKey(diskAlias);
                }
            }
        }
        throw new EnrollmentExpired();
    }
    private static AtomicFile state() { return new AtomicFile(new File(dir, "rpc-device-key")); }
    private static String current() { try { return new String(state().readFully(), StandardCharsets.UTF_8); } catch (IOException e) { return ""; } }
    private static final class EnrollmentExpired extends IOException {}
    private static String post(String path, byte[] body, String alias, SessionEntry activeSession) throws Exception {
        String nonce = "", time = "", proof = "";
        boolean useSession = activeSession != null;
        if (useSession || !alias.isEmpty()) {
            nonce = fastNonce();
            time = Long.toString(System.currentTimeMillis());
            String hash = sha256Hex(body);
            String msg = "NPN RPC v1\n" + payer + "\n" + time + "\n" + nonce + "\n" + hash;
            proof = useSession ? signWithHmac(activeSession.key, utf(msg)) : signProof(alias, utf(msg));
        }
        HttpURLConnection c = (HttpURLConnection) new java.net.URL(URL + path).openConnection();
        c.setInstanceFollowRedirects(false); c.setConnectTimeout(8000); c.setReadTimeout(25000);
        c.setRequestMethod("POST"); c.setDoOutput(true); c.setRequestProperty("Content-Type", "application/json");
        boolean ok = false;
        try {
            c.setRequestProperty("NPN-Payer", payer);
            if (useSession || !alias.isEmpty()) {
                if (useSession) c.setRequestProperty("NPN-Session", "1");
                c.setRequestProperty("NPN-Nonce", nonce);
                c.setRequestProperty("NPN-Time", time);
                c.setRequestProperty("NPN-Proof", proof);
            }
            try (OutputStream out = c.getOutputStream()) { out.write(body); }
            int code = c.getResponseCode();
            if (code == 401) throw new EnrollmentExpired();
            if (code == 403) throw new AuthRejectedException();
            if (code != 200) throw new IOException("Managed RPC returned HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                byte[] result = in.readNBytes(2_000_001);
                if (result.length > 2_000_000) throw new IOException("RPC response too large");
                ok = true;
                return new String(result, StandardCharsets.UTF_8);
            }
        } finally {
            if (!ok) c.disconnect();
        }
    }
    private static synchronized String enroll(String previous) throws Exception {
        session = null;
        try (RandomAccessFile f = new RandomAccessFile(new File(dir, "rpc-enrollment.lock"), "rw"); FileLock lock = f.getChannel().lock()) {
            OperatorKey operator = new OperatorKey(OperatorKey.MAINNET);
            payer = MainActivity.base58(operator.address);
            String old = current();
            if (!old.isEmpty() && !old.equals(previous) && loadKey(old) != null) return old;
            String challenge = new JSONObject(post("/challenge", utf("{}"), "", null)).getString("challenge");
            byte[] nonce = Base64.decode(challenge, Base64.DEFAULT); if (nonce.length != 32) throw new IOException("Invalid gateway challenge");
            String alias = "npn.rpc." + UUID.randomUUID(); KeyStore k = store(); boolean saved = false;
            try {
                KeyPairGenerator gen = KeyPairGenerator.getInstance("EC", "AndroidKeyStore");
                gen.initialize(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256)
                    .setDevicePropertiesAttestationIncluded(true).setAttestationChallenge(nonce).build());
                KeyPair pair = gen.generateKeyPair(); JSONArray chain = new JSONArray();
                for (java.security.cert.Certificate cert : k.getCertificateChain(alias)) chain.put(b64(cert.getEncoded()));
                byte[] msg = utf("NPN device enrollment v1\n" + payer + "\n" + challenge + "\n" + b64(pair.getPublic().getEncoded()));
                byte[] proof = new byte[msg.length + 1]; proof[0] = (byte) 255; System.arraycopy(msg, 0, proof, 1, msg.length);
                JSONObject request = new JSONObject().put("chain", chain).put("challenge", challenge)
                    .put("proof", signWithKey(pair.getPrivate(), msg)).put("operator", b64(operator.sign(proof)));
                JSONObject enrollReply = new JSONObject(post("/enroll", utf(request.toString()), "", null));
                if (!enrollReply.getBoolean("enrolled")) throw new IOException("Device verification failed");
                AtomicFile file = state(); FileOutputStream stream = file.startWrite();
                try { stream.write(utf(alias)); file.finishWrite(stream); } catch (Exception e) { file.failWrite(stream); throw e; }
                cacheKey(alias, pair.getPrivate());
                maybeSaveSession(enrollReply);
                saved = true;
                if (old.startsWith("npn.rpc.")) try { k.deleteEntry(old); } catch (Exception ignored) {}
                return alias;
            } finally {
                if (!saved) try { k.deleteEntry(alias); } catch (Exception ignored) {}
            }
        }
    }
    static String send(String json) throws Exception {
        return signedPost("/", utf(json));
    }
    static java.util.Map<String, String> wsHeaders(boolean forceReenroll) throws Exception {
        KeyEntry entry = cachedKeyEntry;
        String alias = entry != null ? entry.alias : current();
        if (forceReenroll) {
            clearCachedKey(alias);
            alias = enroll(alias);
        } else if (alias.isEmpty() || payer == null) {
            alias = enroll("");
        }
        String nonce = fastNonce();
        String time = Long.toString(System.currentTimeMillis());
        String msg = "NPN RPC v1\n" + payer + "\n" + time + "\n" + nonce + "\n" + EMPTY_SHA256;
        String proof;
        try {
            proof = signProof(alias, utf(msg));
        } catch (EnrollmentExpired e) {
            clearCachedKey(alias);
            alias = enroll(alias);
            proof = signProof(alias, utf(msg));
        }
        java.util.LinkedHashMap<String, String> headers = new java.util.LinkedHashMap<>(4);
        headers.put("NPN-Payer", payer);
        headers.put("NPN-Time", time);
        headers.put("NPN-Nonce", nonce);
        headers.put("NPN-Proof", proof);
        return headers;
    }
    static void ensureRelayEnrollment() throws Exception {
        long now = SystemClock.elapsedRealtime();
        if (now < nextEnrollmentCheck) return;
        JSONObject reply = new JSONObject(signedPostEcdsa("/status", utf("{}")));
        if (!reply.getBoolean("enrolled")) throw new IOException("Device verification failed");
        maybeSaveSession(reply);
        nextEnrollmentCheck = now + 60000;
    }
    static void prewarmAsync() {
        if (dir == null) return;
        long now = SystemClock.elapsedRealtime();
        if (now < nextSessionRefresh) return;
        nextSessionRefresh = now + SESSION_REFRESH_COOLDOWN_MS;
        Chain.IO.execute(() -> {
            try {
                JSONObject reply = new JSONObject(signedPostEcdsa("/status", utf("{}")));
                if (reply.optBoolean("enrolled")) {
                    maybeSaveSession(reply);
                    nextEnrollmentCheck = SystemClock.elapsedRealtime() + 60000;
                }
            } catch (Exception ignored) {}
        });
    }
    private static String signedPost(String path, byte[] body) throws Exception {
        KeyEntry entry = cachedKeyEntry;
        String alias = entry != null ? entry.alias : current();
        if (alias.isEmpty() || payer == null) alias = enroll("");
        SessionEntry active = session;
        if (active != null) {
            if (System.currentTimeMillis() < active.until - SESSION_MARGIN_MS) {
                try {
                    return post(path, body, alias, active);
                } catch (EnrollmentExpired | AuthRejectedException sessionRejected) {
                    if (session == active) session = null;
                    prewarmAsync();
                }
            } else {
                if (session == active) session = null;
                prewarmAsync();
            }
        }
        return signedPostEcdsaWithAlias(path, body, alias);
    }
    private static String signedPostEcdsa(String path, byte[] body) throws Exception {
        KeyEntry entry = cachedKeyEntry;
        String alias = entry != null ? entry.alias : current();
        if (alias.isEmpty() || payer == null) alias = enroll("");
        return signedPostEcdsaWithAlias(path, body, alias);
    }
    private static String signedPostEcdsaWithAlias(String path, byte[] body, String alias) throws Exception {
        try {
            return post(path, body, alias, null);
        } catch (EnrollmentExpired e) {
            clearCachedKey(alias);
            String diskAlias = current();
            if (!diskAlias.isEmpty() && !diskAlias.equals(alias) && loadKey(diskAlias) != null) {
                try {
                    return post(path, body, diskAlias, null);
                } catch (EnrollmentExpired again) {
                    clearCachedKey(diskAlias);
                    return post(path, body, enroll(diskAlias), null);
                }
            }
            return post(path, body, enroll(alias), null);
        }
    }
}
