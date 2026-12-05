package com.neiropay.seeker;
import org.json.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.*;
import javax.net.ssl.*;

final class Rpc {
    private static SSLSocketFactory factory;
    private static synchronized SSLSocketFactory peerFactory()throws Exception{
        if(factory!=null)return factory;
        KeyStore device=KeyStore.getInstance("AndroidKeyStore");device.load(null);
        java.security.cert.Certificate cert=device.getCertificate("neiropay.peer.tls.v2");
        if(cert==null)throw new IOException("Operator certificate unavailable");
        KeyStore trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null);
        trust.setCertificateEntry("operator",cert);
        TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(trust);
        SSLContext ssl=SSLContext.getInstance("TLS");ssl.init(null,tm.getTrustManagers(),null);
        factory=ssl.getSocketFactory();return factory;
    }
    static JSONObject call(String method, String token, int timeout) throws Exception {
        JSONObject body=new JSONObject().put("jsonrpc","2.0").put("id",1).put("method",method).put("params",new JSONObject());
        JSONObject r=forward(body,token,timeout);
        if(r.has("error"))throw new IOException("Kora RPC error "+r.getJSONObject("error").optInt("code"));
        return r.getJSONObject("result");
    }
    static JSONObject forward(JSONObject body,String token,int timeout)throws Exception{
        HttpsURLConnection c=(HttpsURLConnection)new URL("https://127.0.0.1:8788").openConnection(Proxy.NO_PROXY);
        c.setSSLSocketFactory(peerFactory());
        // Trust is pinned exclusively to the app's self-signed Keystore certificate above.
        c.setHostnameVerifier((host,session)->host.equals("127.0.0.1"));
        c.setInstanceFollowRedirects(false);
        try {
            c.setConnectTimeout(600); c.setReadTimeout(timeout);
            c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("content-type","application/json");c.setRequestProperty("x-api-key",token);
            try(OutputStream out=c.getOutputStream()){out.write(body.toString().getBytes(StandardCharsets.UTF_8));}
            if(c.getResponseCode()!=200)throw new IOException("HTTP "+c.getResponseCode());
            try(BufferedReader in=new BufferedReader(new InputStreamReader(c.getInputStream(),StandardCharsets.UTF_8))){
                String line;StringBuilder json=new StringBuilder();while((line=in.readLine())!=null)json.append(line);
                return new JSONObject(json.toString());
            }
        }finally{c.disconnect();}
    }
}
