package com.neiropay.seeker;

import android.content.Context;

final class Engine {
    static { System.loadLibrary("neiro_seeker"); }
    static native String run(Context context, String config, String rpc, String genesis, OperatorKey signer, byte[] key, String apiToken, String jupiterKey);
    static native String ownerTransfer(OperatorKey key, byte[] payer, String recipient, String blockhash, long amount, boolean token);
    static native String setupWire(byte[] payer,String blockhash,byte[] terms,byte[] signature,long rent,boolean writeRecord,boolean includeAta);
    static native String feeAddress(byte[] payer);
    static native String transferDraft(String source,String destination,String blockhash,long amount,boolean token);
    static native String priceCheck(Context ctx);
    static String priceResponse(String ids)throws Exception {
        if(ids.length()>6000 || !ids.matches("[1-9A-HJ-NP-Za-km-z]{32,44}(,[1-9A-HJ-NP-Za-km-z]{32,44})*"))throw new java.io.IOException("Invalid price request");
        javax.net.ssl.HttpsURLConnection c=(javax.net.ssl.HttpsURLConnection)new java.net.URL("https://price.neiropay.app/price/v3?ids="+ids).openConnection();
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(5000);c.setReadTimeout(10000);c.setRequestProperty("Accept","application/json");
        try{
            if(c.getResponseCode()!=200)throw new java.io.IOException("Price HTTP "+c.getResponseCode());
            try(java.io.InputStream in=c.getInputStream()){
                byte[] data=in.readNBytes(65537);if(data.length>65536)throw new java.io.IOException("Price response too large");
                return new String(data,java.nio.charset.StandardCharsets.UTF_8);
            }
        }finally{c.disconnect();}
    }
    static native String swapDraft(String payer,String block,String seed,long amount,long minimum,long rent,boolean unwrap);
    static String managedRpc(String json)throws Exception{
        try{return ManagedRpc.send(json);}
        catch(Exception e){
            android.util.Log.w("NpnManagedRpc","Transport failure: "+e.getClass().getSimpleName());
            throw e;
        }
    }
    static native void stop();
}
