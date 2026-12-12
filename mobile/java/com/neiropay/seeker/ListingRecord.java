package com.neiropay.seeker;

import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import static com.neiropay.seeker.Listing.*;

/** One signed record per wallet and installation. Verify the record before using it for any action. */
final class ListingRecord {
    static final String LEGACY_SEED = "neiro-kora-fees";
    final String node, payer, url, seed, deviceRecord, legacyRecord;
    private final byte[] authority;

    ListingRecord(String node, String payer, String url) throws Exception {
        this.node = node;
        this.payer = payer;
        this.url = url;
        authority = key(payer);
        require(!node.equals(payer), "Use a separate installation key.");
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        sha.update(bytes("npn-node-v7:"));
        byte[] digest = sha.digest(key(node));
        StringBuilder hex = new StringBuilder(32);
        for (int i = 0; i < 16; i++) hex.append(String.format(Locale.ROOT, "%02x", digest[i] & 255));
        seed = hex.toString();
        deviceRecord = derive(seed);
        legacyRecord = derive(LEGACY_SEED);
    }

    private String derive(String recordSeed) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        sha.update(authority);
        sha.update(bytes(recordSeed));
        return MainActivity.base58(sha.digest(key(PROGRAM)));
    }

    JSONArray addresses() {
        return new JSONArray().put(deviceRecord).put(legacyRecord);
    }

    static final class Verified {
        final JSONObject account, body;
        final String record, seed;
        Verified(JSONObject account, JSONObject body, String record, String seed) {
            this.account = account;
            this.body = body;
            this.record = record;
            this.seed = seed;
        }
    }

    Verified select(JSONArray accounts, int offset) throws Exception {
        require(accounts.length() == offset + 2, "Incomplete mainnet listing response.");
        if (!accounts.isNull(offset)) {
            JSONObject device = accounts.getJSONObject(offset);
            return new Verified(device, verify(device, false), deviceRecord, seed);
        }
        if (accounts.isNull(offset + 1)) return null;
        JSONObject legacy = accounts.getJSONObject(offset + 1);
        JSONObject body = verify(legacy, true);
        if (!url.equals(body.getString("url"))) return null;
        return new Verified(legacy, body, legacyRecord, LEGACY_SEED);
    }

    private JSONObject verify(JSONObject account, boolean legacy) throws Exception {
        require(PROGRAM.equals(account.getString("owner")) && !account.getBoolean("executable")
            && account.getLong("lamports") > 0, "Invalid listing account.");
        JSONArray data = account.getJSONArray("data");
        require("base64".equals(data.getString(1)), "Unexpected listing encoding.");
        byte[] raw = Base64.getDecoder().decode(data.getString(0));
        require(raw.length == 733 && raw[0] == 1 && Arrays.equals(authority, Arrays.copyOfRange(raw, 1, 33))
            && Arrays.equals(bytes("NEIRO069"), Arrays.copyOfRange(raw, 33, 41)), "Invalid listing authority or layout.");
        int n = (raw[41] & 255) | ((raw[42] & 255) << 8);
        require(n > 0 && 107 + n <= raw.length, "Invalid signed listing length.");
        for (int i = 107 + n; i < raw.length; i++) require(raw[i] == 0, "Unexpected listing padding.");
        byte[] spki = Arrays.copyOf(Base64.getDecoder().decode("MCowBQYDK2VwAyEA"), 44);
        System.arraycopy(authority, 0, spki, 12, 32);
        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(spki)));
        verifier.update(bytes("NEIRO069-MSG1\0"));
        verifier.update(key(legacy ? legacyRecord : deviceRecord));
        verifier.update(key(OperatorKey.MAINNET));
        verifier.update(raw, 43, n);
        require(verifier.verify(raw, 43 + n, 64), "Invalid listing signature.");
        JSONObject body = new JSONObject(new String(raw, 43, n, StandardCharsets.UTF_8));
        int version = body.getInt("v");
        require(payer.equals(body.getString("operator")) && payer.equals(body.getString("payment"))
            && OperatorKey.MAINNET.equals(body.getString("genesis")) && Chain.NEIRO.equals(body.getString("mint"))
            && body.has("oracle") && body.has("price"), "Listing wallet or network mismatch.");
        URI published = new URI(body.getString("url"));
        require("https".equals(published.getScheme()) && published.getHost() != null
            && published.getRawUserInfo() == null && published.getRawQuery() == null && published.getRawFragment() == null,
            "Invalid signed listing URL.");
        String path = published.getRawPath();
        if (legacy) {
            require((version == 6 && body.length() == 8) || (version == 5 && body.length() == 10
                && body.has("anchor_slot") && body.has("anchor_blockhash")), "Invalid legacy listing.");
            if (version == 5) {
                require(body.getLong("anchor_slot") >= 0, "Invalid listing slot.");
                key(body.getString("anchor_blockhash"));
                // Only normalize the verified terms used for policy comparison. The original account is relayed intact.
                body.remove("anchor_slot");
                body.remove("anchor_blockhash");
                body.put("v", 6);
            }
        } else {
            require(version == 7 && body.length() == 9 && node.equals(body.getString("node"))
                && ("/n/" + node).equals(path), "Listing belongs to a different device.");
        }
        return body;
    }
}
