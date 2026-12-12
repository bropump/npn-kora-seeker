package com.neiropay.seeker;

import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Base64;
import java.util.Date;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** A device-local service-account credential. The Solana signing key stays in Cloud KMS. */
final class CloudKms {
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String SIGNING = "SHA256withRSA";
    private static final Base64.Encoder URL64 = Base64.getUrlEncoder().withoutPadding();
    private static String cachedAlias, cachedToken;
    private static long expires;

    static String resourceName(String input) throws GeneralSecurityException {
        String path = input.trim();
        for (String prefix : new String[]{"https://cloudkms.googleapis.com/v1/", "//cloudkms.googleapis.com/"}) {
            if (path.startsWith(prefix)) { path = path.substring(prefix.length()); break; }
        }
        if (path.endsWith("/publicKey")) path = path.substring(0,path.length()-10);
        String[] parts = path.split("/",-1);
        if (parts.length == 5) path = "projects/" + parts[0] + "/locations/" + parts[1] + "/keyRings/"
            + parts[2] + "/cryptoKeys/" + parts[3] + "/cryptoKeyVersions/" + parts[4];
        if (!path.matches("projects/[A-Za-z0-9_-]{1,128}/locations/[A-Za-z0-9_-]{1,128}/keyRings/[A-Za-z0-9_-]{1,128}/cryptoKeys/[A-Za-z0-9_-]{1,128}/cryptoKeyVersions/[1-9][0-9]{0,18}"))
            throw new GeneralSecurityException("Check the project, location, key ring, key and version number.");
        return path;
    }

    static String identity(String account, String version) throws GeneralSecurityException {
        if (!account.matches("[a-z][a-z0-9-]{4,28}[a-z0-9]@[a-z0-9][a-z0-9-]{3,61}[a-z0-9]\\.iam\\.gserviceaccount\\.com"))
            throw new GeneralSecurityException("Enter a Google Cloud service account email.");
        if (!version.equals(resourceName(version))) throw new GeneralSecurityException("Use the full Google key version name.");
        return account + "\n" + version;
    }

