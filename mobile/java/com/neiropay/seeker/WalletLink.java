package com.neiropay.seeker;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.*;
import android.net.Uri;
import com.solana.mobilewalletadapter.clientlib.scenario.*;
import com.solana.mobilewalletadapter.clientlib.protocol.MobileWalletAdapterClient;
import java.util.concurrent.TimeUnit;

final class WalletLink {
    static final Uri BASE=Uri.parse("https://connect.solanamobile.com");
    static final String PATH="/v1/associate/local";
    static String wallet(Activity a){
        PackageManager pm=a.getPackageManager();
        Intent appLink=new Intent(Intent.ACTION_VIEW, BASE.buildUpon().path(PATH).build()).addCategory(Intent.CATEGORY_BROWSABLE);
        ResolveInfo target=pm.resolveActivity(appLink,PackageManager.MATCH_DEFAULT_ONLY);
        if (target==null) return null;
        String name=target.activityInfo.packageName;
        Intent mwa=new Intent(Intent.ACTION_VIEW,Uri.parse("solana-wallet:"+PATH)).addCategory(Intent.CATEGORY_BROWSABLE);
        for(ResolveInfo info:pm.queryIntentActivities(mwa,PackageManager.MATCH_DEFAULT_ONLY))
            if(name.equals(info.activityInfo.packageName)) return name;
        return null;
    }
    interface Answer {void finish(byte[] key,String message);}
    static void connect(Activity a,Answer answer){associate(a,null,null,null,answer);}
    interface BeforeSend {void save() throws Exception;}
    static String temporaryAuth="";
    static void sendFunding(Activity a,byte[] account,byte[] wire,BeforeSend journal,Answer answer){associate(a,account,wire,journal,answer);}
    private static void associate(Activity a,byte[] expected,byte[] wire,BeforeSend journal,Answer answer){
        String pkg=wallet(a);
        if(pkg==null){answer.finish(null,"Seeker Wallet could not be resolved. Open Seed Vault Wallet and complete setup on the phone.");return;}
        LocalAssociationScenario sc=new LocalAssociationScenario(90000);
        try {
            a.startActivityForResult(LocalAssociationIntentCreator.createAssociationIntent(BASE,sc.getPort(),sc.getSession()).setPackage(pkg),7);
        } catch(Exception e){sc.close();answer.finish(null,"Could not open Seeker Wallet.");return;}
        new Thread(()->{
            byte[] key=null; String note;
            try{
                MobileWalletAdapterClient client=sc.start().get(30,TimeUnit.SECONDS);
                String previous=expected==null?"":temporaryAuth;
                MobileWalletAdapterClient.AuthorizationResult auth;
                if(previous.isEmpty())auth=client.authorize(Uri.parse("https://neiropay.com"),null,"NPN Kora","mainnet-beta").get(90,TimeUnit.SECONDS);
                else{
                    try{auth=client.reauthorize(Uri.parse("https://neiropay.com"),null,"NPN Kora",previous).get(90,TimeUnit.SECONDS);}
                    catch(java.util.concurrent.ExecutionException expired){auth=client.authorize(Uri.parse("https://neiropay.com"),null,"NPN Kora","mainnet-beta").get(90,TimeUnit.SECONDS);}
                }
                temporaryAuth=auth.authToken!=null?auth.authToken:"";
                key=auth.publicKey;
                if(key==null||key.length!=32) throw new IllegalStateException();
                if(wire!=null){
                    if(!java.util.Arrays.equals(expected,key))throw new SecurityException("Select the connected wallet account.");
                    journal.save();
                    byte[][] replies=client.signAndSendTransactions(new byte[][]{wire},null,"confirmed",false,null,null).get(90,TimeUnit.SECONDS).signatures;
                    if(replies.length!=1||replies[0].length!=64)throw new SecurityException("Wallet returned an unexpected response.");
                    key=replies[0];note="Wallet approved funding";
                }else{note="Wallet connected";}
            } catch(Exception e){key=null;note=wire==null?"Wallet connection was cancelled or unavailable.":"Wallet approval closed or unavailable. Check your transfer status.";}
            finally {try {sc.close().get(3,TimeUnit.SECONDS);}catch(Exception ignored){}}
            final byte[] result=key;final String text=note;a.runOnUiThread(()->answer.finish(result,text));
        },"wallet-connect").start();
    }
}
