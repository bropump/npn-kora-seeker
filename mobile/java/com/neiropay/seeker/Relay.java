package com.neiropay.seeker;

import android.util.Base64;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import com.neovisionaries.ws.client.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.*;
import org.json.JSONObject;

/** One authenticated outbound link. Only stock public Kora calls can cross it. */
final class Relay implements AutoCloseable {
    interface Status {void update(String state);}
    static final Set<String> METHODS=Set.of("liveness","getVersion","getConfig","getBlockhash","getPayerSigner","getSupportedTokens","estimateTransactionFee","signTransaction","signAndSendTransaction");
    final String origin, payer, token;
    volatile boolean payments;
    volatile boolean policyVerified=true;
    synchronized void setPayments(boolean allowed){if(payments!=allowed){payments=allowed;dropSocket();}}
    static String managedOrigin(byte[] address){
        String alphabet="abcdefghijklmnopqrstuvwxyz234567";StringBuilder out=new StringBuilder();int acc=0,bits=0;
        for(byte v:address){acc=acc<<8|(v&255);bits+=8;while(bits>=5){bits-=5;out.append(alphabet.charAt((acc>>bits)&31));}acc&=(1<<bits)-1;}
        if(bits>0)out.append(alphabet.charAt((acc<<(5-bits))&31));
        return "https://op-"+out+".neiropay.com";
    }
    static String publicUrl(String origin,byte[] address){if(origin.equals("https://seeker.neiropay.com"))return origin+"/"+MainActivity.base58(address);return origin.equals(managedOrigin(address))?origin+"/":origin+"/kora/"+MainActivity.base58(address);}

    final OperatorKey key;
    final Status status;
    final Thread thread;
    final ConnectivityManager network;
    final ConnectivityManager.NetworkCallback networkChange=new ConnectivityManager.NetworkCallback(){
        private Network previous;
        public void onAvailable(Network n){if(previous!=null && !previous.equals(n))dropSocket();previous=n;}
        public void onLost(Network n){if(n.equals(previous)){previous=null;dropSocket();}}
    };
    void dropSocket(){WebSocket ws=current;if(ws!=null)try{ws.getSocket().close();}catch(Exception ignored){}}

