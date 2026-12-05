package com.neiropay.seeker;

import android.app.Application;
import android.security.keystore.*;
import android.util.AtomicFile;
import android.util.Base64;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.UUID;

/** Created separately in the UI and operator processes. Enrollment uses an app-private file lock. */
public final class ManagedRpc extends Application {
    static final String URL="https://rpc.neiropay.app";
    private static File dir;
    private static volatile String payer;
    @Override public void onCreate(){super.onCreate();dir=getNoBackupFilesDir();}
    private static byte[] utf(String value){return value.getBytes(StandardCharsets.UTF_8);}
    private static String b64(byte[] bytes){return Base64.encodeToString(bytes,Base64.NO_WRAP);}
    private static KeyStore store()throws Exception{KeyStore k=KeyStore.getInstance("AndroidKeyStore");k.load(null);return k;}
    private static String signature(KeyStore k,String alias,byte[] msg)throws Exception{
        Signature signer=Signature.getInstance("SHA256withECDSA");
        signer.initSign((PrivateKey)k.getKey(alias,null));signer.update(msg);return b64(signer.sign());
    }
    private static AtomicFile state(){return new AtomicFile(new File(dir,"rpc-device-key"));}
    private static String current(){try{return new String(state().readFully(),StandardCharsets.UTF_8);}catch(IOException e){return "";}}
    private static final class EnrollmentExpired extends IOException {}
    private static String post(String path,byte[] body,String alias)throws Exception{
        HttpURLConnection c=(HttpURLConnection)new java.net.URL(URL+path).openConnection();
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(8000);c.setReadTimeout(25000);
        c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");
        try{
            c.setRequestProperty("NPN-Payer",payer);
            if(!alias.isEmpty()){
                String nonce=UUID.randomUUID().toString().replace("-",""),time=Long.toString(System.currentTimeMillis());
                String hash=java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
                String msg="NPN RPC v1\n"+payer+"\n"+time+"\n"+nonce+"\n"+hash;
                c.setRequestProperty("NPN-Nonce",nonce);c.setRequestProperty("NPN-Time",time);
                c.setRequestProperty("NPN-Proof",signature(store(),alias,utf(msg)));
            }
            try(OutputStream out=c.getOutputStream()){out.write(body);}
            int code=c.getResponseCode();
            if(code==401)throw new EnrollmentExpired();
            if(code!=200)throw new IOException("Managed RPC returned HTTP "+code);
            try(InputStream in=c.getInputStream()){
                byte[] result=in.readNBytes(2_000_001);
                if(result.length>2_000_000)throw new IOException("RPC response too large");
                return new String(result,StandardCharsets.UTF_8);
            }
        }finally{c.disconnect();}
    }
    private static synchronized String enroll(String previous)throws Exception{
        try(RandomAccessFile f=new RandomAccessFile(new File(dir,"rpc-enrollment.lock"),"rw");FileLock lock=f.getChannel().lock()){
            OperatorKey operator=new OperatorKey(OperatorKey.MAINNET);
            payer=MainActivity.base58(operator.address);
            String old=current();if(!old.isEmpty()&&!old.equals(previous))return old;
            String challenge=new JSONObject(post("/challenge",utf("{}"),"")).getString("challenge");
            byte[] nonce=Base64.decode(challenge,Base64.DEFAULT);if(nonce.length!=32)throw new IOException("Invalid gateway challenge");
            String alias="npn.rpc."+UUID.randomUUID();KeyStore k=store();boolean saved=false;
            try{
                KeyPairGenerator gen=KeyPairGenerator.getInstance("EC","AndroidKeyStore");
                gen.initialize(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256)
                    .setDevicePropertiesAttestationIncluded(true).setAttestationChallenge(nonce).build());
                KeyPair pair=gen.generateKeyPair();JSONArray chain=new JSONArray();
                for(java.security.cert.Certificate cert:k.getCertificateChain(alias))chain.put(b64(cert.getEncoded()));
                byte[] msg=utf("NPN device enrollment v1\n"+payer+"\n"+challenge+"\n"+b64(pair.getPublic().getEncoded()));
                byte[] proof=new byte[msg.length+1];proof[0]=(byte)255;System.arraycopy(msg,0,proof,1,msg.length);
                JSONObject request=new JSONObject().put("chain",chain).put("challenge",challenge)
                    .put("proof",signature(k,alias,msg)).put("operator",b64(operator.sign(proof)));
                if(!new JSONObject(post("/enroll",utf(request.toString()),"")).getBoolean("enrolled"))throw new IOException("Device verification failed");
                AtomicFile file=state();FileOutputStream stream=file.startWrite();
                try{stream.write(utf(alias));file.finishWrite(stream);}catch(Exception e){file.failWrite(stream);throw e;}
                saved=true;if(old.startsWith("npn.rpc."))k.deleteEntry(old);return alias;
            }finally{if(!saved)k.deleteEntry(alias);}
        }
    }
    static String send(String json)throws Exception{
        return signedPost("/",utf(json));
    }
    private static volatile long nextEnrollmentCheck;
    static void ensureRelayEnrollment()throws Exception{
        long now=android.os.SystemClock.elapsedRealtime();
        if(now<nextEnrollmentCheck)return;
        if(!new JSONObject(signedPost("/status",utf("{}"))).getBoolean("enrolled"))throw new IOException("Device verification failed");
        nextEnrollmentCheck=now+60000;
    }
    private static String signedPost(String path,byte[] body)throws Exception{
        String alias=current();if(alias.isEmpty()||payer==null)alias=enroll("");
        try{return post(path,body,alias);}
        catch(EnrollmentExpired e){return post(path,body,enroll(alias));}
    }
}
