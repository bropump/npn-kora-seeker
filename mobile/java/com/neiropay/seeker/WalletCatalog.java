package com.neiropay.seeker;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.*;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.*;

/** One atomic catalogue shared by the UI and the operator service process. */
final class WalletCatalog {
    private static final String ORIGINAL = "neiropay.payer.v1." + OperatorKey.MAINNET;
    private static final String WRAP = "npn.operator.wallet.wrap.v1";
    final Context app;
    private final AtomicFile catalog;
    private final WalletDeletionCheck deletionCheck;
    WalletCatalog(Context context) { this(context, WalletDeletionCheck::mainnet); }
    WalletCatalog(Context context, WalletDeletionCheck deletionCheck) {
        this.deletionCheck = deletionCheck;
        app = context.getApplicationContext();
        catalog = new AtomicFile(new File(app.getNoBackupFilesDir(), "wallets-v1.json"));
    }

    private interface Operation<T> { T run(JSONObject data) throws Exception; }
    private <T> T locked(Operation<T> operation) throws Exception {
        synchronized (WalletCatalog.class) {
            try (RandomAccessFile file = new RandomAccessFile(new File(app.getNoBackupFilesDir(), "wallet-catalog.lock"), "rw");
                 FileLock lock = file.getChannel().lock()) {
                JSONObject data;
                try { data = read(catalog); }
                catch (FileNotFoundException first) { data = migrate(); }
                finishKeyDeletion(data);
                return operation.run(data);
            }
        }
    }

