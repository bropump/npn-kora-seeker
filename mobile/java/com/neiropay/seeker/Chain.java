package com.neiropay.seeker;

import org.json.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

final class Chain {
    static final String TOKEN_PROGRAM="TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA";
    static final String DEFAULT_RPC=ManagedRpc.URL;
    static final String NEIRO="CTg3ZgYx79zrE1MteDVkmkcGniiFrK1hJ6yiabropump";
    static void requireHttps(String url) {
        android.net.Uri u=android.net.Uri.parse(url);
        if(!"https".equals(u.getScheme()) || u.getHost()==null || u.getUserInfo()!=null)
            throw new IllegalArgumentException("Enter an HTTPS mainnet RPC URL.");
    }
    static long checkMainnet(String url)throws Exception {
        requireHttps(url);
        if(!OperatorKey.MAINNET.equals(call(url,"getGenesisHash",new JSONArray())))
            throw new IllegalArgumentException("This RPC is on a different Solana network. Select mainnet.");
        JSONObject result=(JSONObject)call(url,"getAccountInfo",new JSONArray().put(NEIRO).put(new JSONObject().put("encoding","jsonParsed").put("commitment","confirmed")));
        JSONObject mint=result.optJSONObject("value");
        if(mint==null || !TOKEN_PROGRAM.equals(mint.optString("owner")))
            throw new IllegalArgumentException("RPC did not return the mainnet NEIRO mint.");
        JSONObject parsed=mint.getJSONObject("data").getJSONObject("parsed");
        JSONObject info=parsed.getJSONObject("info");
        if(!"mint".equals(parsed.getString("type")) || !info.getBoolean("isInitialized") || info.getInt("decimals")!=6)
            throw new IllegalArgumentException("RPC returned an invalid NEIRO mint.");
        return result.getJSONObject("context").getLong("slot");
    }
    static Object call(String url,String method,Object params)throws Exception {
        JSONObject request=new JSONObject().put("jsonrpc","2.0").put("id",1).put("method",method).put("params",params);
        if(ManagedRpc.URL.equals(url)){
            JSONObject response=new JSONObject(ManagedRpc.send(request.toString()));
            if(response.has("error"))throw new IOException("Managed RPC rejected "+method);
            return response.get("result");
        }
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(6000);c.setReadTimeout(12000);
        c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");
        try{
            try(OutputStream out=c.getOutputStream()){out.write(request.toString().getBytes(StandardCharsets.UTF_8));}
            if(c.getResponseCode()!=200)throw new IOException("Solana RPC HTTP "+c.getResponseCode());
            try(BufferedReader reader=new BufferedReader(new InputStreamReader(c.getInputStream(),StandardCharsets.UTF_8))){
                StringBuilder buf=new StringBuilder();String line;
                while((line=reader.readLine())!=null){if(buf.length()+line.length()>1000000)throw new IOException("RPC response too large");buf.append(line);}
                JSONObject reply=new JSONObject(buf.toString());if(reply.has("error"))throw new IOException("Solana RPC rejected "+method);
                return reply.get("result");
            }
        }finally{c.disconnect();}
    }
}
