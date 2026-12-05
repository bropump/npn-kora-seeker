package com.neiropay.seeker;

import org.json.JSONArray;
import org.json.JSONObject;
import java.math.BigInteger;

/** Finalized state at the canonical legacy SPL Token account for this operator and NEIRO. */
final class FeeAccount {
    final boolean exists;
    final long rent;
    final BigInteger tokens;
    private FeeAccount(boolean exists,long rent,BigInteger tokens){this.exists=exists;this.rent=rent;this.tokens=tokens;}
    static FeeAccount read(Listing listing)throws Exception{
        String accountKey=Engine.feeAddress(listing.address);
        JSONObject options=Listing.finalized().put("encoding","jsonParsed");
        JSONObject response=(JSONObject)listing.rpc("getAccountInfo",new JSONArray().put(accountKey).put(options));
        if(response.get("value")==JSONObject.NULL){
            long rent=((Number)listing.rpc("getMinimumBalanceForRentExemption",new JSONArray().put(165).put(Listing.finalized()))).longValue();
            Listing.require(rent>0 && rent<=4000000,"Unexpected NEIRO account rent.");
            return new FeeAccount(false,rent,BigInteger.ZERO);
        }
        JSONObject account=response.getJSONObject("value");
        Listing.require(!account.getBoolean("executable") && Chain.TOKEN_PROGRAM.equals(account.getString("owner")),"Unexpected NEIRO fee account program.");
        JSONObject parsed=account.getJSONObject("data").getJSONObject("parsed"),info=parsed.getJSONObject("info");
        Listing.require("account".equals(parsed.getString("type")) && listing.payer.equals(info.getString("owner"))
                && Chain.NEIRO.equals(info.getString("mint")) && "initialized".equals(info.getString("state"))
                && listing.payer.equals(info.optString("closeAuthority",listing.payer)),"NEIRO fee account owner, mint or state differs.");
        JSONObject balance=info.getJSONObject("tokenAmount");
        Listing.require(balance.getInt("decimals")==6,"Unexpected NEIRO decimals.");
        BigInteger amount=new BigInteger(balance.getString("amount"));
        Listing.require(amount.signum()>=0,"Unexpected NEIRO balance.");
        return new FeeAccount(true,account.getLong("lamports"),amount);
    }
}
