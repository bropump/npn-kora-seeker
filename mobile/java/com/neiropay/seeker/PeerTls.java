package com.neiropay.seeker;

import android.security.keystore.*;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.Date;
import java.util.concurrent.*;
import javax.net.ssl.*;
import javax.security.auth.x500.X500Principal;

final class PeerTls implements AutoCloseable {
    private static final String ALIAS = "neiropay.peer.tls.v2";
    final String pem;
    private final SSLServerSocket server;
    private final Semaphore slots = new Semaphore(32);
    private final ExecutorService workers = Executors.newCachedThreadPool();
    final int backend;
    PeerTls(int port) throws Exception {
        backend = port;
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("EC", "AndroidKeyStore");
            gen.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384)
                .setCertificateSubject(new X500Principal("CN=neiro-operator.invalid"))
                .setCertificateNotBefore(new Date(System.currentTimeMillis() - 86400000L)).setCertificateNotAfter(new Date(System.currentTimeMillis() + 315360000000L)).build());
            gen.generateKeyPair();
        }
        X509Certificate cert = (X509Certificate) ks.getCertificate(ALIAS); cert.verify(cert.getPublicKey());
        Rpc.invalidate();
        pem = "-----BEGIN CERTIFICATE-----\n" + Base64.encodeToString(cert.getEncoded(), Base64.DEFAULT).trim() + "\n-----END CERTIFICATE-----\n";
        PrivateKey key = (PrivateKey) ks.getKey(ALIAS, null);
        X509KeyManager manager = new X509KeyManager() {
            public String[] getClientAliases(String t, java.security.Principal[] p) { return null; }
            public String chooseClientAlias(String[] t, java.security.Principal[] p, Socket s) { return null; }
            public String[] getServerAliases(String t, java.security.Principal[] p) { return "EC".equals(t) ? new String[]{ALIAS} : null; }
            public String chooseServerAlias(String t, java.security.Principal[] p, Socket s) { return "EC".equals(t) ? ALIAS : null; }
            public X509Certificate[] getCertificateChain(String a) { return ALIAS.equals(a) ? new X509Certificate[]{cert} : null; }
            public PrivateKey getPrivateKey(String a) { return ALIAS.equals(a) ? key : null; }
        };
        SSLContext ssl = SSLContext.getInstance("TLS"); ssl.init(new KeyManager[]{manager}, null, null);
        server = (SSLServerSocket) ssl.getServerSocketFactory().createServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 8788), 32);
        server.setEnabledProtocols(new String[]{"TLSv1.3", "TLSv1.2"});
        workers.execute(this::accept);
    }
    private void accept() {
        while (!server.isClosed()) try {
            SSLSocket client = (SSLSocket) server.accept();
            if (!slots.tryAcquire()) { client.close(); continue; }
            workers.execute(() -> relay(client));
        } catch (IOException | RejectedExecutionException e) { if (server.isClosed()) return; }
    }
    private static void copy(Socket from, Socket to) throws IOException {
        byte[] buf = new byte[16384]; int count; InputStream in = from.getInputStream(); OutputStream out = to.getOutputStream();
        while ((count = in.read(buf)) != -1) { out.write(buf, 0, count); out.flush(); }
    }
    private void relay(SSLSocket client) {
        try (SSLSocket peer = client; Socket local = new Socket()) {
            peer.setTcpNoDelay(true);
            peer.setSoTimeout(15000);
            peer.startHandshake();
            peer.setSoTimeout(300000);
            local.setTcpNoDelay(true);
            local.connect(new InetSocketAddress("127.0.0.1", backend), 1500);
            local.setSoTimeout(300000);
            workers.execute(() -> { try { copy(peer, local); } catch (IOException ignored) {} finally { try { local.shutdownOutput(); } catch (IOException ignored) {} } });
            copy(local, peer);
        } catch (IOException | RejectedExecutionException e) {
            android.util.Log.d("NeiroPeer", "Peer connection ended: " + e.getClass().getSimpleName() + " " + e.getMessage());
        } finally { slots.release(); }
    }
    public void close() { try { server.close(); } catch (IOException ignored) {} workers.shutdownNow(); }
}