    final ExecutorService calls=Executors.newFixedThreadPool(4);
    final Semaphore slots=new Semaphore(16);
    volatile boolean stopped;
    volatile WebSocket current;
    static String origin(String input){
        if(input.isEmpty())return "";
        URI u=URI.create(input);
        if(!"https".equals(u.getScheme()) || u.getHost()==null || u.getUserInfo()!=null || u.getRawQuery()!=null || u.getFragment()!=null ||
           !(u.getPath().isEmpty() || u.getPath().equals("/")) || u.getPort()>65535 || u.getPort()==0)
            throw new IllegalArgumentException("Enter an HTTPS relay origin without a path or credentials.");
        return "https://"+u.getHost().toLowerCase(java.util.Locale.ROOT)+(u.getPort()<0 || u.getPort()==443?"":":"+u.getPort());
    }
    Relay(Context context,String origin,OperatorKey key,String token,boolean payments,Status status){
        this.payments=payments;this.origin=origin;this.key=key;this.token=token;this.status=status;this.payer=MainActivity.base58(key.address);
        network=context.getSystemService(ConnectivityManager.class);network.registerDefaultNetworkCallback(networkChange);
        thread=new Thread(this::run,"operator-relay");thread.start();
    }
    private static String publicError(JSONObject error){
        if(error.optInt("code")!=-32093)return "Operator rejected the request. Check policy, funding or RPC availability.";
        String detail=error.optString("message").toLowerCase(java.util.Locale.ROOT);
        if(detail.contains("pric") || detail.contains("jupiter"))return "Operator could not obtain a token price.";
        if(detail.contains("blockhash"))return "Operator RPC could not find the transaction blockhash.";
        if(detail.contains("simulate"))return "Operator RPC could not simulate the transaction.";
        if(detail.contains("invalid type") || detail.contains("deserialize") || detail.contains("parse") || detail.contains("invalid value")){
            return "Operator could not decode a Solana RPC response.";
        }
        if(detail.contains("account"))return "Operator RPC could not read a required account.";
        return "Operator could not complete its Solana RPC request.";
    }
    private void run(){
        int delay=1;
        while(!stopped){
            CountDownLatch ended=new CountDownLatch(1);
            final java.util.concurrent.atomic.AtomicBoolean authenticated=new java.util.concurrent.atomic.AtomicBoolean();
            final java.util.concurrent.atomic.AtomicLong lastPong=new java.util.concurrent.atomic.AtomicLong(android.os.SystemClock.elapsedRealtime());
            try{
                WebSocket ws=new WebSocketFactory().setConnectionTimeout(8000).createSocket("wss"+origin.substring(5)+"/connect"+(origin.equals("https://seeker.neiropay.com")?"/"+payer:""));
                current=ws;ws.setPingInterval(15000).setFrameQueueSize(20).setMaxPayloadSize(65536);
                ws.addListener(new WebSocketAdapter(){
                    public void onPongFrame(WebSocket w,WebSocketFrame f){lastPong.set(android.os.SystemClock.elapsedRealtime());}
                    public void onDisconnected(WebSocket w,WebSocketFrame a,WebSocketFrame b,boolean remote){ended.countDown();}
                    public void onTextMessage(WebSocket w,String text){
                        try{
                            if(stopped || w!=current || text.length()>65536)throw new IllegalStateException();
                            JSONObject m=new JSONObject(text);String type=m.getString("type");
                            if(type.equals("challenge") && !authenticated.get()){
                                String n=m.getString("nonce");if(!n.matches("[A-Za-z0-9_-]{43}"))throw new IllegalArgumentException();
                                byte[] msg=("\0NeiroPayRelay/1\n"+origin+"\n"+payer+"\n"+n).getBytes(StandardCharsets.UTF_8);msg[0]=(byte)255;
                                String sig=Base64.encodeToString(key.sign(msg),Base64.NO_WRAP);
                                w.sendText(new JSONObject().put("type","auth").put("payments",payments).put("payer",payer).put("signature",sig).toString());
                            }else if(type.equals("ready") && !authenticated.get()){
                                authenticated.set(true);status.update("Connected");
                            }else if(type.equals("request") && authenticated.get()){
                                String ticket=m.getString("ticket");JSONObject body=m.getJSONObject("body");
                                if(!ticket.matches("[a-f0-9-]{36}") || !METHODS.contains(body.optString("method")) || !slots.tryAcquire())throw new IllegalArgumentException();
                                if((!payments || !policyVerified) && (body.optString("method").equals("signTransaction")||body.optString("method").equals("signAndSendTransaction"))){
                                    slots.release();JSONObject denied=new JSONObject().put("jsonrpc","2.0").put("id",body.opt("id")).put("error",new JSONObject().put("code",-32601).put("message","Operator has not enabled public sponsorship"));
                                    w.sendText(new JSONObject().put("type","reply").put("ticket",ticket).put("body",denied).toString());return;
                                }
                                calls.execute(()->{
                                    try{
                                        JSONObject reply;
                                        try{
                                            if((!policyVerified || !payments) && body.optString("method").startsWith("sign"))throw new IllegalStateException();
                                            reply=Rpc.forward(body,token,100000);
                                            // Upstream transport errors can include the provider URL. Only return the error code publicly.
                                            if(reply.has("error"))reply.put("error",new JSONObject().put("code",reply.getJSONObject("error").optInt("code",-32000)).put("message",publicError(reply.getJSONObject("error"))));
                                        }
                                        catch(Exception err){reply=new JSONObject().put("jsonrpc","2.0").put("id",body.opt("id")).put("error",new JSONObject().put("code",-32000).put("message","Local operator unavailable; reconcile prior requests before retry"));}
                                        if(!stopped && current==w)w.sendText(new JSONObject().put("type","reply").put("ticket",ticket).put("body",reply).toString());
                                    }catch(Exception ignored){}finally{slots.release();}
                                });
                            }else throw new IllegalArgumentException();
                        }catch(Exception e){w.disconnect(1008,"Invalid relay message");}
                    }
                });
                ws.connect();
                long authDeadline=android.os.SystemClock.elapsedRealtime()+15000;
                while(!stopped && !ended.await(10,TimeUnit.SECONDS)){
                    long now=android.os.SystemClock.elapsedRealtime();
                    if((!authenticated.get() && now>authDeadline) || now-lastPong.get()>50000){dropSocket();break;}
                }
            }catch(Exception ignored){}finally{WebSocket w=current;current=null;if(w!=null)w.disconnect();}
            if(!stopped){
                status.update("Reconnecting");if(authenticated.get())delay=1;
                try{Thread.sleep(1000L*delay);}catch(InterruptedException ignored){}
                delay=Math.min(30,delay*2);
            }
        }
    }
    public void close(){stopped=true;try{network.unregisterNetworkCallback(networkChange);}catch(Exception ignored){}dropSocket();thread.interrupt();WebSocket w=current;if(w!=null)w.disconnect();calls.shutdownNow();}
}
