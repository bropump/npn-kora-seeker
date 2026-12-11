package com.neiropay.seeker;

import android.content.Context;
import android.content.ContextWrapper;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.bouncycastle.math.ec.rfc8032.Ed25519;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class WalletCatalogTest {
    private Context isolated() throws Exception {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue("Disposable test variant required", target.getPackageName().endsWith(".uicheck"));
        File dir = Files.createTempDirectory(target.getCacheDir().toPath(),"wallet-test-").toFile();
        return new ContextWrapper(target) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getFilesDir() { return dir; }
            @Override public File getNoBackupFilesDir() { return dir; }
        };
    }

    private void signs(Context app, String address) throws Exception {
        OperatorKey signer = new OperatorKey(app,OperatorKey.MAINNET);
        byte[] challenge = "NPN disposable wallet test".getBytes(StandardCharsets.UTF_8);
        assertEquals(address,WalletBackup.base58(signer.address));
        assertTrue(Ed25519.verify(signer.sign(challenge),0,signer.address,0,challenge,0,challenge.length));
    }

    @Test public void activeSelectionBackupRestoreAndServiceGuard() throws Exception {
        Context app = isolated();
        WalletCatalog store = new WalletCatalog(app);
        String first = store.create("First");
        store.select(first);
        String second = store.create("Second");
        assertEquals(first,store.info().getString("payer"));
        signs(app,first);
        byte[] backup = store.backup(first,"disposable wallet pass".toCharArray());
        assertFalse(new String(backup,StandardCharsets.UTF_8).contains("secret_key"));
        assertTrue(OperatorService.sessionFile(app).createNewFile());
        try { store.select(second); fail("A pending session must block a switch"); }
        catch (IllegalStateException expected) { assertTrue(expected.getMessage().contains("Stop")); }
        assertTrue(OperatorService.sessionFile(app).delete());
        OperatorKey oldSigner = new OperatorKey(app,OperatorKey.MAINNET);
        store.select(second); signs(app,second);
        assertThrows(java.security.GeneralSecurityException.class, () -> oldSigner.sign(new byte[]{1}));
        assertEquals(second,new WalletCatalog(app).snapshot().getString("active"));
        assertEquals(second,new WalletCatalog(app).info().getString("payer"));
        Context other = isolated();
        WalletCatalog restored = new WalletCatalog(other);
        assertEquals(first,restored.restore("Restored",backup,"disposable wallet pass".toCharArray()));
        restored.select(first); signs(other,first);
        try { restored.restore("Duplicate",backup,"disposable wallet pass".toCharArray()); fail(); }
        catch (IllegalStateException expected) { assertTrue(expected.getMessage().contains("already")); }
    }

    @Test public void newOperatorWalletRestoresFromWordsAndFromFile() throws Exception {
        Context app = isolated();
        // This fixture represents a fresh catalog even on a previously used instrumentation install.
        Files.write(new File(app.getNoBackupFilesDir(),"wallets-v1.json").toPath(),
            "{\"wallets\":[],\"active\":\"\"}".getBytes(StandardCharsets.UTF_8));
        WalletCatalog original = new WalletCatalog(app);
        JSONObject entry = original.activeOrCreate();
        assertFalse(entry.has("alias")); assertTrue(entry.getBoolean("hasMnemonic"));
        String address = entry.getString("address"), phrase = original.recoveryPhrase(address);
        assertEquals(12,phrase.split(" ").length);
        String disk = new String(Files.readAllBytes(new File(app.getNoBackupFilesDir(),"wallets-v1.json").toPath()),StandardCharsets.UTF_8);
        assertFalse(disk.contains(phrase));
        WalletCatalog fromWords = new WalletCatalog(isolated());
        assertEquals(address,fromWords.restorePhrase("Words",phrase.getBytes(StandardCharsets.UTF_8)));
        byte[] file = original.backup(address,"disposable wallet pass".toCharArray());
        WalletCatalog fromFile = new WalletCatalog(isolated());
        assertEquals(address,fromFile.restore("File",file,"disposable wallet pass".toCharArray()));
        assertEquals(phrase,fromFile.recoveryPhrase(address));
        String known = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about";
        assertEquals("HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk",
            fromWords.restorePhrase("Public test vector",known.getBytes(StandardCharsets.UTF_8)));
        assertEquals(address,original.activeOrCreate().getString("address"));
    }

    @Test public void removedWalletCanBeRestoredOrItsLocalKeyDeleted() throws Exception {
        Context app = isolated();
        WalletCatalog store = new WalletCatalog(app);
        String address = store.create("Disposable");
        store.select(address);
        OperatorKey signer = new OperatorKey(app,OperatorKey.MAINNET);
        assertThrows(IllegalStateException.class, () -> store.deleteRemoved(address));
        assertTrue(OperatorService.sessionFile(app).createNewFile());
        try { assertThrows(IllegalStateException.class, () -> store.remove(address)); }
        finally { assertTrue(OperatorService.sessionFile(app).delete()); }
        store.remove(address);
        assertEquals("",store.snapshot().getString("active"));
        assertFalse(store.info().has("payer"));
        assertThrows(IllegalStateException.class, () -> store.activeOrCreate());
        assertThrows(IllegalStateException.class, () -> store.select(address));
        assertThrows(java.security.GeneralSecurityException.class, () -> signer.sign(new byte[]{1}));
        store.restoreToList(address); store.select(address); signs(app,address);
        byte[] file = store.backup(address,"temporary test passphrase".toCharArray());
        store.remove(address);
        var journal = app.getSharedPreferences("swap-" + address, 0);
        journal.edit().putString("pending","test").commit();
        try { assertThrows(IllegalStateException.class, () -> store.deleteRemoved(address)); }
        finally { journal.edit().remove("pending").commit(); }
        store.deleteRemoved(address);
        assertThrows(java.security.GeneralSecurityException.class, () -> store.restoreToList(address));
        assertThrows(IllegalStateException.class, () -> store.activeOrCreate());
        assertEquals(address,store.restore("Recovered",file,"temporary test passphrase".toCharArray()));
        store.select(address); signs(app,address);
    }

    @Test public void hardwareDeletionRemovesOnlyTheReviewedAliasAfterChecksPass() throws Exception {
        Context app = isolated();
        java.util.concurrent.atomic.AtomicBoolean clear = new java.util.concurrent.atomic.AtomicBoolean(false);
        WalletCatalog store = new WalletCatalog(app, (context, address) -> {
            if (!clear.get()) throw new IllegalStateException("Wallet has a balance");
        });
        String address;
        try {
            String alias = "unit-wallet-" + java.util.UUID.randomUUID();
            HardwareEd25519 device = new HardwareEd25519(alias);
            address = WalletBackup.base58(device.address);
            JSONObject entry = new JSONObject().put("name","Historical wallet").put("address",address)
                .put("storage",device.protection).put("alias",alias);
            JSONObject previous = new JSONObject().put("wallets",new org.json.JSONArray().put(entry)).put("active",address);
            Files.write(new File(app.getNoBackupFilesDir(),"wallets-v1.json").toPath(),previous.toString().getBytes(StandardCharsets.UTF_8));
        }
        catch (HardwareEd25519.UnsupportedHardware unavailable) {
            org.junit.Assume.assumeNoException(unavailable); return;
        }
        String other = store.create("Keep"); store.select(other);
        var wallets = store.snapshot().getJSONArray("wallets");
        String alias = "";
        for (int i=0; i<wallets.length(); i++) {
            var w = wallets.getJSONObject(i);
            if (address.equals(w.getString("address"))) alias = w.getString("alias");
        }
        java.security.KeyStore keys = java.security.KeyStore.getInstance("AndroidKeyStore"); keys.load(null);
        assertTrue(keys.containsAlias(alias));
        store.remove(address);
        assertThrows(IllegalStateException.class, () -> store.deleteRemoved(address));
        assertTrue(keys.containsAlias(alias));
        clear.set(true);
        store.deleteRemoved(address);
        assertFalse(keys.containsAlias(alias));
        signs(app,other);
    }

    @Test public void preservesLegacyKeyAndOldServiceMetadataOnUpgrade() throws Exception {
        Context app = isolated();
        HardwareEd25519 old;
        try { old = new HardwareEd25519("neiropay.payer.v1."+OperatorKey.MAINNET); }
        catch (HardwareEd25519.UnsupportedHardware unavailable) {
            org.junit.Assume.assumeNoException("Secure Ed25519 hardware is needed for the original wallet migration",unavailable);
            return;
        }
        String payer = WalletBackup.base58(old.address);
        JSONObject meta = new JSONObject().put("genesis",OperatorKey.MAINNET).put("payer",payer).put("url","https://example.test/old");
        Files.write(new File(app.getFilesDir(),"operator-info.json").toPath(),meta.toString().getBytes(StandardCharsets.UTF_8));
        WalletCatalog store = new WalletCatalog(app);
        assertEquals(payer,store.snapshot().getString("active"));
        String second = store.create("Second");
        assertEquals("https://example.test/old",store.info().getString("url"));
        signs(app,payer);
        assertThrows(java.security.GeneralSecurityException.class, () -> store.backup(payer,"disposable passphrase".toCharArray()));
        store.select(second); assertFalse(store.info().has("url")); signs(app,second);
        store.select(payer); signs(app,payer);
    }
}