    private static String alias(String identity) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.US_ASCII));
        return "npn.gcp.v1." + URL64.encodeToString(digest);
    }

    private static KeyStore store() throws Exception {
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        return keys;
    }

    static synchronized boolean registeredLocally(String account, String version) throws Exception {
        KeyStore keys = store();
        String key = alias(identity(account,version));
        if (!keys.containsAlias(key)) return false;
        try {
            ((java.security.cert.X509Certificate) keys.getCertificate(key)).checkValidity();
            return true;
        } catch (java.security.cert.CertificateExpiredException expired) { return false; }
    }

    // Only the public certificate leaves Android Keystore. Registration still requires a real proof.
    static synchronized String enrollment(String account, String version) throws Exception {
        String key = alias(identity(account,version));
        KeyStore keys = store();
        if (keys.containsAlias(key)) {
            try {
                ((java.security.cert.X509Certificate) keys.getCertificate(key)).checkValidity();
            } catch (java.security.cert.CertificateExpiredException expired) {
                // Rotate only the expired device credential on an explicit re-enrollment.
                keys.deleteEntry(key);
                if (key.equals(cachedAlias)) { cachedToken = null; cachedAlias = null; expires = 0; }
            }
        }
        if (!keys.containsAlias(key)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(key, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                .setKeySize(2048).setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setCertificateNotBefore(new Date(System.currentTimeMillis() - 300000L))
                .setCertificateNotAfter(new Date(System.currentTimeMillis() + 365L * 86400000L)).build());
            generator.generateKeyPair();
        }
        java.security.cert.X509Certificate cert = (java.security.cert.X509Certificate) keys.getCertificate(key);
        cert.checkValidity();
        cert.verify(cert.getPublicKey());
        String pem = "-----BEGIN CERTIFICATE-----\n" +
            Base64.getMimeEncoder(64,new byte[]{10}).encodeToString(cert.getEncoded()) +
            "\n-----END CERTIFICATE-----\n";
        return pem;
    }

    static String iamUrl(String account, String version) throws Exception {
        identity(account,version);
        String project = account.substring(account.indexOf('@')+1,account.indexOf(".iam.gserviceaccount.com"));
        return "https://console.cloud.google.com/iam-admin/serviceaccounts?project=" + project;
    }

    static String saveCertificate(android.content.Context context, String account, String version) throws Exception {
        String pem = enrollment(account,version);
        String code = URL64.encodeToString(MessageDigest.getInstance("SHA-256")
            .digest(pem.getBytes(StandardCharsets.US_ASCII))).substring(0,10);
        String filename = "NPN-" + code + ".pem";
        android.content.ContentResolver resolver = context.getContentResolver();
        android.content.ContentValues attrs = new android.content.ContentValues();
        attrs.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, filename);
        attrs.put(android.provider.MediaStore.MediaColumns.MIME_TYPE,"application/x-pem-file");
        attrs.put(android.provider.MediaStore.MediaColumns.IS_PENDING,1);
        android.net.Uri uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,attrs);
        if (uri == null) throw new java.io.IOException("Cannot create the certificate in Downloads.");
        try {
            try (java.io.OutputStream out = resolver.openOutputStream(uri,"w")) {
                if (out == null) throw new java.io.IOException("Cannot write the certificate.");
                out.write(pem.getBytes(StandardCharsets.US_ASCII));
            }
            attrs.clear();
            attrs.put(android.provider.MediaStore.MediaColumns.IS_PENDING,0);
            if (resolver.update(uri,attrs,null,null) != 1) throw new java.io.IOException("Cannot publish the certificate.");
            try (android.database.Cursor names = resolver.query(uri,new String[]{android.provider.MediaStore.MediaColumns.DISPLAY_NAME},null,null,null)) {
                if (names != null && names.moveToFirst()) return names.getString(0);
            }
            return filename;
        } catch (Exception e) {
            resolver.delete(uri,null,null);
            throw e;
        }
    }

    static synchronized void forget(byte[] config) throws Exception {
        JSONObject data = new JSONObject(new String(config,StandardCharsets.UTF_8));
        String key = alias(identity(data.getString("service_account"),data.getString("key_version")));
        KeyStore keys = store();
        if (keys.containsAlias(key)) keys.deleteEntry(key);
        if (key.equals(cachedAlias)) { cachedToken = null; cachedAlias = null; expires = 0; }
    }

    private static String encode(String json) {
        return URL64.encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    // Only invoked on demand by the Google client. Serialize refresh across concurrent requests.
    static synchronized String accessToken(String principal) throws Exception {
        String[] parts = principal.split("\n",-1);
        if (parts.length != 2) throw new GeneralSecurityException("Invalid Google identity");
        String key = alias(identity(parts[0],parts[1]));
        if (key.equals(cachedAlias) && SystemClock.elapsedRealtime() < expires) return cachedToken;
        KeyStore keys = store();
        PrivateKey credential = (PrivateKey) keys.getKey(key,null);
        if (credential == null) throw new GeneralSecurityException("Register this device in Google Cloud first.");
        try {
            ((java.security.cert.X509Certificate) keys.getCertificate(key)).checkValidity();
        } catch (java.security.cert.CertificateExpiredException expired) {
            throw new GeneralSecurityException("Save a new device certificate and upload it in Google Cloud.");
        }
        if (key.equals(cachedAlias) && SystemClock.elapsedRealtime() < expires) return cachedToken;
        long now = System.currentTimeMillis()/1000;
        String claims = new JSONObject().put("iss",parts[0]).put("aud",TOKEN_URL)
            .put("scope","https://www.googleapis.com/auth/cloudkms").put("iat",now - 30).put("exp",now + 300).toString();
        String unsigned = encode("{\"alg\":\"RS256\",\"typ\":\"JWT\"}") + "." + encode(claims);
        Signature signature = Signature.getInstance(SIGNING);
        signature.initSign(credential);
        signature.update(unsigned.getBytes(StandardCharsets.US_ASCII));
        String assertion = unsigned + "." + URL64.encodeToString(signature.sign());
        HttpsURLConnection http = (HttpsURLConnection) new URL(TOKEN_URL).openConnection();
        try {
            http.setInstanceFollowRedirects(false);
            http.setConnectTimeout(5000);
            http.setReadTimeout(6000);
            http.setUseCaches(false);
            http.setRequestMethod("POST");
            http.setRequestProperty("Content-Type","application/x-www-form-urlencoded");
            http.setDoOutput(true);
            try (java.io.OutputStream out = http.getOutputStream()) {
                out.write(("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=" + assertion).getBytes(StandardCharsets.US_ASCII));
            }
            if (http.getResponseCode() != 200) throw new GeneralSecurityException("Google could not verify this phone. Upload its public certificate to the service account, then retry.");
            ByteArrayOutputStream result = new ByteArrayOutputStream();
            try (InputStream stream = http.getInputStream()) {
                byte[] buffer = new byte[2048];
                for (int n; (n = stream.read(buffer)) != -1;) {
                    if (result.size() + n > 16384) throw new GeneralSecurityException("Invalid Google token response.");
                    result.write(buffer,0,n);
                }
            }
            JSONObject token = new JSONObject(result.toString("UTF-8"));
            String access = token.getString("access_token");
            long seconds = Math.min(3600,token.getLong("expires_in"));
            if (access.isBlank() || access.length()>8192 || access.chars().anyMatch(c -> c < 33 || c > 126) || seconds <= 90 || !"Bearer".equalsIgnoreCase(token.getString("token_type")))
                throw new GeneralSecurityException("Invalid Google authorization.");
            cachedToken = access;
            cachedAlias = key;
            expires = SystemClock.elapsedRealtime() + (seconds-90)*1000;
            return access;
        } finally { http.disconnect(); }
    }
}
