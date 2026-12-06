package com.neiropay.seeker;

import org.json.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Arrays;
import javax.net.ssl.*;

final class Rpc {
    private static final String PEER_ALIAS = "neiropay.peer.tls.v2";
    private static volatile SSLSocketFactory factory;
    private static byte[] cachedCert;

    static synchronized void invalidate() {
        factory = null;
        cachedCert = null;
    }

    private static SSLSocketFactory peerFactory() throws Exception {
        SSLSocketFactory current = factory;
        if (current != null) return current;
        synchronized (Rpc.class) {
            if (factory != null) return factory;
            return rebuildFactory();
        }
    }

    private static synchronized boolean refreshIfCertChanged() {
        try {
            KeyStore device = KeyStore.getInstance("AndroidKeyStore"); device.load(null);
            java.security.cert.Certificate cert = device.getCertificate(PEER_ALIAS);
            if (cert == null) {
                invalidate();
                return false;
            }
            byte[] encoded = cert.getEncoded();
            if (cachedCert != null && Arrays.equals(cachedCert, encoded)) {
                return false;
            }
            buildFactory(cert, encoded);
            return true;
        } catch (Exception e) {
            invalidate();
            return false;
        }
    }

    private static SSLSocketFactory rebuildFactory() throws Exception {
        KeyStore device = KeyStore.getInstance("AndroidKeyStore"); device.load(null);
        java.security.cert.Certificate cert = device.getCertificate(PEER_ALIAS);
        if (cert == null) throw new IOException("Operator certificate unavailable");
        return buildFactory(cert, cert.getEncoded());
    }

    private static SSLSocketFactory buildFactory(java.security.cert.Certificate cert, byte[] encoded) throws Exception {
        KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType()); trust.load(null);
        trust.setCertificateEntry("operator", cert);
        TrustManagerFactory tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()); tm.init(trust);
        SSLContext ssl = SSLContext.getInstance("TLS"); ssl.init(null, tm.getTrustManagers(), null);
        factory = ssl.getSocketFactory();
        cachedCert = encoded;
        return factory;
    }

    static JSONObject call(String method, String token, int timeout) throws Exception {
        JSONObject body = new JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", method).put("params", new JSONObject());
        JSONObject r = forward(body, token, timeout);
        if (r.has("error")) throw new IOException("Kora RPC error " + r.getJSONObject("error").optInt("code"));
        return r.getJSONObject("result");
    }

    static JSONObject forward(JSONObject body, String token, int timeout) throws Exception {
        try {
            return forwardOnce(body, token, timeout, peerFactory());
        } catch (SSLException e) {
            if (refreshIfCertChanged()) {
                return forwardOnce(body, token, timeout, peerFactory());
            }
            throw e;
        }
    }

    /** Direct loopback HTTP/1.1 keep-alive path for in-process Relay -> Kora traffic (no PeerTls hop). */
    static JSONObject forwardDirect(int port, JSONObject body, String token, int timeout) throws Exception {
        if (port <= 0 || port > 65535) throw new IllegalArgumentException("Invalid local Kora port");
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + port).openConnection(Proxy.NO_PROXY);
        c.setInstanceFollowRedirects(false);
        return execute(c, body, token, timeout);
    }

    private static JSONObject forwardOnce(JSONObject body, String token, int timeout, SSLSocketFactory socketFactory) throws Exception {
        HttpsURLConnection c = (HttpsURLConnection) new URL("https://127.0.0.1:8788").openConnection(Proxy.NO_PROXY);
        c.setSSLSocketFactory(socketFactory);
        // Trust is pinned exclusively to the app's self-signed Keystore certificate above.
        c.setHostnameVerifier((host, session) -> host.equals("127.0.0.1"));
        c.setInstanceFollowRedirects(false);
        return execute(c, body, token, timeout);
    }

    private static JSONObject execute(HttpURLConnection c, JSONObject body, String token, int timeout) throws Exception {
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        boolean ok = false;
        try {
            c.setConnectTimeout(600); c.setReadTimeout(timeout);
            c.setRequestMethod("POST"); c.setDoOutput(true);
            c.setRequestProperty("content-type", "application/json");
            c.setRequestProperty("x-api-key", token);
            try (OutputStream out = c.getOutputStream()) { out.write(payload); }
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            String response;
            try (InputStream in = c.getInputStream()) {
                byte[] data = in.readNBytes(2_000_001);
                if (data.length > 2_000_000) throw new IOException("Local RPC response too large");
                response = new String(data, StandardCharsets.UTF_8);
            }
            ok = true;
            return new JSONObject(response);
        } finally {
            if (!ok) c.disconnect();
        }
    }
}
