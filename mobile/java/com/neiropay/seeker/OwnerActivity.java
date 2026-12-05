package com.neiropay.seeker;

import android.app.*;
import android.content.*;
import android.hardware.biometrics.*;
import android.os.*;
import android.view.WindowManager;
import android.widget.*;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.io.File;
import java.util.concurrent.*;
import org.json.*;

/** Builds a single, owner-reviewed transfer. This activity has no exported entry point. */
public class OwnerActivity extends androidx.appcompat.app.AppCompatActivity {
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private LinearLayout form,footer;
    private TextView walletRoute;
    private com.google.android.material.textfield.TextInputLayout amountField;
    private ChoiceRow assetChoice;
    private boolean depositOnly;
    private EditText amount;
    private TextView status;
    private TextView available;
    private Button max;
    private RadioGroup assets;
    private boolean token;
    private TransferQuote shown;
    private long unquotedNeiro=-1;
    private int generation;
    private String source(){return fund?connected:payer;}
    private String dest(){return fund?payer:connected;}
    private String unit(){return token?"NEIRO":"SOL";}
    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private String shortKey(String value){return value.substring(0,6)+"…"+value.substring(value.length()-6);}
    private Button review,check,retry;
    private String rpc,genesis,payer;
    private SharedPreferences history;
    private boolean busy,fund;
    private String connected;
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        fund=getIntent().getBooleanExtra("fund",false);token=getIntent().getBooleanExtra("neiro",false);connected="";depositOnly=getIntent().getBooleanExtra("depositOnly",false);
        if(b!=null){connected=b.getString("source","");token=b.getBoolean("token",false);}
        String pendingSource=getSharedPreferences("settings",0).getString("pendingFundingSource","");
        if(fund && !pendingSource.isEmpty() && getSharedPreferences("fund-history-"+pendingSource+OperatorKey.MAINNET,0).contains("pending"))connected=pendingSource;
        if(!connected.isEmpty())getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        String titleText=depositOnly?"Deposit address":fund?"Fund wallet":"Withdraw";
        form=new LinearLayout(this);form.setOrientation(1);form.setPadding(dp(20),dp(10),dp(20),dp(18));form.setFocusableInTouchMode(true);form.requestFocus();
        footer=new LinearLayout(this);footer.setOrientation(1);footer.setPadding(dp(20),dp(8),dp(20),dp(8));
        WalletScreen.attach(this,titleText,form,footer);
        status=label("");
        try{
            JSONObject info=new JSONObject(new String(Files.readAllBytes(new File(getFilesDir(),"operator-info.json").toPath()),java.nio.charset.StandardCharsets.UTF_8));
            payer=info.getString("payer");genesis=info.getString("genesis");
            if(!OperatorKey.MAINNET.equals(genesis))throw new Exception();
            rpc=SettingsVault.load(getSharedPreferences("settings",MODE_PRIVATE)).getString("rpc");
        }catch(Exception e){status.setText("Start the operator with the intended RPC first.");return;}
        if(depositOnly){depositPage();return;}
        setHistory();

