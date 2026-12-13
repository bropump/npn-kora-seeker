package com.neiropay.seeker;

import android.content.*;
import android.util.Base64;
import org.json.*;
import java.util.*;
import java.util.concurrent.Future;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.io.ByteArrayOutputStream;

final class Listing {
    static final String PROGRAM = "recr1L3PCGKLbckBqMNcJhuuyU1zgo8nBhfLVsJNwr5";
    static final String B58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
    static final Object LOCK = new Object();
    final String rpc, url, probeUrl, token, payer;
    final ListingRecord records;
    private String record, seed;
    private final Context app;
    final byte[] address;
    final SharedPreferences journal;
    String terms, hash;
    long rent, fee, expiry;
    boolean unchanged, recordMatches;
    FeeAccount feeAccount;
    long ataRent() { return feeAccount.exists ? 0 : feeAccount.rent; }
    long setupCost() { return Math.addExact(Math.addExact(rent, fee), ataRent()); }
    String reviewId() { return record + "|" + terms + "|" + recordMatches + "|" + (rent > 0) + "|" + feeAccount.exists; }
    Listing(Context ctx, String rpc, String url, String probeUrl, String token, String payer) throws Exception {
        app = ctx.getApplicationContext();
        this.rpc = rpc; this.url = url; this.probeUrl = probeUrl; this.token = token; this.payer = payer;
        address = key(payer);
        records = new ListingRecord(RelayIdentity.get(app).id, payer, url);
        journal = ctx.getSharedPreferences("listing-" + payer, 0);
    }
    static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    static byte[] key(String s) {
        require(s.matches("[1-9A-HJ-NP-Za-km-z]{32,44}"), "Invalid Solana address");
        BigInteger n = BigInteger.ZERO; for (char c : s.toCharArray()) n = n.multiply(BigInteger.valueOf(58)).add(BigInteger.valueOf(B58.indexOf(c)));
        byte[] raw = n.toByteArray(); int off = raw[0] == 0 ? 1 : 0; require(raw.length - off <= 32, "Invalid address length");
        byte[] result = new byte[32]; System.arraycopy(raw, off, result, 32 - raw.length + off, raw.length - off);
        require(MainActivity.base58(result).equals(s), "Invalid address encoding"); return result;
    }
    static void require(boolean valid, String message) { if (!valid) throw new IllegalStateException(message); }
    static String canonical(Object v) throws Exception {
        if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v; List<String> keys = new ArrayList<>(); o.keys().forEachRemaining(keys::add); Collections.sort(keys);
            List<String> pairs = new ArrayList<>(); for (String k : keys) pairs.add(canonical(k) + ":" + canonical(o.get(k))); return "{" + String.join(",", pairs) + "}";
        }
        if (v instanceof String) return JSONObject.quote((String) v).replace("\\/", "/");
        if (v instanceof Number) return JSONObject.numberToString((Number) v);
        if (v instanceof Boolean) return v.toString();
        throw new IllegalArgumentException("Invalid price or listing value");
    }
    static boolean has(Object a, String s) { if (a instanceof JSONArray) { JSONArray items = (JSONArray) a; for (int i = 0; i < items.length(); i++) if (s.equals(items.optString(i))) return true; } return false; }
    static String b64(byte[] b) { return Base64.encodeToString(b, Base64.NO_WRAP); }
    Object rpc(String method, JSONArray args) throws Exception { return Chain.call(rpc, method, args); }
    static JSONObject finalized() throws Exception { return new JSONObject().put("commitment", "finalized"); }
    byte[] proof() throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream(); b.write(bytes("NEIRO069-MSG1\0")); b.write(key(record)); b.write(key(OperatorKey.MAINNET)); b.write(bytes(terms)); return b.toByteArray();
    }
    long sponsoredLimit;
    JSONObject livePolicy;
    void prepare() throws Exception { prepare(null); }

    JSONObject localConfig;
    void prepare(JSONObject runningConfig) throws Exception {
        Chain.checkMainnet(rpc);
        Future<JSONObject> cfgFuture = runningConfig == null ? Chain.IO.submit(() -> Rpc.call("getConfig", token, 6000)) : null;
        JSONObject id, cfg;
        try {
            id = Rpc.call("getPayerSigner", token, 6000);
            cfg = cfgFuture == null ? runningConfig : Chain.await(cfgFuture);
        } finally {
            if (cfgFuture != null) cfgFuture.cancel(false);
        }
        require(payer.equals(id.optString("signer_address")), "Active operator changed");
        localConfig = cfg;
        JSONObject v = cfg.getJSONObject("validation_config");
        sponsoredLimit = v.getLong("max_allowed_lamports"); livePolicy = v;
        String shared = Relay.publicUrl(Relay.DEFAULT_ORIGIN, address, true);
        if (!url.equals(shared)) {
            java.net.URI publicUri = new java.net.URI(url);
            if (publicUri.getRawPath().startsWith("/n/")) {
                String path = "/n/" + RelayIdentity.get(app).id;
                require(path.equals(publicUri.getRawPath()) && path.equals(new java.net.URI(probeUrl).getRawPath()),
                        "Operator URL does not match this installation");
            } else {
                require(!"relay.neiropay.com".equalsIgnoreCase(publicUri.getHost()), "Operator URL does not match your wallet");
            }
            Future<JSONObject> pubFuture = Chain.IO.submit(() -> (JSONObject) Chain.call(probeUrl, "getConfig", new JSONObject()));
            JSONObject remote, pub;
            try {
                remote = (JSONObject) Chain.call(probeUrl, "getPayerSigner", new JSONObject());
                pub = Chain.await(pubFuture);
            } finally {
                pubFuture.cancel(false);
            }
            require(canonical(id).equals(canonical(remote)), "Public URL serves a different operator");
            require(canonical(v.getJSONObject("price")).equals(canonical(pub.getJSONObject("validation_config").getJSONObject("price"))), "Public price mismatch");
        }
        require(has(cfg.get("fee_payers"), payer) && has(v.get("disallowed_accounts"), records.deviceRecord)
            && has(v.get("disallowed_accounts"), records.legacyRecord), "Active Kora must protect its own listing");
        Object paid = v.get("allowed_spl_paid_tokens");
        require(has(v.get("allowed_tokens"), Chain.NEIRO) && ("All".equals(paid) || has(paid, Chain.NEIRO)), "Policy must accept NEIRO");
        require("Jupiter".equals(v.getString("price_source")), "Jupiter pricing is required");
        String payment = id.getString("payment_address"); require(payer.equals(payment), "Fees must go to your operator wallet.");
        JSONObject price = v.getJSONObject("price");
        require(!"fixed".equals(price.getString("type")) || Chain.NEIRO.equals(price.optString("token")), "Fixed price must use NEIRO");
        Future<ListingRecord.Verified> recordFuture = Chain.IO.submit(this::readRecord);
        ListingRecord.Verified current;
        try {
            feeAccount = FeeAccount.read(this);
            current = Chain.await(recordFuture);
        } finally {
            recordFuture.cancel(false);
        }
        boolean legacy = current != null && ListingRecord.LEGACY_SEED.equals(current.seed);
        if (!legacy) require(("/n/" + records.node).equals(new java.net.URI(url).getRawPath()),
                "Verify your relay in Settings to use this device’s listing.");
        seed = legacy ? ListingRecord.LEGACY_SEED : records.seed;
        record = legacy ? records.legacyRecord : records.deviceRecord;
        JSONObject desired = new JSONObject().put("v", legacy ? 6 : 7).put("operator", payer).put("payment", payment)
            .put("url", url).put("mint", Chain.NEIRO).put("genesis", OperatorKey.MAINNET).put("oracle", "Jupiter").put("price", price);
        if (!legacy) desired.put("node", records.node);
        terms = canonical(desired);
        require(bytes(terms).length <= 626, "Listing is too long. Use a shorter public URL.");
        rent = 0; fee = 0;
        recordMatches = current != null && canonical(current.body).equals(terms);
        unchanged = recordMatches && feeAccount.exists;
        if (unchanged) return;
        if (!legacy) RelayVerifier.requireDeviceListings(probeUrl, records.node, payer);
        if (current == null) {
            rent = Chain.rentExemption(rpc, 733);
            require(rent > 0 && rent <= 7000000, "Unexpected listing rent");
        }
        JSONObject latest = ((JSONObject) rpc("getLatestBlockhash", new JSONArray().put(finalized()))).getJSONObject("value");
        hash = latest.getString("blockhash"); expiry = latest.getLong("lastValidBlockHeight");
        byte[] draft = wire(new byte[64]); String msg = b64(Arrays.copyOfRange(draft, 65, draft.length));
        fee = ((JSONObject) rpc("getFeeForMessage", new JSONArray().put(msg).put(finalized()))).getLong("value");
        require(fee > 0 && fee <= 10000, "Unexpected listing transaction fee");
    }
    static long shortfall(long balance, long cost, long reserve) {
        if (balance < 0 || cost < 0 || reserve < 0) throw new IllegalArgumentException("Invalid SOL amount");
        return Math.max(0, Math.addExact(cost, reserve) - balance);
    }
    String fundingTerms(long needed, long reserve) {
        return "Add " + TransferQuote.units(needed, 9) + " SOL to cover setup.\n"
            + "Setup costs " + TransferQuote.units(setupCost(), 9) + " SOL including fees. "
            + TransferQuote.units(reserve, 9) + " SOL stays in your wallet."
            + (rent == 0 ? "" : "\nYou get " + TransferQuote.units(rent, 9) + " SOL in listing rent back when you leave.");
    }
    boolean hasSetupFunds() throws Exception {
        long balance = ((JSONObject) rpc("getBalance", new JSONArray().put(payer).put(finalized()))).getLong("value");
        long reserve = Chain.rentExemption(rpc, 0);
        return shortfall(balance, setupCost(), reserve) == 0;
    }
    void requireFunds() throws Exception {
        require(hasSetupFunds(), "Fund SOL for setup and your operating balance first.");
    }
    byte[] wire(byte[] attestation) throws Exception {
        byte[] wire = Base64.decode(Engine.setupWire(address, hash, bytes(terms), attestation, rent, !recordMatches, !feeAccount.exists, seed), Base64.DEFAULT);
        require(wire.length > 65 && wire.length <= 1232 && wire[0] == 1, "Unexpected listing transaction"); return wire;
    }
    ListingRecord.Verified readRecord() throws Exception {
        JSONObject result = (JSONObject) rpc("getMultipleAccounts", new JSONArray()
            .put(records.addresses()).put(finalized().put("encoding", "base64")));
        return records.select(result.getJSONArray("value"), 0);
    }
    boolean hasPublishedUrl;
    long closePreview() throws Exception {
        Chain.checkMainnet(rpc);
        ListingRecord.Verified current = readRecord();
        hasPublishedUrl = current != null && url.equals(current.body.getString("url"));
        if (current == null) return 0;
        record = current.record;
        seed = current.seed;
        return current.account.getLong("lamports");
    }
    String closeRecord(long approvedRent) throws Exception {
        synchronized (LOCK) {
            if (journal.contains("pending")) return recover(false);
            String reviewedRecord = record;
            long refund = closePreview();
            if (refund == 0) return "No on-chain listing remains.";
            require(record.equals(reviewedRecord) && refund == approvedRent, "Listing changed. Review the refund again.");
            JSONObject latest = ((JSONObject) rpc("getLatestBlockhash", new JSONArray().put(finalized()))).getJSONObject("value");
            byte[] raw = Base64.decode(Engine.setupWire(address, latest.getString("blockhash"), new byte[0], new byte[0], -1, true, false, seed), Base64.DEFAULT);
            require(raw[0] == 1 && raw.length <= 1232, "Invalid close transaction");
            byte[] message = Arrays.copyOfRange(raw, 65, raw.length);
            long price = ((JSONObject) rpc("getFeeForMessage", new JSONArray().put(b64(message)).put(finalized()))).getLong("value");
            require(price > 0 && price <= 10000, "Close fee exceeds the approved cap");
            OperatorKey k = new OperatorKey(app, OperatorKey.MAINNET); require(Arrays.equals(k.address, address), "Operator changed");
            byte[] sig = k.signTransaction(raw); System.arraycopy(sig, 0, raw, 1, 64);
            JSONObject pending = new JSONObject().put("wire", b64(raw)).put("signature", MainActivity.base58(sig)).put("expiry", latest.getLong("lastValidBlockHeight")).put("action", "close");
            require(journal.edit().putString("pending", pending.toString()).commit(), "Cannot save close receipt"); return broadcast(pending);
        }
    }
    String publish(String reviewed, long maxDebit) throws Exception {
        synchronized (LOCK) {
            String host = new java.net.URI(url).getHost();
            require(host != null && host.contains(".") && !host.matches("[0-9.]+") && !host.contains(":") && !host.endsWith(".local"), "Use a public DNS name for the on-chain listing.");
            for (java.net.InetAddress ip : java.net.InetAddress.getAllByName(host)) require(!(ip.isLoopbackAddress() || ip.isSiteLocalAddress() || ip.isLinkLocalAddress() || ip.isAnyLocalAddress()), "Public hostname points to a private address.");
            if (journal.contains("pending")) return recover(false);
            prepare();
            if (unchanged) return "Verified on mainnet. The current listing already matches.";
            require(reviewId().equals(reviewed), "Setup changed. Review the current amounts again.");
            requireFunds(); require(setupCost() <= maxDebit, "Listing cost changed; review again.");
            OperatorKey signer = new OperatorKey(app, OperatorKey.MAINNET); require(Arrays.equals(signer.address, address), "Operator key changed");
            byte[] wire = wire(recordMatches ? new byte[64] : signer.sign(proof())); byte[] sig = signer.signTransaction(wire); System.arraycopy(sig, 0, wire, 1, 64);
            String signature = MainActivity.base58(sig);
            JSONObject pending = new JSONObject().put("wire", b64(wire)).put("signature", signature).put("expiry", expiry).put("action", recordMatches ? "fee-account" : "listing");
            require(journal.edit().putString("pending", pending.toString()).commit(), "Cannot save submission receipt");
            return broadcast(pending);
        }
    }
    String broadcast(JSONObject p) throws Exception {
        Object result = rpc("sendTransaction", new JSONArray().put(p.getString("wire")).put(new JSONObject().put("encoding", "base64").put("skipPreflight", false).put("preflightCommitment", "finalized")));
        require(p.getString("signature").equals(result), "Check saved signature before retrying");
        return "Submitted " + result + ". Tap Check listing submission to verify finality.";
    }
    // Never hold the journal lock while a WebSocket waits for a slot.
    String awaitReceipt() throws Exception {
        String value = journal.getString("pending", null);
        if (value == null) return recover(false);
        String signature = new JSONObject(value).getString("signature");
        Engine.waitSignature(rpc, signature, "finalized", 25_000);
        return recover(false);
    }
    String recover(boolean retry) throws Exception {
        synchronized (LOCK) {
            String value = journal.getString("pending", null); if (value == null) return journal.getString("last", "No pending listing submission.");
            Chain.checkMainnet(rpc);
            JSONObject p = new JSONObject(value); String sig = p.getString("signature");
            JSONArray args = new JSONArray().put(new JSONArray().put(sig)).put(new JSONObject().put("searchTransactionHistory", true));
            JSONObject status = ((JSONObject) rpc("getSignatureStatuses", args)).getJSONArray("value").optJSONObject(0);
            String outcome;
            if (status != null) {
                if (!"finalized".equals(status.optString("confirmationStatus"))) return ("confirmed".equals(status.optString("confirmationStatus")) && status.isNull("err") ? "Confirmed" : "Awaiting finality") + " · " + sig;
                outcome = status.isNull("err") ? "Listing transaction finalized" : "Listing transaction failed";
                if (status.isNull("err") && "fee-account".equals(p.optString("action"))) outcome = "NEIRO fee account created";
                if (status.isNull("err") && "close".equals(p.optString("action")) && closePreview() == 0) outcome = "Removed from the mainnet registry";
            } else {
                long height = ((Number) rpc("getBlockHeight", new JSONArray().put(finalized()))).longValue();
                if (height <= p.getLong("expiry")) return retry ? broadcast(p) : "Awaiting submission or confirmation · " + sig;
                if (((JSONObject) rpc("getSignatureStatuses", args)).getJSONArray("value").optJSONObject(0) != null) return "Check confirmation again · " + sig;
                outcome = "Expired with no transaction found by the RPC";
            }
            String text = outcome + " · " + sig;
            require(journal.edit().remove("pending").putString("last", text).putLong("finalizedAt", System.currentTimeMillis()).commit(), "Unable to save final receipt"); return text;
        }
    }
}