    private static JSONObject read(AtomicFile file) throws Exception {
        return new JSONObject(new String(file.readFully(), StandardCharsets.UTF_8));
    }
    private static KeyStore store() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null); return store;
    }
    JSONObject lastOperator() throws Exception {
        try { return read(new AtomicFile(new File(app.getFilesDir(), "operator-info.json"))); }
        catch (FileNotFoundException absent) { return new JSONObject(); }
    }
    private JSONObject migrate() throws Exception {
        JSONObject data = new JSONObject().put("wallets", new JSONArray()).put("active", "");
        String previous = lastOperator().optString("payer");
        if (store().containsAlias(ORIGINAL)) {
            try {
                HardwareEd25519 old = new HardwareEd25519(ORIGINAL, false);
                JSONObject entry = hardwareEntry(old, ORIGINAL, "Original wallet");
                if (!previous.isEmpty() && !previous.equals(entry.getString("address")))
                    throw new GeneralSecurityException("Original operator address does not match the device key");
                append(data, entry);
            } catch (HardwareEd25519.UnsupportedHardware unsupported) {
                // Older versions could create a software alias, then refuse to use it.
                // A recorded payer always takes precedence over this fresh-install case.
                if (!previous.isEmpty()) throw unsupported;
            }
        } else if (!previous.isEmpty()) {
            throw new GeneralSecurityException("The original operator key is unavailable on this device");
        }
        write(data);
        return data;
    }
    private void write(JSONObject data) throws Exception {
        FileOutputStream out = catalog.startWrite();
        try { out.write(data.toString().getBytes(StandardCharsets.UTF_8)); catalog.finishWrite(out); }
        catch (Exception e) { catalog.failWrite(out); throw e; }
    }
    private static JSONObject hardwareEntry(HardwareEd25519 key, String alias, String label) throws Exception {
        return new JSONObject().put("address", WalletBackup.base58(key.address)).put("name", label)
            .put("alias", alias).put("storage", key.protection);
    }
    private static JSONObject find(JSONObject data, String address) throws Exception {
        JSONArray entries = data.getJSONArray("wallets");
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.getJSONObject(i);
            if (address.equals(entry.getString("address"))) return entry;
        }
        throw new GeneralSecurityException("Wallet unavailable");
    }
    private static void append(JSONObject data, JSONObject entry) throws Exception {
        String address = entry.getString("address");
        JSONArray list = data.getJSONArray("wallets");
        for (int i=0; i<list.length(); i++)
            if (address.equals(list.getJSONObject(i).getString("address"))) throw new IllegalStateException("Wallet already on this device");
        boolean first = true;
        for (int i = 0; i < list.length(); i++) if (!list.getJSONObject(i).optBoolean("removed")) first = false;
        list.put(entry);
        if (first) data.put("active", address);
    }
    interface SignOperation { byte[] sign() throws GeneralSecurityException; }
    byte[] signIfActive(String address, SignOperation operation) throws Exception {
        return locked(data -> {
            if (!address.equals(data.getString("active"))) throw new GeneralSecurityException("Active wallet changed");
            return operation.sign();
        });
    }
    JSONObject snapshot() throws Exception { return locked(data -> data); }

    static boolean mayHavePhrase(JSONObject entry) {
        if (entry.has("hasMnemonic")) return entry.optBoolean("hasMnemonic");
        // Pre-0.28 imported backups stored a payload after the seed. Examine it only on owner request.
        return !remote(entry) && entry.optString("sealed").length() > 64;
    }
    JSONObject activeOrCreate() throws Exception {
        return locked(data -> {
            if (data.getString("active").isEmpty() && data.optBoolean("manualSelection"))
                throw new IllegalStateException("Choose or create an active wallet in Wallet → Manage wallets.");
            if (data.getJSONArray("wallets").length() == 0) {
                append(data, newLocalEntry(data, "Operator wallet"));
                write(data);
            }
            return find(data, data.getString("active"));
        });
    }

    JSONObject info() throws Exception {
        JSONObject info = lastOperator();
        // Atomic replacement means the hot UI path never needs to open the Keystore.
        JSONObject data;
        try { data = read(catalog); } catch (FileNotFoundException first) { return info; }
        String active = data.getString("active");
        if (active.isEmpty()) return data.optBoolean("manualSelection")
            ? new JSONObject().put("genesis", OperatorKey.MAINNET).put("manualSelection", true) : new JSONObject();
        JSONObject entry = find(data, active);
        if (!active.equals(info.optString("payer"))) info = new JSONObject();
        return info.put("genesis", OperatorKey.MAINNET).put("payer", active).put("storage", entry.getString("storage"));
    }

    static RandomAccessFile serviceLock(Context app) throws IOException {
        return new RandomAccessFile(new File(app.getNoBackupFilesDir(), "wallet-session.lock"), "rw");
    }
    void select(String address) throws Exception {
        try (RandomAccessFile file = serviceLock(app); FileLock guard = file.getChannel().tryLock()) {
            if (guard == null || OperatorService.sessionFile(app).exists())
                throw new IllegalStateException("Stop the operator on the Node screen before switching wallets.");
            locked(data -> {
                JSONObject entry = find(data, address);
                if (entry.optBoolean("removed")) throw new IllegalStateException("Restore this wallet to the list first.");
                if (entry.has("alias")) {
                    HardwareEd25519 key = new HardwareEd25519(entry.getString("alias"), false);
                    if (!address.equals(WalletBackup.base58(key.address))) throw new GeneralSecurityException("Device key mismatch");
                } else if (remote(entry)) {
                    byte[] config = unlock(entry);
                    try {
                        if (!address.equals(verifyRemote(config))) throw new GeneralSecurityException("Remote wallet address changed");
                    } finally { Arrays.fill(config, (byte) 0); }
                } else {
                    byte[] material = unlock(entry);
                    try {
                        byte[] seed = Arrays.copyOf(material, 32);
                        try {
                            if (!address.equals(WalletBackup.base58(WalletBackup.publicKey(seed)))) throw new GeneralSecurityException("Wallet key mismatch");
                        } finally { Arrays.fill(seed, (byte) 0); }
                    } finally { Arrays.fill(material, (byte) 0); }
                }
                data.put("active", address); write(data); return null;
            });
        }
    }
    void remove(String address) throws Exception {
        locked(data -> {
            JSONObject entry = find(data,address);
            if (entry.optBoolean("removed")) return null;
            if (address.equals(data.getString("active"))) {
                try (RandomAccessFile file = serviceLock(app); FileLock guard = file.getChannel().tryLock()) {
                    if (guard == null || OperatorService.sessionFile(app).exists())
                        throw new IllegalStateException("Stop Kora on the Node screen before removing its active wallet.");
                    entry.put("removed",true).put("removalId",UUID.randomUUID().toString());
                    data.put("active","").put("manualSelection",true);
                    write(data);
                }
            } else {
                entry.put("removed",true).put("removalId",UUID.randomUUID().toString());
                write(data);
            }
            return null;
        });
    }

    void restoreToList(String address) throws Exception {
        locked(data -> {
            JSONObject entry = find(data,address);
            entry.remove("removed");
            entry.remove("removalId");
            write(data);
            return null;
        });
    }

    private static JSONObject removedWallet(JSONObject data, String address) throws Exception {
        JSONObject entry = find(data,address);
        if (!entry.optBoolean("removed") || address.equals(data.getString("active")))
            throw new IllegalStateException("Remove this wallet from the list before deleting its key.");
        return entry;
    }
    void deleteRemoved(String address) throws Exception {
        JSONObject reviewed = locked(data -> removedWallet(data,address));
        if (reviewed.has("alias")) deletionCheck.check(app,address);
        locked(data -> {
            JSONObject entry = removedWallet(data,address);
            if (!entry.getString("removalId").equals(reviewed.getString("removalId")))
                throw new IllegalStateException("Wallet changed. Review it again.");
            String suffix = original(entry) ? "" : "-" + address;
            String source = app.getSharedPreferences("settings",0).getString("pendingFundingSource" + suffix,"");
            for (String journal : new String[]{"listing-" + address, "swap-" + address,
                    "owner-history-" + OperatorKey.MAINNET + suffix, "fund-history-" + source + OperatorKey.MAINNET + suffix}) {
                if (app.getSharedPreferences(journal,0).contains("pending"))
                    throw new IllegalStateException("Restore this wallet and check its pending transaction before deleting it.");
            }
            // Commit intent before deleting a hardware alias. A process restart finishes either step.
            data.put("deleting",address);
            write(data);
            finishKeyDeletion(data);
            return null;
        });
    }

    private void finishKeyDeletion(JSONObject data) throws Exception {
        String address = data.optString("deleting");
        if (address.isEmpty()) return;
        JSONObject entry = removedWallet(data,address);
        if ("gcp".equals(entry.optString("provider"))) {
            byte[] config = unlock(entry);
            try { CloudKms.forget(config); }
            finally { Arrays.fill(config,(byte)0); }
        }
        if (entry.has("alias")) {
            KeyStore keys = store();
            String alias = entry.getString("alias");
            if (keys.containsAlias(alias)) keys.deleteEntry(alias);
        }
        JSONArray list = data.getJSONArray("wallets");
        for (int i = 0; i < list.length(); i++) {
            if (address.equals(list.getJSONObject(i).getString("address"))) { list.remove(i); break; }
        }
        data.remove("deleting");
        write(data);
    }
    static boolean original(JSONObject entry) { return ORIGINAL.equals(entry.optString("alias")); }
    boolean isOriginal(String payer) throws Exception { return locked(data -> original(find(data,payer))); }

    private static SecretKey wrappingKey(boolean create) throws Exception {
        SecretKey key = (SecretKey) store().getKey(WRAP, null);
        if (key != null) return key;
        if (!create) throw new GeneralSecurityException("Wallet encryption key unavailable");
        KeyGenerator gen = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(WRAP, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }
    static byte[] unlock(JSONObject entry) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey(false), new GCMParameterSpec(128,Base64.getDecoder().decode(entry.getString("iv"))));
        cipher.updateAAD(aad(entry));
        return cipher.doFinal(Base64.getDecoder().decode(entry.getString("sealed")));
    }
    static boolean remote(JSONObject entry) {
        String provider = entry.optString("provider");
        return "privy".equals(provider) || "gcp".equals(provider);
    }

    private static byte[] aad(JSONObject entry) throws JSONException {
        return ((remote(entry) ? entry.getString("provider") + ":" : "") + entry.getString("address")).getBytes(StandardCharsets.US_ASCII);
    }

    private static JSONObject sealedEntry(JSONObject data, String name, byte[] material, String address, String provider) throws Exception {
        boolean allowNewKey = true;
        JSONArray list = data.getJSONArray("wallets");
        for (int i = 0; i < list.length(); i++) if (list.getJSONObject(i).has("sealed")) allowNewKey = false;
        JSONObject entry = new JSONObject().put("name", name).put("address", address)
            .put("storage","Encrypted by Android Keystore");
        if (provider != null) {
            entry.put("provider", provider);
            entry.put("storage","gcp".equals(provider) ? "Google Cloud KMS" : "Privy remote signer");
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey(allowNewKey));
        cipher.updateAAD(aad(entry));
        Base64.Encoder b64 = Base64.getEncoder();
        return entry.put("iv", b64.encodeToString(cipher.getIV())).put("sealed", b64.encodeToString(cipher.doFinal(material)));
    }

    private String saveEntry(String name, byte[] material, String address, String provider, boolean words) throws Exception {
        return locked(data -> {
            // Re-verifying after certificate renewal must not add or switch wallets.
            if ("gcp".equals(provider)) {
                JSONArray wallets = data.getJSONArray("wallets");
                for (int i = 0; i < wallets.length(); i++) {
                    JSONObject saved = wallets.getJSONObject(i);
                    if (!address.equals(saved.getString("address")) || saved.optBoolean("removed")
                            || !provider.equals(saved.optString("provider"))) continue;
                    byte[] previous = unlock(saved);
                    try {
                        if (java.security.MessageDigest.isEqual(previous, material)) return address;
                    } finally { Arrays.fill(previous, (byte) 0); }
                }
            }
            JSONObject entry = sealedEntry(data, name, material, address, provider);
            if (provider == null) entry.put("hasMnemonic",words);
            boolean confirmFirstRemote = provider != null && data.getString("active").isEmpty();
            append(data, entry);
            if (confirmFirstRemote) data.put("active","").put("manualSelection",true);
            write(data); return address;
        });
    }

    private static String localAddress(byte[] material) throws Exception {
        byte[] seed = Arrays.copyOf(material, 32);
        try { return WalletBackup.base58(WalletBackup.publicKey(seed)); }
        finally { Arrays.fill(seed, (byte) 0); }
    }

    private static JSONObject newLocalEntry(JSONObject data, String title) throws Exception {
        byte[] entropy = new byte[16];
        WalletBackup.RANDOM.nextBytes(entropy);
        try {
            byte[] material = Engine.deriveWallet(entropy, false);
            try { return sealedEntry(data,title,material,localAddress(material),null).put("hasMnemonic",true); }
            finally { Arrays.fill(material,(byte) 0); }
        } finally { Arrays.fill(entropy,(byte) 0); }
    }

    String verifyRemote(byte[] config) throws Exception {
        byte[] nonce = new byte[32]; WalletBackup.RANDOM.nextBytes(nonce);
        byte[] proof = ("NPN Kora off-chain signer test\nNonce: " + WalletBackup.base58(nonce)).getBytes(StandardCharsets.UTF_8);
        return WalletBackup.base58(Engine.privySign(app,config,new byte[0],proof,false));
    }
    String connectCloud(String account, String version) throws Exception {
        // Surface enrollment errors here, before the native Google SDK redacts them.
        // This reuses the same in-memory token for Keychain's signature challenge.
        CloudKms.accessToken(CloudKms.identity(account,version));
        byte[] config = new JSONObject().put("service_account",account).put("key_version",version)
            .toString().getBytes(StandardCharsets.UTF_8);
        try {
            String address = verifyRemote(config);
            return saveEntry("Google Cloud KMS",config,address,"gcp",false);
        } finally { Arrays.fill(config, (byte)0); }
    }

    String connectPrivy(String name, byte[] config) throws Exception {
        String title = label(name);
        String address = verifyRemote(config);
        return saveEntry(title,config,address,"privy",false);
    }

    String restorePhrase(String name, byte[] words) throws Exception {
        String title = label(name);
        byte[] material = Engine.deriveWallet(words,true);
        try { return saveEntry(title,material,localAddress(material),null,true); }
        finally { Arrays.fill(material,(byte) 0); }
    }

    private static String checkedPhrase(byte[] material, String address) throws Exception {
        if (material.length <= 32) return "";
        String phrase = new JSONObject(new String(material,32,material.length - 32,StandardCharsets.UTF_8)).optString("mnemonic","");
        if (phrase.isEmpty() || phrase.equals("null")) return "";
        byte[] words = phrase.getBytes(StandardCharsets.UTF_8);
        try {
            byte[] check = Engine.deriveWallet(words,true);
            try {
                if (!address.equals(localAddress(check))) throw new GeneralSecurityException("Recovery phrase does not match the wallet");
            } finally { Arrays.fill(check,(byte) 0); }
        } finally { Arrays.fill(words,(byte) 0); }
        return phrase;
    }

    String recoveryPhrase(String address) throws Exception {
        JSONObject entry = locked(data -> find(data,address));
        if (remote(entry) || entry.has("alias")) throw new GeneralSecurityException("This wallet has no local recovery phrase");
        byte[] material = unlock(entry);
        try {
            String phrase = checkedPhrase(material,address);
            if (phrase.isEmpty()) throw new GeneralSecurityException("This wallet uses an encrypted backup file.");
            return phrase;
        } finally { Arrays.fill(material,(byte) 0); }
    }
    private static String label(String name) {
        name = name.trim();
        if (name.isEmpty() || name.length() > 48 || name.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Enter a wallet name of 1–48 characters");
        return name;
    }
    String create(String name) throws Exception {
        String title = label(name);
        return locked(data -> {
            JSONObject entry = newLocalEntry(data,title);
            append(data,entry); write(data); return entry.getString("address");
        });
    }
    byte[] backup(String address, char[] pass) throws Exception {
        JSONObject entry = locked(data -> find(data,address));
        if (remote(entry)) throw new GeneralSecurityException("Reconnect this wallet through its provider");
        if (entry.has("alias")) throw new GeneralSecurityException("This key is bound to this device");
        byte[] material = unlock(entry);
        try {
            // Imported backups may also contain a recovery phrase. Preserve it on re-export.
            byte[] payload = material.length == 32 ? WalletBackup.newPayload(material) : Arrays.copyOfRange(material,32,material.length);
            try { return WalletBackup.exportFile(address,payload,pass); }
            finally { Arrays.fill(payload,(byte) 0); }
        } finally { Arrays.fill(material,(byte) 0); }
    }
    String restore(String name, byte[] file, char[] pass) throws Exception {
        String title = label(name);
        if (file.length > WalletBackup.MAX_FILE) throw new IllegalArgumentException("Wallet backup too large");
        String address = new JSONObject(new String(file,StandardCharsets.UTF_8)).getString("pubkey");
        byte[] payload = WalletBackup.openFile(file,pass,address);
        try {
            byte[] seed = WalletBackup.seed(payload,address);
            try {
                byte[] material = Arrays.copyOf(seed,32 + payload.length);
                try { System.arraycopy(payload,0,material,32,payload.length); return saveEntry(title,material,address,null,!checkedPhrase(material,address).isEmpty()); }
                finally { Arrays.fill(material,(byte) 0); }
            } finally { Arrays.fill(seed,(byte) 0); }
        } finally { Arrays.fill(payload,(byte) 0); }
    }
}
