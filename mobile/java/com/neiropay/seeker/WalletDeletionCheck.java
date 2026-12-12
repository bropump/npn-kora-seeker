package com.neiropay.seeker;

import android.content.Context;
import java.math.BigInteger;
import org.json.JSONArray;
import org.json.JSONObject;

/** Read-only checks before destroying the only copy of a device-bound signing key. */
interface WalletDeletionCheck {
    void check(Context app, String address) throws Exception;

    static void mainnet(Context app, String address) throws Exception {
        JSONObject settings = SettingsVault.load(app.getSharedPreferences("settings", 0));
        String rpc = ProviderRpc.savedUrl(settings.optString("rpc"), settings.optBoolean("rpcChosen"));
        if (rpc.isEmpty()) throw new IllegalStateException("Add a mainnet RPC in Settings to check this device-bound wallet before deletion.");
        JSONObject options = new JSONObject().put("commitment", "confirmed");
        try {
            Chain.checkMainnetFresh(rpc);
            ListingRecord records = new ListingRecord(RelayIdentity.get(app).id, address, "");
            JSONArray accounts = ((JSONObject) Chain.call(rpc, "getMultipleAccounts", new JSONArray()
                .put(new JSONArray().put(address).put(records.deviceRecord).put(records.legacyRecord)).put(options.put("encoding","base64")))).getJSONArray("value");
            if (accounts.length() != 3) throw new org.json.JSONException("Incomplete response");
            if (!accounts.isNull(1) || !accounts.isNull(2)) throw new WalletInUse("Restore this wallet and leave the network before deleting its key.");
            if (!accounts.isNull(0) && accounts.getJSONObject(0).getLong("lamports") > 0)
                throw new WalletInUse("This wallet holds SOL. Restore it and withdraw the balance first.");
            options.put("encoding","jsonParsed");
            for (String program : new String[]{Chain.TOKEN_PROGRAM, "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"}) {
                JSONArray tokens = ((JSONObject) Chain.call(rpc, "getTokenAccountsByOwner", new JSONArray()
                    .put(address).put(new JSONObject().put("programId",program)).put(options))).getJSONArray("value");
                for (int i = 0; i < tokens.length(); i++) {
                    String amount = tokens.getJSONObject(i).getJSONObject("account").getJSONObject("data")
                        .getJSONObject("parsed").getJSONObject("info").getJSONObject("tokenAmount").getString("amount");
                    if (new BigInteger(amount).signum() > 0)
                        throw new WalletInUse("This wallet holds tokens. Restore it and transfer them first.");
                }
            }
        } catch (WalletInUse e) { throw e; }
        catch (Exception unavailable) { throw new IllegalStateException("Could not verify the wallet on mainnet. Check your RPC and try again."); }
    }
    class WalletInUse extends IllegalStateException {
        WalletInUse(String message) { super(message); }
    }
}
