package com.neiropay.seeker;

import org.json.*;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.concurrent.Future;

/** The exact draft, network cost and source balances displayed in the wallet sheet. */
final class TransferQuote {
    final byte[] wire;
    final long slot, expiry, fee, rent, sol, neiro, minimum;
    final boolean token, emptyDestination;
    private TransferQuote(byte[] wire, long slot, long expiry, long fee, long rent, long sol, long neiro, long minimum, boolean token, boolean emptyDestination) {
        this.slot = slot; this.wire = wire; this.expiry = expiry; this.fee = fee; this.rent = rent; this.sol = sol; this.neiro = neiro;
        this.minimum = minimum; this.token = token; this.emptyDestination = emptyDestination;
    }
    static String units(long raw, int decimals) { return BigDecimal.valueOf(raw, decimals).stripTrailingZeros().toPlainString(); }
    static long operatorNeiro(String rpc, String payer) throws Exception {
        String ata = Engine.feeAddress(Listing.key(payer));
        JSONObject options = new JSONObject().put("encoding", "jsonParsed").put("commitment", "confirmed");
        JSONObject response = (JSONObject) Chain.call(rpc, "getAccountInfo", new JSONArray().put(ata).put(options));
        if (response.get("value") == JSONObject.NULL) return 0;
        JSONObject account = response.getJSONObject("value");
        JSONObject info = account.getJSONObject("data").getJSONObject("parsed").getJSONObject("info");
        JSONObject amount = info.getJSONObject("tokenAmount");
        Listing.require(Chain.TOKEN_PROGRAM.equals(account.getString("owner")) && Chain.NEIRO.equals(info.getString("mint"))
            && payer.equals(info.getString("owner")) && "initialized".equals(info.getString("state")) && amount.getInt("decimals") == 6, "NEIRO account unavailable.");
        return new BigDecimal(amount.getString("amount")).longValueExact();
    }
    long maximum() { return sol < Math.addExact(fee, rent) ? 0 : token ? neiro : sol - fee; }
    String problem(android.content.Context context, long amount) {
        if (sol < Math.addExact(fee, rent)) return rent > 0 ? context.getString(R.string.ui_more_sol_fee_rent) : context.getString(R.string.ui_sender_needs_sol);
        if (token && neiro == 0) return context.getString(R.string.ui_sender_no_neiro);
        if (amount <= 0) return context.getString(R.string.ui_enter_amount);
        if (amount > maximum()) return context.getString(token ? R.string.ui_amount_exceeds_your_available_neiro : R.string.ui_exceeds_sol);
        long left = sol - fee - rent - (token ? 0 : amount);
        if (left > 0 && left < minimum) return context.getString(R.string.ui_minimum_sol_withdraw, units(minimum, 9));
        if (!token && emptyDestination && amount < minimum) return context.getString(R.string.ui_minimum_sol_receive, units(minimum, 9));
        return "";
    }
    static TransferQuote load(String rpc, String source, String dest, long raw, boolean token) throws Exception {
        JSONObject confirmed = new JSONObject().put("commitment", "confirmed");
        Chain.checkMainnet(rpc);
        JSONObject block = (JSONObject) Chain.call(rpc, "getLatestBlockhash", new JSONArray().put(confirmed));
        JSONObject latest = block.getJSONObject("value");
        String[] parts = Engine.transferDraft(source, dest, latest.getString("blockhash"), raw, token).split(" ");
        byte[] wire = android.util.Base64.decode(parts[0], android.util.Base64.DEFAULT);
        if (wire.length <= 65 || wire.length > 1232 || wire[0] != 1) throw new IllegalStateException("Invalid transfer");
        JSONArray keys = new JSONArray().put(source).put(dest);
        if (token) keys.put(parts[1]).put(parts[2]);
        Future<JSONArray> accountsFuture = Chain.IO.submit(() ->
            ((JSONObject) Chain.call(rpc, "getMultipleAccounts", new JSONArray().put(keys).put(new JSONObject().put("encoding", "jsonParsed").put("commitment", "confirmed")))).getJSONArray("value"));
        long fee;
        JSONArray accounts;
        try {
            fee = ((JSONObject) Chain.call(rpc, "getFeeForMessage", new JSONArray().put(Listing.b64(Arrays.copyOfRange(wire, 65, wire.length))).put(confirmed))).getLong("value");
            if (fee <= 0 || fee > 10000) throw new IllegalStateException("Unexpected network fee");
            accounts = Chain.await(accountsFuture);
        } finally {
            accountsFuture.cancel(false);
        }
        if (accounts.length() != keys.length()) throw new IllegalStateException("Incomplete balance response");
        long sol = accounts.isNull(0) ? 0 : accounts.getJSONObject(0).getLong("lamports"), neiro = 0, rent = 0;
        if (!accounts.isNull(0) && !"11111111111111111111111111111111".equals(accounts.getJSONObject(0).getString("owner"))) throw new IllegalStateException("Sending wallet must be a system account");
        if (token && !accounts.isNull(2)) {
            JSONObject acct = accounts.getJSONObject(2), info = acct.getJSONObject("data").getJSONObject("parsed").getJSONObject("info");
            if (!"TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA".equals(acct.getString("owner")) || !source.equals(info.getString("owner")) || !Chain.NEIRO.equals(info.getString("mint")) || !"initialized".equals(info.getString("state"))) throw new IllegalStateException("NEIRO account is unavailable");
            neiro = new BigDecimal(info.getJSONObject("tokenAmount").getString("amount")).longValueExact();
        }
        if (token && accounts.isNull(3)) rent = Chain.rentExemption(rpc, 165);
        long minimum = Chain.rentExemption(rpc, 0);
        return new TransferQuote(wire, block.getJSONObject("context").getLong("slot"), latest.getLong("lastValidBlockHeight"), fee, rent, sol, neiro, minimum, token, accounts.isNull(1));
    }
}
