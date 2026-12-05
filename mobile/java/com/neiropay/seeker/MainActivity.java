package com.neiropay.seeker;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.*;
import android.os.*;
import android.util.Base64;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.math.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.concurrent.*;
import org.json.JSONObject;
import org.json.JSONArray;

public class MainActivity extends androidx.appcompat.app.AppCompatActivity {
    private static final String DEFAULT_RPC=Chain.DEFAULT_RPC;
    private SharedPreferences prefs;
    private LinearLayout col;
    private OperatorLayout layout;
    private TextView relayInfo,activePayment,operatingBalance,withdrawableNeiro;
    private Button copyUrlButton,setupButton,leaveButton,receiptButton;
    private TextView solMetric,earnedMetric,custody;
    private final Button[] withdrawButtons=new Button[2],fundButtons=new Button[2];
    private boolean readingBalance;
    private String publishedUrl;
    private long nextBalance;
    
    private void refreshSoon(){nextBalance=0;}
    private String shortAddress(String a){return a.length()<12?a:a.substring(0,5)+"…"+a.substring(a.length()-5);}
    private boolean autoSetup;
    private boolean wasRunning;

    private TextView status, details, wallet, notice, identity;
    private EditText rpc, cap, rate;
    private PriceForm prices;
    private TextView permissions;
    private Button start, stop, probe, connect;
    private String secret, advanced;
    private JSONObject saved=new JSONObject();
    private boolean starting, stopRequested, restartForSettings;
    private long runChange;
    private boolean polling=false, resumed=false, verifying=false;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newCachedThreadPool();
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView line(String s,int size,boolean bold){return layout.label(col,s,size,OperatorLayout.INK,bold);}
    private Button button(String text,Runnable action){return layout.action(col,text,false,action);}
    private EditText field(String label,String value,boolean password){return layout.input(col,label,value,password);}
    private void group(int page,String name){col=layout.card(page,false);line(name,19,true);}
    @Override public void onCreate(Bundle b){
        super.onCreate(b);stopRequested=b!=null && b.getBoolean("stopRequested");restartForSettings=b!=null && b.getBoolean("restartForSettings");prefs=getSharedPreferences("settings",MODE_PRIVATE);
        prefs.edit().remove("wallet").remove("withdrawAddress").remove("payoutKey").apply();
        getSharedPreferences("wallet-association",0).edit().clear().apply();
        String settingsError="";try{saved=SettingsVault.load(prefs);}catch(Exception e){settingsError="Could not read saved settings. Review the fields before starting."; }
        if(!saved.has("mainnetSchema") && saved.length()>0){
            saved=new JSONObject();settingsError="Update applied. Review your mainnet RPC and operator policy before starting.";
        }
        if(!saved.has("rpcChosen") && "https://api.mainnet-beta.solana.com".equals(saved.optString("rpc"))){
            try{saved.put("rpc",DEFAULT_RPC);SettingsVault.save(prefs,saved);}catch(Exception e){settingsError="Could not save managed RPC settings.";}
        }
        secret=saved.optString("peer","");advanced=saved.optString("advanced","");
        layout=new OperatorLayout(this);
        layout.title(0,"Overview");layout.title(1,"Wallet");layout.title(2,"Settings");
        col=layout.card(0,true);
        layout.label(col,"Operator",14,0xffc7e4c9,true);
        status=layout.label(col,"Stopped",29,OperatorLayout.WHITE,true);
        details=layout.label(col,"Start to create your operator wallet.",15,0xffe6f4e3,false);
        start=layout.action(col,"Start",true,()->{autoSetup=true;startNode();});
        setupButton=layout.action(col,"Fund SOL",true,()->openMoney(true));setupButton.setVisibility(View.GONE);
        stop=layout.action(col,"Stop operator",false,this::stopNode);
        stop.setVisibility(View.GONE);
        col=layout.card(0,false);
        addWalletActions(col,0);
        layout.label(col,"Operator SOL",14,OperatorLayout.SUB,true);solMetric=line("—",28,true);
        layout.label(col,"NEIRO earned",14,OperatorLayout.SUB,true);earnedMetric=line("—",28,true);
        layout.label(col,"Finalized sponsorship payments tracked on this phone.",13,OperatorLayout.SUB,false);
        group(0,"Network listing");
        relayInfo=line("Available after your mainnet listing is finalized",14,false);relayInfo.setTextIsSelectable(true);
        LinearLayout listingActions=layout.actionRow(col);
        copyUrlButton=layout.rowButton(listingActions,"Copy URL",false,1,()->copy("Operator URL",operatorInfo().optString("url")));
        copyUrlButton.setVisibility(View.GONE);
        receiptButton=layout.rowButton(listingActions,"View listing receipt",false,1.4f,()->startActivity(new Intent(this,ListingActivity.class).putExtra("receipt",true)));
        receiptButton.setVisibility(View.GONE);
        leaveButton=layout.leaveAction(col,()->openListing(true));leaveButton.setVisibility(View.GONE);
        group(1,"Operator wallet");
        layout.label(col,"SOL balance",14,OperatorLayout.SUB,true);operatingBalance=line("—",23,true);
        layout.label(col,"NEIRO available to withdraw",14,OperatorLayout.SUB,true);withdrawableNeiro=line("—",23,true);
        custody=line("",14,false);
        addWalletActions(col,1);
        button("Swap NEIRO to SOL",()->startActivity(new Intent(this,SwapActivity.class)));
        walletAvailability(!operatorInfo().optString("payer").isEmpty());
        button("Copy deposit address",()->copy("Operator deposit address",operatorInfo().optString("payer")));
        group(2,"What customers pay");prices=new PriceForm(layout,col,prefs);
        group(2,"What your operator can sign");
        permissions=line("Pays network fees for eligible transactions. The standard policy blocks clients from moving SOL or tokens out of your operator wallet.",14,false);
        String oldCap=prefs.getString("cap","100000");
        String solLimit=prefs.getString("capSol",null);
        if(solLimit==null)try{solLimit=TransferQuote.units(Long.parseLong(oldCap),9);}catch(NumberFormatException e){solLimit="0.0001";}
        cap=field("Max network fee your operator pays (SOL)",solLimit,false);cap.setInputType(8194);
        line("Example: with a 0.0001 SOL limit, a 0.00012 SOL network fee is rejected. Customers can send larger amounts from their own wallets.",14,false);
        rate=field("Request limit (calls per second)",prefs.getString("rate","10"),false);rate.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        line("Caps incoming Kora calls, including fee quotes and signing requests. Excess calls are rejected until capacity is available.",14,false);

        group(2,"Operator wallet");
        identity=line("Start to verify the fee payer.",14,false);identity.setTextIsSelectable(true);
        button("Copy fee-payer address",this::copyActivePayer);button("Refresh balance",this::balance);
        group(2,"Network");
        rpc=field("Solana RPC URL",DEFAULT_RPC,true);rpc.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        rpc.setText(savedRpc());rpc.setSaveEnabled(false);
        line("Managed RPC is included for verified Seekers. You can enter your own HTTPS RPC.",14,false);
        button("Verify mainnet and NEIRO mint",this::verifyMainnet);
        line("Price feed · price.neiropay.app",15,true);
        group(2,"Diagnostics");
        probe=button("Check Solana RPC",this::checkRpc);
        button("Check NEIRO price",()->{note("Checking price.neiropay.app…");io.execute(()->{try{String v=Engine.priceCheck(getApplicationContext());ui.post(()->note(v));}catch(Exception e){ui.post(()->note("Price service unavailable. Try again."));}});});
        button("Test NEIRO fee quote",this::quote);
        button("Test mainnet and device signer",this::checkDevice);
        group(2,"Background operation");
        line("Start Kora keeps the operator running after you close the app. It resumes after reboot and first unlock. Stop Kora ends the session and clears the restart session.",14,false);
        button("Background battery settings",()->startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)));
        group(2,"Configuration");
        button("Copy operator brief for my AI",()->copy("Operator brief",
            "Use the Neiro Payment Network operator guide at https://github.com/bropump/neiro-payment-network and the published Bunny Kora template. "
            +"Help me configure a Seeker operator on Solana mainnet. Ask which programs to sponsor. "
            +"My pricing mode is "+prices.mode+", the transaction limit is "+cap.getText()+" SOL, and the request limit is "+rate.getText()+" per second. "
            +"Return Kora 3.0 TOML with Jupiter pricing and the canonical NEIRO mint "+Chain.NEIRO+". "
            +"Explain the fee-payer permissions. I enter RPC credentials locally on my phone."));
        button("Edit full Kora TOML",this::editToml);
        button("Load NPN Kora preset",()->new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("Load the Bunny operator template?")
            .setMessage("This enables the published broad program policy and a 0.25 SOL per-transaction allowance. Review the TOML before starting. The template uses Jupiter pricing.")
            .setNegativeButton("Cancel",null).setPositiveButton("Review preset",(d,w)->{
                try(InputStream in=getAssets().open("bunny.toml")){
                    String preset=new String(in.readAllBytes(),StandardCharsets.UTF_8);
                    editToml(preset);
                }catch(Exception e){note("Unable to load the operator template.");}
            }).show());
        layout.action(col,"Apply settings",true,()->{layout.select(0);autoSetup=true;startNode(true);});
        
        layout.select(b==null?0:b.getInt("tab",0));note(settingsError);applyAdvanced();stop.setEnabled(false);probe.setEnabled(false);
    }
    private void openListing(boolean leave){startActivity(new Intent(this,ListingActivity.class).putExtra("leave",leave).putExtra("automatic",true));}
    private void addWalletActions(LinearLayout parent,int page){
        LinearLayout row=layout.actionRow(parent);
        fundButtons[page]=layout.rowButton(row,"Fund SOL",true,1,()->openMoney(true));
        withdrawButtons[page]=layout.rowButton(row,"Withdraw",false,1,()->openMoney(false));
    }
    private void walletAvailability(boolean created){
        for(Button withdraw:withdrawButtons)withdraw.setEnabled(created);
        for(Button fund:fundButtons)fund.setText(created?"Fund SOL":"Start operator");
    }
    private void openMoney(boolean fund){
        if(operatorInfo().optString("payer").isEmpty()){if(fund){layout.select(0);autoSetup=true;startNode();}else note("Start the operator to create its wallet first.");return;}
        if(fund)autoSetup=true;
        startActivity(new Intent(this,OwnerActivity.class).putExtra("fund",fund).putExtra("treasury",""));
    }
    private String savedRpc(){
        String value=saved.optString("rpc",DEFAULT_RPC);
        return "https://api.mainnet-beta.solana.com".equals(value) && !saved.has("rpcChosen")?DEFAULT_RPC:value;
    }
    private void note(String s){layout.note(s);}
    private static void display(TextView view,String value){if(!android.text.TextUtils.equals(view.getText(),value))view.setText(value);}
    static String base58(byte[] input){
        String alphabet="123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";BigInteger x=new BigInteger(1,input),b=BigInteger.valueOf(58);
        StringBuilder out=new StringBuilder();while(x.signum()>0){BigInteger[] qr=x.divideAndRemainder(b);out.append(alphabet.charAt(qr[1].intValue()));x=qr[0];}
        for(byte v:input){if(v!=0)break;out.append('1');}return out.reverse().toString();
    }
    private String config()throws Exception{
        if(!advanced.isEmpty())return advanced;
        String price=prices.toml();
        long c=PriceForm.units(cap.getText().toString(),9,"Enter a positive SOL limit with up to nine decimal places.");
        long r=PriceForm.units(rate.getText().toString(),0,"Enter a positive whole number of requests per second.");
        try(InputStream in=getAssets().open("priced.toml");BufferedReader reader=new BufferedReader(new InputStreamReader(in,StandardCharsets.UTF_8))){
            StringBuilder sb=new StringBuilder();String l;
            while((l=reader.readLine())!=null){
                if(l.equals("type = \"margin\""))l=price;
                if(l.startsWith("margin = "))continue;
                if(l.startsWith("max_allowed_lamports = "))l="max_allowed_lamports = "+c;
                if(l.startsWith("rate_limit = "))l="rate_limit = "+r;
                if(l.startsWith("global_rate_limit = "))l="global_rate_limit = "+r;
                sb.append(l).append('\n');
            }return sb.toString();
        }
    }
    private void applyAdvanced(){boolean form=advanced.isEmpty();prices.panel.setVisibility(form?View.VISIBLE:View.GONE);permissions.setText(form?"Pays network fees for eligible transactions. The standard policy blocks clients from moving SOL or tokens out of your operator wallet.":"Custom Kora TOML controls signing permissions, pricing and spending limits.");cap.setEnabled(form);rate.setEnabled(form);if(!form){rate.setInputType(android.text.InputType.TYPE_CLASS_TEXT);rate.setText("From custom Kora TOML");}else if(rate.getText().toString().equals("From custom Kora TOML")){rate.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);rate.setText(prefs.getString("rate","10"));}}
    private void editToml(){try{editToml(config());}catch(Exception e){note(e.getMessage());}}
    private void editToml(String template){
        try{
            EditText t=new EditText(this);t.setTypeface(Typeface.MONOSPACE);t.setTextSize(12);t.setMinLines(8);t.setMaxLines(15);t.setGravity(Gravity.TOP);t.setText(template);
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("Kora configuration").setMessage("Paste Kora TOML from your agent or edit it here. Review fee-payer permissions before applying. Keep credentials in the separate fields.")
                .setView(t).setPositiveButton("Use TOML",(d,w)->{advanced=t.getText().toString();applyAdvanced();note("Custom TOML selected. Start Kora to apply.");})
                .setNeutralButton("Use form",(d,w)->{advanced="";prefs.edit().remove("advanced").apply();applyAdvanced();note("Form settings selected.");}).setNegativeButton("Cancel",null).show();
        }catch(Exception e){note(e.getMessage());}
    }
    private void stopNode(){
        stopRequested=true;starting=false;autoSetup=false;runChange++;
        display(status,"Stopping…");display(details,"Disconnecting your operator.");
        stop.setEnabled(false);setupButton.setVisibility(View.GONE);
        try{startService(new Intent(this,OperatorService.class).setAction(OperatorService.STOP));}
        catch(RuntimeException e){stopRequested=false;note("Couldn’t stop the operator. Try again.");}
    }
    private void startNode(){startNode(false);}
    private void startNode(boolean apply){
        if(stopRequested || starting)return;
        try{
            String endpoint=rpc.getText().toString().trim();Chain.requireHttps(endpoint);
            String relayOrigin="NeiroPay";
            String cfg=config(), j="";
            if(secret.isEmpty()){byte[] random=new byte[32];new SecureRandom().nextBytes(random);secret=Base64.encodeToString(random,Base64.URL_SAFE|Base64.NO_WRAP|Base64.NO_PADDING);}
            saved.put("rpcChosen",true).put("publicPayments",false).put("relay",relayOrigin).put("mainnetSchema",1).put("rpc",endpoint).put("advanced",advanced).put("peer",secret);SettingsVault.save(prefs,saved);
            if(advanced.isEmpty()){
                SharedPreferences.Editor editor=prefs.edit().putString("capSol",cap.getText().toString()).putString("rate",rate.getText().toString());
                prices.save(editor);editor.apply();
            }
            if(apply && servicePresent()){
                stopNode();restartForSettings=true;note("Applying your settings…");return;
            }
            Intent i=new Intent(this,OperatorService.class).putExtra("publicPayments",false).putExtra("relay",relayOrigin).putExtra("rpc",endpoint).putExtra("jupiter",j).putExtra("config",cfg).putExtra("token",secret);
            if(checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},23);
            runChange++;long change=runChange;startForegroundService(i);starting=true;ui.postDelayed(()->{if(runChange==change)starting=false;},3500);display(status,"Starting…");start.setEnabled(false);note("");
        }catch(Exception e){note(e.getMessage());}
    }
    private JSONObject operatorInfo(){
        try{JSONObject info=new JSONObject(new String(Files.readAllBytes(new File(getFilesDir(),"operator-info.json").toPath()),StandardCharsets.UTF_8));return OperatorKey.MAINNET.equals(info.optString("genesis"))?info:new JSONObject();}
        catch(Exception e){return new JSONObject();}
    }
    private void copyActivePayer(){
        if(!stop.isEnabled()){note("Start Kora on the intended network before copying a funding address.");return;}
        String token=secret;
        io.execute(()->{
            try{
                String active=Rpc.call("getPayerSigner",token,2500).getString("signer_address");
                if(!active.equals(operatorInfo().optString("payer")))throw new IOException("Fee payer changed");
                ui.post(()->{if(stop.isEnabled())copy("Fee payer",active);});
            }catch(Exception e){ui.post(()->note("Could not verify the active fee payer."));}
        });
    }
    private void copy(String label,String value){
        if(value.isEmpty()){note("Start Kora first.");return;}
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(label,value));note("Copied "+label.toLowerCase()+".");
    }
    private String address(){
        ConnectivityManager cm=getSystemService(ConnectivityManager.class);
        Network net=cm.getActiveNetwork();NetworkCapabilities caps=cm.getNetworkCapabilities(net);
        LinkProperties lp=cm.getLinkProperties(net);
        if(caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)&&lp!=null)
            for(LinkAddress a:lp.getLinkAddresses())if(a.getAddress() instanceof Inet4Address)return a.getAddress().getHostAddress();
        return null;
    }
    private void copyPeer(){
        String host=address();if(!stop.isEnabled()||host==null){note("Start Kora on Wi-Fi to copy the local peer endpoint.");return;}
        ClipData clip=ClipData.newPlainText("Kora peer","https://neiro-operator.invalid:8788\nIP: "+host+"\nX-API-Key: "+secret);
        android.os.PersistableBundle flags=new android.os.PersistableBundle();flags.putBoolean("android.content.extra.IS_SENSITIVE",true);clip.getDescription().setExtras(flags);
        getSystemService(ClipboardManager.class).setPrimaryClip(clip);note("Copied the endpoint and session token. Pin the peer certificate on the client.");
    }
    private void balance(){refreshSoon();readBalance(true);}
    private void readBalance(boolean announce){
        JSONObject info=operatorInfo();String pub=info.optString("payer"),endpoint=savedRpc(),credential=secret;
        if(pub.isEmpty()||readingBalance)return;
        readingBalance=true;nextBalance=android.os.SystemClock.elapsedRealtime()+20000;
        io.execute(()->{
            String sol="Unavailable",held="NEIRO unavailable",earned="Unavailable";Boolean listed=null;String verifiedUrl="";
            try{
                Chain.checkMainnet(endpoint);
                long lamports=((JSONObject)Chain.call(endpoint,"getBalance",new JSONArray().put(pub).put(new JSONObject().put("commitment","confirmed")))).getLong("value");
                sol=TransferQuote.units(lamports,9)+" SOL";
                held=TransferQuote.units(TransferQuote.operatorNeiro(endpoint,pub),6)+" NEIRO";
            }catch(Exception ignored){}
            try{Listing entry=new Listing(this,endpoint,info.optString("url"),credential,pub);listed=entry.closePreview()>0;if(entry.hasPublishedUrl)verifiedUrl=entry.url;}catch(Exception ignored){}
            try{Earnings tracker=Earnings.get(this);tracker.sync(endpoint,pub);earned=tracker.display(pub)+" NEIRO";}catch(Exception ignored){}
            final String solText=sol,heldText=held,earnedText=earned;
            final Boolean canLeave=listed;final String chainUrl=verifiedUrl;
            ui.post(()->{readingBalance=false;if(isDestroyed()||!pub.equals(operatorInfo().optString("payer")))return;
                display(solMetric,solText);display(earnedMetric,earnedText);display(operatingBalance,solText);display(withdrawableNeiro,heldText);
                display(custody,shortAddress(pub)+"  ·  Android Keystore\n"+info.optString("storage")+". This phone signs Kora payments.");
                if(canLeave!=null)publishedUrl=chainUrl;
                if(canLeave!=null)leaveButton.setVisibility(canLeave?View.VISIBLE:View.GONE);
                if(announce)note("Balances refreshed.");
            });
        });
    }
    private boolean checkingReceipt;
    private long nextReceiptCheck;
    private void refreshReceipt(JSONObject info){
        long now=android.os.SystemClock.elapsedRealtime();
        if(checkingReceipt||now<nextReceiptCheck)return;
        checkingReceipt=true;nextReceiptCheck=now+3500;
        String endpoint=savedRpc(),credential=secret;
        io.execute(()->{
            boolean complete=false;
            try{
                Listing entry=new Listing(this,endpoint,info.optString("url"),credential,info.getString("payer"));
                entry.recover(false);complete=!entry.journal.contains("pending");
            }catch(Exception ignored){}
            final boolean refreshed=complete;
            ui.post(()->{checkingReceipt=false;if(isDestroyed()||!resumed||!refreshed)return;
                refreshSoon();if(servicePresent())startService(new Intent(this,OperatorService.class).setAction(OperatorService.RECHECK));
            });
        });
    }
    private boolean servicePresent(){
        for(ActivityManager.RunningServiceInfo service:getSystemService(ActivityManager.class).getRunningServices(32))
            if(OperatorService.class.getName().equals(service.service.getClassName()))return true;
        return false;
    }
    private void checkDevice(){
        String endpoint=rpc.getText().toString().trim();note("Checking mainnet and device signer…");
        io.execute(()->{
            String stage="mainnet connection",result;
            try{
                long slot=Chain.checkMainnet(endpoint);stage="device signer";
                OperatorKey key=new OperatorKey(OperatorKey.MAINNET);
                byte[] challenge="NeiroPay device readiness check".getBytes(StandardCharsets.UTF_8);
                byte[] signature=key.sign(challenge);
                java.security.KeyStore store=java.security.KeyStore.getInstance("AndroidKeyStore");store.load(null);
                java.security.Signature verify=java.security.Signature.getInstance("Ed25519");
                verify.initVerify(store.getCertificate("neiropay.payer.v1."+OperatorKey.MAINNET));verify.update(challenge);
                if(!verify.verify(signature))throw new IOException("Device signature did not verify");
                result="Device check passed · mainnet slot "+slot+" · NEIRO verified · "+key.protection+" Ed25519 signature verified";
            }catch(Exception e){result="Device check failed at "+stage+" · "+e.getClass().getSimpleName()+
                (e instanceof java.security.GeneralSecurityException && e.getMessage()!=null?" · "+e.getMessage():"");}
            final String v=result;ui.post(()->{note(v);});
        });
    }
    private void verifyMainnet(){
        String endpoint=rpc.getText().toString().trim();note("Checking mainnet and NEIRO…");
        io.execute(()->{String value;
            try{value="Mainnet verified · NEIRO mint · 6 decimals · slot "+Chain.checkMainnet(endpoint);}
            catch(Exception e){value=e instanceof IllegalArgumentException?e.getMessage():"Unable to verify mainnet. Check your RPC and connection.";}
            final String result=value;ui.post(()->{note(result);});
        });
    }
    private void quote(){
        if(!wasRunning){note("Start Kora before requesting a quote.");return;}
        String token=secret;note("Requesting a live NEIRO fee quote…");
        io.execute(()->{String value;try{
            JSONObject signer=Rpc.call("getPayerSigner",token,5000);
            String payer=signer.getString("signer_address");
            String hash=Rpc.call("getBlockhash",token,10000).getString("blockhash");
            // Unsigned, read-only quote for a no-op compute-budget instruction. Never submitted.
            byte[] pk=Listing.key(payer),program=Listing.key("ComputeBudget111111111111111111111111111111");
            ByteArrayOutputStream tx=new ByteArrayOutputStream();tx.write(1);tx.write(new byte[64]);
            tx.write(new byte[]{1,0,1,2});tx.write(pk);tx.write(program);tx.write(Listing.key(hash));
            tx.write(new byte[]{1,1,0,5,2,0x20,0x4e,0,0});
            JSONObject params=new JSONObject().put("transaction",Listing.b64(tx.toByteArray())).put("fee_token",Chain.NEIRO).put("signer_key",payer);
            JSONObject req=new JSONObject().put("jsonrpc","2.0").put("id",1).put("method","estimateTransactionFee").put("params",params);
            JSONObject res=Rpc.forward(req,token,25000);
            if(res.has("error")){String reason=res.getJSONObject("error").optString("message").toLowerCase(java.util.Locale.ROOT);
                if(reason.contains("accountnotfound")||reason.contains("insufficient")||reason.contains("no record of a prior credit"))throw new IOException("Mainnet simulation needs a funded fee payer.");
                if(reason.contains("rate limit")||reason.contains("429"))throw new IOException("Pricing or RPC rate limit. Retry shortly.");
                throw new IOException("Kora could not price the sample. Check funding, pricing and RPC.");}
            JSONObject q=res.getJSONObject("result");if(!payer.equals(q.getString("signer_pubkey")))throw new IOException("Fee payer changed");
            value="Sample quote · "+new BigDecimal(q.getString("fee_in_token")).movePointLeft(6).stripTrailingZeros().toPlainString()+" NEIRO · "+q.getLong("fee_in_lamports")+" lamports. No transaction sent.";
        }catch(Exception e){value="Quote unavailable · "+(e instanceof IOException?e.getMessage():"check the node and retry");}
        final String result=value;ui.post(()->note(result));});
    }
    private void checkRpc(){
        if(verifying)return;verifying=true;note("Requesting a blockhash through Kora…");String token=secret;
        io.execute(()->{String result;try{result="Solana RPC verified · "+Rpc.call("getBlockhash",token,15000).getString("blockhash");}catch(Exception e){result="RPC check failed · "+e.getMessage();}
            final String v=result;ui.post(()->{verifying=false;note(v);});});
    }
    private final Runnable tick=new Runnable(){public void run(){
        if(!resumed)return;
        if(!polling){polling=true;String token=secret;long change=runChange;
            io.execute(()->{
                String version=null, file="";
                try{version=Rpc.call("getVersion",token,800).getString("version");}catch(Exception ignored){}
                try{file=new String(Files.readAllBytes(OperatorService.statusFile(MainActivity.this).toPath()),StandardCharsets.UTF_8);}catch(Exception ignored){}
                final String v=version,f=file;ui.post(()->{
                    polling=false;if(!resumed || change!=runChange)return;
                    boolean present=servicePresent();
                    if(!present){
                        stopRequested=false;
                        if(restartForSettings){restartForSettings=false;autoSetup=true;startNode();return;}
                    }
                    boolean stopping=present && (stopRequested || f.equals("Stopped") && !starting);
                    boolean runningService=present && !stopping && f.equals("Running");
                    boolean ok=runningService && v!=null;
                    boolean waiting=present && !stopping && (f.startsWith("Starting") || f.startsWith("Waiting"));
                    JSONObject info=operatorInfo();String url=info.optString("url"),member="",link="";
                    try{member=new String(Files.readAllBytes(new File(getFilesDir(),"membership-status").toPath()),StandardCharsets.UTF_8);link=new String(Files.readAllBytes(new File(getFilesDir(),"relay-status").toPath()),StandardCharsets.UTF_8);}catch(Exception ignored){}
                    boolean connected=ok && link.equals("Connected"),needsSol=member.startsWith("Fund SOL"),repair=member.startsWith("Set up NEIRO"),ready=member.startsWith("Ready to list")||repair,listed=member.startsWith("Listed");
                    SharedPreferences receipts=getSharedPreferences("listing-"+info.optString("payer"),MODE_PRIVATE);
                    boolean pending=receipts.contains("pending");
                    if(pending)refreshReceipt(info);
                    String last=receipts.getString("last","");
                    boolean joined=last.startsWith("Listing transaction finalized") && ready && System.currentTimeMillis()-receipts.getLong("finalizedAt",0)<30000;
                    receiptButton.setVisibility(pending||!last.isEmpty()?View.VISIBLE:View.GONE);
                    receiptButton.setText(pending?"View pending listing":"View listing receipt");
                    boolean showUrl=!url.isEmpty() && ((ok && listed) || url.equals(publishedUrl));
                    display(status,stopping?"Stopping…":!ok?(waiting?"Starting…":runningService?"Checking operator…":f.startsWith("Startup failed")?"Unable to start":showUrl?"Listed · Offline":"Stopped"):listed?(connected?"Running":link.equals("Reconnecting")?"Reconnecting…":"Connecting…"):pending?"Listing submitted":joined?"Listing finalized":needsSol?"Needs SOL":repair?"NEIRO account needed":ready?"Ready for setup":"Checking setup…");
                    String hint=stopping?"Disconnecting your operator.":!ok?(waiting?"Connecting to mainnet.":runningService?"Waiting for local Kora to respond.":f.startsWith("Startup failed")?f:showUrl?"Start to serve payments at your existing URL.":"Start to bring your operator online."):listed?(connected?"Online and accepting eligible payments.":"Connecting your listed operator URL."):pending?"Check your transaction receipt for confirmation.":joined?"Checking the public operator before accepting payments.":needsSol?member.replace("Fund SOL · ","") :repair?"Create the account that receives your NEIRO fees.":ready?"Review the rent refund and network fee before joining.":"Verifying your listing on mainnet.";
                    display(details,hint);
                    display(relayInfo,showUrl?url:publishedUrl==null&&!url.isEmpty()?"Checking mainnet listing…":"Available after your mainnet listing is finalized");
                    copyUrlButton.setVisibility(showUrl?View.VISIBLE:View.GONE);
                    display(identity,info.has("payer")?info.optString("payer")+"\n"+info.optString("storage"):"Start to create your operator wallet.");
                    walletAvailability(!info.optString("payer").isEmpty());
                    if(info.has("payer")&&android.os.SystemClock.elapsedRealtime()>=nextBalance)readBalance(false);
                    setupButton.setText(needsSol?"Fund SOL":repair?"Set up NEIRO account":"Finish setup");
                    setupButton.setOnClickListener(view->{if(needsSol)openMoney(true);else openListing(false);});
                    setupButton.setVisibility(ok&&!pending&&!joined&&(needsSol||ready)?View.VISIBLE:View.GONE);
                    if(resumed && ok && ready && !pending && !joined && autoSetup && !isFinishing()){
                        autoSetup=false;ui.post(()->{if(resumed && change==runChange && !stopRequested)openListing(false);});
                    }
                    wasRunning=ok;
                    boolean active=runningService||waiting||stopping;
                    stop.setVisibility(active?View.VISIBLE:View.GONE);start.setVisibility(active?View.GONE:View.VISIBLE);
                    if(ok)starting=false;else if(starting && !f.startsWith("Startup failed"))display(status,"Starting…");start.setEnabled(!active&&!starting);stop.setEnabled(active&&!stopping);probe.setEnabled(ok);
                });
            });
        }ui.postDelayed(this,1500);
    }};
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putInt("tab",layout.tab);b.putBoolean("stopRequested",stopRequested);b.putBoolean("restartForSettings",restartForSettings);}
    @Override public void onResume(){super.onResume();resumed=true;refreshSoon();ui.post(tick);}
    @Override public void onPause(){super.onPause();resumed=false;ui.removeCallbacks(tick);}
    @Override public void onDestroy(){super.onDestroy();io.shutdown();}
}