        assetChoice=new ChoiceRow(this,new String[]{"SOL","NEIRO"},token?1:0,index->{
            if(busy)return;token=index==1;assetChoice.select(index);amountField.setSuffixText(unit());amount.setText("");refresh();
        });
        form.addView(assetChoice.getView());
        amountField=new com.google.android.material.textfield.TextInputLayout(this,null,com.google.android.material.R.attr.textInputOutlinedStyle);
        amountField.setHint("Amount");amountField.setExpandedHintEnabled(false);amountField.setPlaceholderText("0.00");amountField.setSuffixText(unit());
        LinearLayout.LayoutParams fieldSize=new LinearLayout.LayoutParams(-1,-2);fieldSize.topMargin=dp(12);form.addView(amountField,fieldSize);
        amount=new com.google.android.material.textfield.TextInputEditText(amountField.getContext());amount.setSingleLine(true);amount.setInputType(8194);
        amount.setTextSize(28);amount.setMinHeight(dp(64));amount.setContentDescription("Transfer amount");amountField.addView(amount);
        amount.setText(b!=null?b.getString("amount",""):getIntent().getStringExtra("amount"));
        available=label("");max=button("Use max",()->{if(shown!=null)amount.setText(TransferQuote.units(shown.maximum(),token?6:9));else if(token && unquotedNeiro>0)amount.setText(TransferQuote.units(unquotedNeiro,6));});
        walletRoute=label("");route();
        if(fund)button("Show deposit address",()->{if(!busy)startActivityForResult(new Intent(this,OwnerActivity.class).putExtra("fund",true).putExtra("depositOnly",true),42);});
        if(!connected.isEmpty())button("Change wallet",()->chooseAccount(false));
        form.removeView(status);form.addView(status);
        check=button("Check transfer status",()->reconcile(false));retry=button("Resend original transfer",()->reconcile(true));
        review=button(fund?"Confirm funding":"Confirm withdrawal",this::review);
        form.removeView(review);footer.addView(review,new LinearLayout.LayoutParams(-1,dp(54)));
        amount.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence t,int a,int c,int f){}
            public void onTextChanged(CharSequence t,int a,int b,int c){amountField.setError(null);if(t.length()>0)getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);validateInput();}
            public void afterTextChanged(android.text.Editable t){}
        });
        refresh();
    }
    private void setHistory(){history=getSharedPreferences((fund?"fund-history-"+connected:"owner-history-")+genesis,0);}
    private void route(){
        String chosen=connected.isEmpty()?"Choose in your wallet":shortKey(connected);
        walletRoute.setText(fund?"To operator wallet   "+shortKey(payer)+"\nFrom   "+chosen:"From operator wallet   "+shortKey(payer)+"\nTo   "+chosen);
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);if(request==42 && result==RESULT_OK){setResult(RESULT_OK);finish();}
    }
    @Override public void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);state.putString("source",connected);state.putBoolean("token",token);
        if(amount!=null)state.putString("amount",amount.getText().toString());
    }
    private android.graphics.drawable.GradientDrawable round(int color,int radius){
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();bg.setColor(color);bg.setCornerRadius(dp(radius));return bg;
    }
    private void chooseAccount(boolean continueTransfer){
        if(busy || history.contains("pending"))return;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);busy=true;validateInput();status.setText(fund?"Choose the wallet to fund from.":"Choose the receiving account in your wallet.");
        WalletLink.connect(this,(key,msg)->{if(isDestroyed())return;busy=false;
            if(key==null){validateInput();status.setText(msg);return;}
            String address=MainActivity.base58(key);if(address.equals(payer)){validateInput();status.setText("Choose a wallet other than this operator.");return;}
            connected=address;setHistory();route();if(continueTransfer)prepareReview();else refresh();
        });
    }
    private void depositPage(){
        status.setText("Send SOL to this operator to get started.");

        try{
            com.google.zxing.common.BitMatrix qr=new com.google.zxing.qrcode.QRCodeWriter().encode(payer,com.google.zxing.BarcodeFormat.QR_CODE,320,320);
            int[] pixels=new int[320*320];
            for(int y=0;y<320;y++)for(int x=0;x<320;x++)pixels[y*320+x]=qr.get(x,y)?OperatorLayout.INK:OperatorLayout.WHITE;
            android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(pixels,320,320,android.graphics.Bitmap.Config.ARGB_8888);
            ImageView image=new ImageView(this);image.setImageBitmap(bitmap);image.setContentDescription("Operator deposit address QR code");
            LinearLayout.LayoutParams dimensions=new LinearLayout.LayoutParams(dp(160),dp(160));dimensions.gravity=android.view.Gravity.CENTER_HORIZONTAL;form.addView(image,dimensions);
        }catch(Exception ignored){}
        TextView address=label(payer);address.setTypeface(android.graphics.Typeface.MONOSPACE);address.setTextSize(14);address.setPadding(dp(12),dp(10),dp(12),dp(10));address.setBackground(round(OperatorLayout.PAPER,12));
        depositBalance=label("Checking operator balance…");
        Button copy=button("Copy deposit address",this::copyDeposit);
        copy.setOnClickListener(v->{copyDeposit();copy.setText("Address copied ✓");});

        String prior=getSharedPreferences("settings",0).getString("pendingFundingSource","");
        if(!prior.isEmpty()&&getSharedPreferences("fund-history-"+prior+genesis,0).contains("pending"))
            button("Check latest deposit",this::finish);
    }
    private void copyDeposit(){
        getSystemService(android.content.ClipboardManager.class).setPrimaryClip(android.content.ClipData.newPlainText("NPN Kora deposit address",payer));status.setText("Operator address copied.");
    }
    private final Handler updates=new Handler(Looper.getMainLooper());
    private boolean foreground,pollingDeposit;
    private long firstBalance=-1, nextDepositCheck=0;
    private TextView depositBalance;
    private void watchDeposit(){
        if(pollingDeposit || android.os.SystemClock.elapsedRealtime()<nextDepositCheck)return;
        pollingDeposit=true;nextDepositCheck=android.os.SystemClock.elapsedRealtime()+10000;
        io.execute(()->{
            try{
                Chain.checkMainnet(rpc);
                long sol=((JSONObject)Chain.call(rpc,"getBalance",new JSONArray().put(payer).put(new JSONObject().put("commitment","confirmed")))).getLong("value");
                runOnUiThread(()->{
                    if(isDestroyed())return;depositBalance.setText("Operator balance    "+TransferQuote.units(sol,9)+" SOL");
                    if(firstBalance>=0 && sol>firstBalance && foreground){setResult(RESULT_OK);finish();}firstBalance=sol;
                });
            }catch(Exception e){runOnUiThread(()->{if(!isDestroyed())depositBalance.setText("Waiting for mainnet balance…");});}
            finally{runOnUiThread(()->pollingDeposit=false);}
        });
    }
    private final Runnable monitor=new Runnable(){public void run(){
        if(!foreground)return;
        if(depositBalance!=null)watchDeposit();
        if(!busy && history!=null && history.contains("pending"))reconcile(false);
        updates.postDelayed(this,4500);
    }};
    @Override public void onResume(){super.onResume();foreground=true;updates.postDelayed(monitor,1000);}
    @Override public void onPause(){foreground=false;updates.removeCallbacks(monitor);super.onPause();}
    private void showRecovery(){
        int visibility=history.contains("pending")?android.view.View.VISIBLE:android.view.View.GONE;
        check.setVisibility(visibility);retry.setVisibility(fund && !legacyReceipt()?android.view.View.GONE:visibility);
    }
    private boolean legacyReceipt(){try{return new JSONObject(history.getString("pending","{}")).has("wire");}catch(Exception e){return false;}}
    private TextView label(String t){TextView v=new TextView(this);v.setTextColor(OperatorLayout.INK);v.setTextSize(15);v.setText(t);v.setTextIsSelectable(true);v.setPadding(0,dp(5),0,dp(5));form.addView(v);return v;}
    private Button button(String t,Runnable r){
        boolean primary=t.startsWith("Confirm")||t.equals("Copy deposit address");
        int style=primary?com.google.android.material.R.attr.materialButtonStyle:com.google.android.material.R.attr.materialButtonOutlinedStyle;
        com.google.android.material.button.MaterialButton v=new com.google.android.material.button.MaterialButton(this,null,style);
        v.setIconGravity(com.google.android.material.button.MaterialButton.ICON_GRAVITY_TEXT_START);
        if(t.equals("Show deposit address"))v.setIconResource(R.drawable.ms_qr_code);
        if(t.equals("Copy deposit address"))v.setIconResource(R.drawable.ms_content_copy);
        v.setText(t);v.setAllCaps(false);v.setMinHeight(dp(48));v.setOnClickListener(w->r.run());
        LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(-1,-2);size.topMargin=dp(6);form.addView(v,size);return v;
    }
    private long rawAmount(){try{return new BigDecimal(amount.getText().toString().trim()).movePointRight(token?6:9).longValueExact();}catch(Exception e){return -1;}}
    private void validateInput(){
        if(review==null)return;showRecovery();boolean pending=history.contains("pending");
        review.setEnabled(!busy && !pending);amount.setEnabled(!busy&&!pending);
        assetChoice.enable(!busy&&!pending);
        max.setVisibility(!busy&&!pending&&((shown!=null && shown.maximum()>0)||(!fund && token && unquotedNeiro>0))?android.view.View.VISIBLE:android.view.View.GONE);
        if(pending)status.setText("Waiting for your previous transfer.");
    }
    private long operatorSol()throws Exception{
        Chain.checkMainnet(rpc);return ((JSONObject)Chain.call(rpc,"getBalance",new JSONArray().put(payer))).getLong("value");
    }
    private void refresh(){
        final int request=++generation;final boolean selected=token;shown=null;unquotedNeiro=-1;validateInput();status.setText("");
        if(connected.isEmpty()&&fund){available.setText("Your wallet will show the transfer for approval.");return;}
        available.setText("Checking balance…");
        io.execute(()->{try{
            if(connected.isEmpty()){
                long sol=operatorSol();long neiro=selected?TransferQuote.operatorNeiro(rpc,payer):0;
                runOnUiThread(()->{if(!isDestroyed()&&request==generation){
                    unquotedNeiro=selected?neiro:-1;
                    available.setText(selected?"Available    "+TransferQuote.units(neiro,6)+" NEIRO\nAvailable for fees    "+TransferQuote.units(sol,9)+" SOL":"Available    "+TransferQuote.units(sol,9)+" SOL");
                    validateInput();
                    if(sol==0)status.setText("Fund the operator with SOL before withdrawing.");
                }});return;
            }
            TransferQuote q=TransferQuote.load(rpc,source(),dest(),1,selected);runOnUiThread(()->{
                if(isDestroyed()||generation!=request)return;showQuote(q);validateInput();if(q.maximum()==0)status.setText(q.problem(1));
            });
        }catch(Exception e){runOnUiThread(()->{if(!isDestroyed()&&generation==request)available.setText("Balance unavailable. Confirm to retry.");});}});
    }
    private void showQuote(TransferQuote q){
        shown=q;available.setText("Available    "+TransferQuote.units(token?q.neiro:q.maximum(),token?6:9)+" "+unit()+
            "\nNetwork fee    "+TransferQuote.units(q.fee,9)+" SOL"+(q.rent>0?"   ·   Account rent "+TransferQuote.units(q.rent,9)+" SOL":""));
    }
    private void review(){
        if(busy||history.contains("pending"))return;
        if(rawAmount()<=0){amountField.setError("Enter a positive "+unit()+" amount");amount.requestFocus();
            getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(amount,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);return;}
        ++generation;getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(amount.getWindowToken(),0);
        if(!connected.isEmpty()){prepareReview();return;}
        if(fund){chooseAccount(true);return;}
        busy=true;validateInput();status.setText("Checking operator funds…");io.execute(()->{try{
            long sol=operatorSol();long neiro=token?TransferQuote.operatorNeiro(rpc,payer):0;
            runOnUiThread(()->{if(isDestroyed())return;busy=false;validateInput();
                if(token && rawAmount()>neiro){amountField.setError("Amount exceeds your available NEIRO.");return;}
                if(sol==0 || (!token && sol<=rawAmount())){status.setText("Insufficient operator SOL for this amount and the network fee.");return;}
                chooseAccount(true);});
        }catch(Exception e){runOnUiThread(()->{if(!isDestroyed()){busy=false;validateInput();status.setText("Unable to verify funds. Tap Confirm to retry.");}});}});
    }
    private void prepareReview(){
        final long raw=rawAmount();final boolean selected=token;busy=true;validateInput();status.setText("Checking amount and network fee…");
        io.execute(()->{try{
            TransferQuote q=TransferQuote.load(rpc,source(),dest(),raw,selected);
            runOnUiThread(()->{
                if(isDestroyed())return;busy=false;showQuote(q);validateInput();String problem=q.problem(raw);
                if(!problem.isEmpty()){status.setText(problem);return;}
                String summary=TransferQuote.units(raw,selected?6:9)+" "+unit()+" to "+(fund?"your operator":"your receiving wallet")+"\n"+dest()+
                    "\n\nNetwork fee   "+TransferQuote.units(q.fee,9)+" SOL"+(q.rent>0?"\nToken account rent   "+TransferQuote.units(q.rent,9)+" SOL":"");
                status.setText("");
                if(fund && q.rent==0){requestWallet(q,raw);return;}
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle(fund?"Confirm token account rent":"Confirm withdrawal").setMessage(summary).setNegativeButton("Cancel",null)
                    .setPositiveButton(fund?"Approve in wallet":"Approve on phone",(d,w)->{
                        if(fund)requestWallet(q,raw);else authorize(q.wire,q.expiry,raw,q);
                    }).show();
            });
        }catch(Exception e){runOnUiThread(()->{if(!isDestroyed()){busy=false;shown=null;validateInput();status.setText("Unable to verify the transfer. Tap Confirm to retry.");}});}});
    }
    private void verifyBeforeSigning(long raw,TransferQuote approved)throws Exception{
        TransferQuote fresh=TransferQuote.load(rpc,source(),dest(),raw,approved.token);
        String problem=fresh.problem(raw);
        if(!problem.isEmpty())throw new IllegalStateException(problem);
        if(fresh.fee>approved.fee || fresh.rent>approved.rent)throw new IllegalStateException("The fee or rent changed. Review again.");
    }
    private void requestWallet(TransferQuote q,long raw){
        busy=true;validateInput();status.setText("Approve the "+unit()+" deposit in Seeker Wallet.");
        final JSONObject intent=new JSONObject();
        WalletLink.sendFunding(this,Listing.key(connected),q.wire,()->{
            getSharedPreferences("settings",0).edit().putString("pendingFundingSource",connected).commit();
            intent.put("draft",Listing.b64(q.wire)).put("expiry",q.expiry).put("slot",q.slot);
            synchronized(OwnerActivity.class){
                if(history.contains("pending")||!history.edit().putString("pending",intent.toString()).commit())throw new Exception("Check your previous transfer");
            }
        },(sig,message)->{
            if(sig!=null){
                try{
                    byte[] spki=java.util.Arrays.copyOf(android.util.Base64.decode("MCowBQYDK2VwAyEA",0),44);
                    System.arraycopy(Listing.key(connected),0,spki,12,32);
                    java.security.Signature verify=java.security.Signature.getInstance("Ed25519");
                    verify.initVerify(java.security.KeyFactory.getInstance("Ed25519").generatePublic(new java.security.spec.X509EncodedKeySpec(spki)));
                    verify.update(q.wire,65,q.wire.length-65);
                    if(verify.verify(sig)){
                        synchronized(OwnerActivity.class){String before=intent.toString();
                            if(before.equals(history.getString("pending","")))history.edit().putString("pending",intent.put("signature",MainActivity.base58(sig)).toString()).commit();
                        }
                    }
                }catch(Exception ignored){} // Recover from the exact unsigned message if the wallet reply is unavailable.
            }
            if(isDestroyed())return;busy=false;validateInput();status.setText(history.contains("pending")?"Waiting for mainnet confirmation…":message);
            if(history.contains("pending"))reconcile(false);
        });
    }
    private String locateDeposit(JSONObject p)throws Exception{
        byte[] reviewed=android.util.Base64.decode(p.getString("draft"),0);
        String before="";
        for(int page=0;page<20;page++){
            JSONObject cfg=new JSONObject().put("limit",50).put("commitment","finalized");
            if(!before.isEmpty())cfg.put("before",before);
            JSONArray rows=(JSONArray)Chain.call(rpc,"getSignaturesForAddress",new JSONArray().put(payer).put(cfg));
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.getJSONObject(i);
                if(row.getLong("slot")<p.getLong("slot"))return "";
                before=row.getString("signature");
                JSONObject opts=new JSONObject().put("encoding","base64").put("commitment","finalized").put("maxSupportedTransactionVersion",0);
                Object found=Chain.call(rpc,"getTransaction",new JSONArray().put(before).put(opts));
                if(!(found instanceof JSONObject))throw new java.io.IOException("Wallet history unavailable");
                byte[] actual=android.util.Base64.decode(((JSONObject)found).getJSONArray("transaction").getString(0),0);
                if(actual.length==reviewed.length && actual[0]==1 && java.util.Arrays.equals(actual,65,actual.length,reviewed,65,reviewed.length))return before;
            }
            if(rows.length()<50)return "";
        }throw new java.io.IOException("Unable to verify wallet history");
    }
    private void authorize(byte[] draft,long expiry,long raw,TransferQuote approved){
        busy=true;validateInput();
        int types=BiometricManager.Authenticators.BIOMETRIC_STRONG|BiometricManager.Authenticators.DEVICE_CREDENTIAL;
        CancellationSignal cancel=new CancellationSignal();
        new BiometricPrompt.Builder(this).setTitle("Approve operator withdrawal").setAllowedAuthenticators(types).build()
            .authenticate(cancel,getMainExecutor(),new BiometricPrompt.AuthenticationCallback(){
                @Override public void onAuthenticationError(int code,CharSequence message){busy=false;validateInput();status.setText(message);}
                @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result){busy=false;execute(()->{
                    if(history.contains("pending"))throw new Exception("Check the previous withdrawal first.");
                    verifyBeforeSigning(raw,approved);
                    OperatorKey key=new OperatorKey(genesis);
                    if(!MainActivity.base58(key.address).equals(payer))throw new Exception("Operator key changed");
                    byte[] sig=key.sign(java.util.Arrays.copyOfRange(draft,65,draft.length));
                    byte[] wire=draft.clone();System.arraycopy(sig,0,wire,1,64);
                    JSONObject pending=new JSONObject().put("signature",MainActivity.base58(sig)).put("wire",Listing.b64(wire)).put("expiry",expiry);
                    synchronized(OwnerActivity.class){
                        if(history.contains("pending")||!history.edit().putString("pending",pending.toString()).commit())throw new Exception("Check your previous transfer first");
                    }
                    broadcast(pending);return "Submitted. Check transfer status for confirmation.";
                });}
            });
    }
    private void checkCluster()throws Exception{
        Chain.checkMainnet(rpc);
    }
    private void broadcast(JSONObject p)throws Exception{
        Object sig=Chain.call(rpc,"sendTransaction",new JSONArray().put(p.getString("wire")).put(new JSONObject().put("encoding","base64").put("skipPreflight",false).put("preflightCommitment","confirmed")));
        if(!sig.equals(p.getString("signature")))throw new Exception("Submission uncertain. Check the saved signature.");
    }
    private void reconcile(boolean retry){
        execute(()->{
            String saved=history.getString("pending",null);
            if(saved==null)return history.getString("last","No withdrawal pending.");
            checkCluster();
            JSONObject p=new JSONObject(saved);String sig=p.optString("signature");
            if(sig.isEmpty() && p.has("draft")){
                long height=((Number)Chain.call(rpc,"getBlockHeight",new JSONArray().put(new JSONObject().put("commitment","finalized")))).longValue();
                sig=locateDeposit(p);
                if(sig.isEmpty()){
                    if(height<=p.getLong("expiry"))return "Waiting for wallet confirmation…";
                    history.edit().remove("pending").commit();return "Deposit expired. No matching transfer was found.";
                }
                p.put("signature",sig);history.edit().putString("pending",p.toString()).commit();
            }
            JSONObject config=new JSONObject().put("searchTransactionHistory",true);
            JSONArray args=new JSONArray().put(new JSONArray().put(sig)).put(config);
            JSONObject record=((JSONObject)Chain.call(rpc,"getSignatureStatuses",args)).getJSONArray("value").optJSONObject(0);
            String outcome;
            if(record!=null){
                String state=record.optString("confirmationStatus");
                if(!state.equals("finalized"))return "Awaiting confirmation · "+sig;
                outcome=record.isNull("err")?"Confirmed":"Failed on chain";
            }else{
                long height=((Number)Chain.call(rpc,"getBlockHeight",new JSONArray().put(new JSONObject().put("commitment","finalized")))).longValue();
                if(height<=p.getLong("expiry")){if(retry && p.has("wire"))broadcast(p);return "Awaiting confirmation · "+sig;}
                // Recheck history after observing finalized expiry.
                if(((JSONObject)Chain.call(rpc,"getSignatureStatuses",args)).getJSONArray("value").optJSONObject(0)!=null)return "Check confirmation again · "+sig;
                outcome="Expired with no transaction found by this RPC";
            }
            String text=outcome+" · "+sig;
            if(!history.edit().remove("pending").putString("last",text).commit())throw new Exception("Unable to save status");
            return text;
        });
    }
    private void execute(Callable<String> action){if(busy)return;busy=true;review.setEnabled(false);status.setText("Checking the operator account…");
        io.execute(()->{String value;try{value=action.call();}catch(Exception e){value="Transfer status · "+(e instanceof java.io.IOException?"RPC unavailable; check the saved transfer status.":e.getMessage());}final String result=value;
            runOnUiThread(()->{if(isDestroyed())return;busy=false;validateInput();status.setText(result);showRecovery();if((fund || getIntent().getBooleanExtra("neiro",false)) && result.startsWith("Confirmed · ")){setResult(RESULT_OK);finish();}else if(!history.contains("pending") && (result.startsWith("Confirmed")||result.startsWith("Failed")||result.startsWith("Expired")))refresh();});});}
    @Override protected void onDestroy(){if(isFinishing())WalletLink.temporaryAuth="";io.shutdown();super.onDestroy();}
}
