package com.neiropay.seeker;

import android.content.Context;
import android.content.ContextWrapper;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.bouncycastle.math.ec.rfc8032.Ed25519;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.*;
import static org.junit.Assert.*;

/** Uses the QA-only loopback build of the native provider. The release always contacts Privy. */
@RunWith(AndroidJUnit4.class)
public class PrivyWalletTest {
    @Test public void connectSelectSignAndDisconnect() throws Exception {
        org.junit.Assume.assumeTrue("Run with a loopback provider fixture",
            "yes".equals(InstrumentationRegistry.getArguments().getString("privyFixture")));
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue(target.getPackageName().endsWith(".uicheck"));
        File dir = Files.createTempDirectory(target.getCacheDir().toPath(),"provider-").toFile();
        Context app = new ContextWrapper(target) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getFilesDir() { return dir; }
            @Override public File getNoBackupFilesDir() { return dir; }
        };
        byte[] creds = new JSONObject().put("app_id","npn-test").put("app_secret","disposable-secret")
            .put("wallet_id","fixture").put("auth_key","").toString().getBytes(StandardCharsets.UTF_8);
        try (Provider p = new Provider()) {
            WalletCatalog catalog = new WalletCatalog(app);
            String local = catalog.create("Local");
            catalog.select(local);
            String address;
            try { address = catalog.connectPrivy("Remote",creds); }
            catch (Exception e) {
                if (p.failure.get() != null) throw new AssertionError("TLS fixture failed",p.failure.get());
                throw e;
            }
            assertEquals(p.address,address);
            assertEquals(local,catalog.info().getString("payer"));
            String file = new String(Files.readAllBytes(new File(dir,"wallets-v1.json").toPath()),StandardCharsets.UTF_8);
            assertFalse(file.contains("disposable-secret"));
            assertThrows(java.security.GeneralSecurityException.class, () -> catalog.backup(address,"testing passphrase".toCharArray()));
            catalog.select(address);
            OperatorKey key = new OperatorKey(app,OperatorKey.MAINNET);
            byte[] challenge = "NPN owner challenge".getBytes(StandardCharsets.UTF_8);
            assertTrue(Ed25519.verify(key.sign(challenge),0,key.address,0,challenge,0,challenge.length));
            byte[] otherSeed = new byte[32]; WalletBackup.RANDOM.nextBytes(otherSeed);
            byte[] other = WalletBackup.publicKey(otherSeed);
            byte[] wire = Base64.getDecoder().decode(Engine.transferDraft(address,WalletBackup.base58(other),WalletBackup.base58(new byte[32]),1,false).split(" ")[0]);
            byte[] sig = key.signTransaction(wire);
            assertTrue(Ed25519.verify(sig,0,key.address,0,wire,65,wire.length-65));
            // An unbroadcast transaction with a customer signature already in its second slot.
            ByteArrayOutputStream msg = new ByteArrayOutputStream();
            msg.write(new byte[]{2,0,0,2}); msg.write(key.address); msg.write(other); msg.write(new byte[32]); msg.write(0);
            byte[] message = msg.toByteArray(), customer = sign(otherSeed,message);
            ByteArrayOutputStream tx = new ByteArrayOutputStream();
            tx.write(2); tx.write(new byte[64]); tx.write(customer); tx.write(message);
            byte[] cosigned = tx.toByteArray();
            sig = Engine.privySign(app,creds,key.address,cosigned,true);
            assertTrue(Ed25519.verify(sig,0,key.address,0,message,0,message.length));
            assertArrayEquals(customer,p.customer.get());
            assertArrayEquals(customer,Arrays.copyOfRange(cosigned,65,129));
            p.corrupt.set(true);
            assertThrows(java.security.GeneralSecurityException.class, () -> key.signTransaction(wire));
            assertTrue(p.proofs.get() >= 3);
            assertEquals(3,p.transactions.get());
            p.requireAuthorization.set(true);
            assertThrows(java.security.GeneralSecurityException.class, () -> key.sign(challenge));
            java.security.KeyPairGenerator keys = java.security.KeyPairGenerator.getInstance("EC");
            keys.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
            byte[] pkcs8 = keys.generateKeyPair().getPrivate().getEncoded();
            String auth = "wallet-auth:" + Base64.getEncoder().encodeToString(pkcs8);
            Arrays.fill(pkcs8,(byte)0);
            byte[] authorized = new JSONObject(new String(creds,StandardCharsets.UTF_8)).put("auth_key",auth)
                .toString().getBytes(StandardCharsets.UTF_8);
            sig = Engine.privySign(app,authorized,key.address,challenge,false);
            assertTrue(Ed25519.verify(sig,0,key.address,0,challenge,0,challenge.length));
            assertTrue(p.sawAuthorization.get());
            Arrays.fill(authorized,(byte)0);
            catalog.select(local);
            assertThrows(java.security.GeneralSecurityException.class, () -> key.sign(challenge));
            catalog.remove(address); catalog.deleteRemoved(address);
            assertEquals(local,catalog.info().getString("payer"));
            assertNull(p.failure.get());
        }
    }

    private static byte[] sign(byte[] seed, byte[] message) {
        byte[] signature = new byte[64]; Ed25519.sign(seed,0,message,0,message.length,signature,0); return signature;
    }

    private static final class Provider implements AutoCloseable {
        final byte[] seed = new byte[32];
        final String address;
        final ServerSocket server;
        final Thread listener;
        final AtomicInteger proofs = new AtomicInteger(), transactions = new AtomicInteger();
        final AtomicBoolean corrupt = new AtomicBoolean(), requireAuthorization = new AtomicBoolean(), sawAuthorization = new AtomicBoolean();
        final AtomicReference<byte[]> customer = new AtomicReference<>();
        final AtomicReference<Throwable> failure = new AtomicReference<>();

        Provider() throws Exception {
            WalletBackup.RANDOM.nextBytes(seed); address = WalletBackup.base58(WalletBackup.publicKey(seed));
            java.security.KeyStore keys = java.security.KeyStore.getInstance("PKCS12");
            char[] password = "disposable-fixture".toCharArray();
            try (InputStream input = InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("loopback-privy.p12")) {
                keys.load(input,password);
            }
            javax.net.ssl.KeyManagerFactory km = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm());
            km.init(keys,password);
            javax.net.ssl.SSLContext tls = javax.net.ssl.SSLContext.getInstance("TLS");
            tls.init(km.getKeyManagers(),null,null);
            server = tls.getServerSocketFactory().createServerSocket(28993,5,InetAddress.getByName("127.0.0.1"));
            listener = new Thread(() -> {
                while (!server.isClosed()) try (Socket client = server.accept()) { respond(client); }
                catch (Throwable ex) { if (!server.isClosed()) failure.set(ex); }
            });
            listener.start();
        }

        private void respond(Socket socket) throws Exception {
            socket.setSoTimeout(5000);
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            String request = in.readLine(), line;
            int length = 0;
            String authorization = "";
            long expiry = 0;
            while (!(line=in.readLine()).isEmpty()) {
                int colon = line.indexOf(':');
                if (colon < 0) continue;
                String value = line.substring(colon+1).trim();
                switch (line.substring(0,colon).toLowerCase(java.util.Locale.ROOT)) {
                    case "content-length": length = Integer.parseInt(value); break;
                    case "privy-authorization-signature": authorization = value; break;
                    case "privy-request-expiry": expiry = Long.parseLong(value); break;
                }
            }
            JSONObject response;
            if (request.startsWith("GET /wallets/fixture ")) {
                response = new JSONObject().put("id","fixture").put("address",address).put("chain_type","solana");
            } else {
                assertTrue(request.startsWith("POST /wallets/fixture/rpc "));
                char[] body = new char[length];
                for (int i=0;i<length;) { int n=in.read(body,i,length-i); if (n<0) throw new EOFException(); i+=n; }
                if (requireAuthorization.get()) {
                    if (authorization.isEmpty()) {
                        socket.getOutputStream().write("HTTP/1.1 403 Forbidden\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                        return;
                    }
                    assertTrue(Base64.getDecoder().decode(authorization).length >= 64);
                    assertTrue(expiry > System.currentTimeMillis());
                    sawAuthorization.set(true);
                }
                JSONObject call = new JSONObject(new String(body)), params = call.getJSONObject("params");
                String method = call.getString("method"); JSONObject data = new JSONObject().put("encoding","base64");
                if ("signMessage".equals(method)) {
                    proofs.incrementAndGet();
                    byte[] message = Base64.getDecoder().decode(params.getString("message"));
                    data.put("signature",Base64.getEncoder().encodeToString(sign(seed,message)));
                } else {
                    assertEquals("signTransaction",method);
                    transactions.incrementAndGet();
                    byte[] wire = Base64.getDecoder().decode(params.getString("transaction"));
                    if (wire[0] == 2) customer.set(Arrays.copyOfRange(wire,65,129));
                    if (corrupt.get()) wire[wire.length-1] ^= 1;
                    byte[] signature = sign(seed,Arrays.copyOfRange(wire,1+64*wire[0],wire.length));
                    System.arraycopy(signature,0,wire,1,64);
                    data.put("signed_transaction",Base64.getEncoder().encodeToString(wire));
                }
                response = new JSONObject().put("method",method).put("data",data);
            }
            byte[] payload = response.toString().getBytes(StandardCharsets.US_ASCII);
            OutputStream out=socket.getOutputStream();
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: "+payload.length+"\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(payload); out.flush();
        }
        public void close() throws Exception { server.close(); listener.join(TimeUnit.SECONDS.toMillis(5)); Arrays.fill(seed,(byte)0); }
    }
}
