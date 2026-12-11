package com.neiropay.seeker;

import android.content.SharedPreferences;
import android.util.Base64;
import org.json.*;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.Future;

/** Simulate the same pool and amount before building the owner's minimum-output transaction. */
final class Swap {
    final String rpc, payer, block;
    final long amount, expected, minimum, fee, expiry, rent;
    final byte[] wire;
    private static JSONObject config() throws Exception { return new JSONObject().put("commitment", "confirmed"); }
    private static JSONObject simulate(String rpc, String encoded, String account) throws Exception {
        JSONObject options = config().put("encoding", "base64").put("sigVerify", false);
        if (account != null) options.put("accounts", new JSONObject().put("encoding", "base64").put("addresses", new JSONArray().put(account)));
        JSONObject value = ((JSONObject) Chain.call(rpc, "simulateTransaction", new JSONArray().put(encoded).put(options))).getJSONObject("value");
        if (!value.isNull("err")) throw new IllegalStateException("Swap simulation failed. Check your NEIRO and SOL balances, then refresh the quote.");
        return value;
    }
    Swap(String rpc, String payer, long amount) throws Exception {
        this.rpc = rpc; this.payer = payer; this.amount = amount; Chain.checkMainnet(rpc);
        Future<Long> rentFuture = Chain.IO.submit(() -> Chain.rentExemption(rpc, 165));
        JSONObject latest;
        try {
            latest = ((JSONObject) Chain.call(rpc, "getLatestBlockhash", new JSONArray().put(config()))).getJSONObject("value");
            rent = Chain.await(rentFuture);
        } finally {
            rentFuture.cancel(false);
        }
        block = latest.getString("blockhash"); expiry = latest.getLong("lastValidBlockHeight");
        String seed = UUID.randomUUID().toString().replace("-", "");
        String[] preview = Engine.swapDraft(payer, block, seed, amount, 1, rent, false).split(" ");
        JSONObject dest = simulate(rpc, preview[0], preview[1]).getJSONArray("accounts").getJSONObject(0);
        Listing.require(Chain.TOKEN_PROGRAM.equals(dest.getString("owner")), "Unexpected swap account");
        expected = Math.subtractExact(dest.getLong("lamports"), rent);
        Listing.require(expected > 0, "Amount is too small to swap.");
        minimum = expected - expected / 200;
        String draft = Engine.swapDraft(payer, block, seed, amount, minimum, rent, true).split(" ")[0];
        wire = Base64.decode(draft, Base64.DEFAULT);
        Listing.require(wire.length > 65 && wire.length <= 1232 && wire[0] == 1, "Invalid swap draft");
        Future<JSONObject> simFuture = Chain.IO.submit(() -> simulate(rpc, draft, null));
        try {
            fee = ((JSONObject) Chain.call(rpc, "getFeeForMessage", new JSONArray().put(Listing.b64(Arrays.copyOfRange(wire, 65, wire.length))).put(config()))).getLong("value");
            Listing.require(fee > 0 && fee <= 10000, "Unexpected swap network fee");
            Chain.await(simFuture);
        } finally {
            simFuture.cancel(false);
        }
    }
    static synchronized void submit(android.content.Context context, Swap q, SharedPreferences ledger) throws Exception {
        Listing.require(!ledger.contains("pending"), "Check your previous swap first.");
        Listing.require(((Number) Chain.call(q.rpc, "getBlockHeight", new JSONArray().put(config()))).longValue() < q.expiry - 5, "Quote expired. Review a new quote.");
        OperatorKey key = new OperatorKey(context, OperatorKey.MAINNET);
        Listing.require(MainActivity.base58(key.address).equals(q.payer), "Operator wallet changed");
        byte[] raw = q.wire.clone(), sig = key.signTransaction(raw); System.arraycopy(sig, 0, raw, 1, 64);
        JSONObject entry = new JSONObject().put("sig", MainActivity.base58(sig)).put("expiry", q.expiry).put("wire", Listing.b64(raw));
        Listing.require(ledger.edit().putString("pending", entry.toString()).commit(), "Could not save your swap receipt.");
        broadcast(q.rpc, entry);
    }
    private static void broadcast(String rpc, JSONObject entry) throws Exception {
        Object sig = Chain.call(rpc, "sendTransaction", new JSONArray().put(entry.getString("wire")).put(config().put("encoding", "base64").put("preflightCommitment", "confirmed")));
        Listing.require(entry.getString("sig").equals(sig), "Check the saved swap receipt.");
    }
    static synchronized String check(String rpc, SharedPreferences ledger, boolean retry) throws Exception {
        String raw = ledger.getString("pending", ""); if (raw.isEmpty()) return ledger.getString("last", "");
        JSONObject e = new JSONObject(raw); String sig = e.getString("sig");
        Object item = ((JSONObject) Chain.call(rpc, "getSignatureStatuses", new JSONArray().put(new JSONArray().put(sig)).put(new JSONObject().put("searchTransactionHistory", true)))).getJSONArray("value").get(0);
        String label;
        if (item instanceof JSONObject) {
            JSONObject st = (JSONObject) item;
            if (!"finalized".equals(st.optString("confirmationStatus"))) return "Waiting for finality";
            label = st.isNull("err") ? "Swap finalized" : "Swap failed on mainnet";
        } else if (((Number) Chain.call(rpc, "getBlockHeight", new JSONArray().put(new JSONObject().put("commitment", "finalized")))).longValue() > e.getLong("expiry")) {
            Object second = ((JSONObject) Chain.call(rpc, "getSignatureStatuses", new JSONArray().put(new JSONArray().put(sig)).put(new JSONObject().put("searchTransactionHistory", true)))).getJSONArray("value").get(0);
            if (second != JSONObject.NULL) return "Checking finality";
            label = "Swap expired";
        } else { if (retry) broadcast(rpc, e); return "Waiting for confirmation"; }
        Listing.require(ledger.edit().remove("pending").putString("last", label).putString("lastSig", sig).commit(), "Could not save receipt");
        return label;
    }
}
