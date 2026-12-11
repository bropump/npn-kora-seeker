package com.neiropay.seeker;

import android.content.Context;
import android.content.ContextWrapper;
import java.io.File;
import org.json.JSONObject;

/** Run on Android with a disposable directory as the sole argument. */
public class RelayOwnershipCheck {
    private static void ensure(boolean test) { if (!test) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        Context ctx = new ContextWrapper(null) { @Override public File getNoBackupFilesDir() { return dir; } };
        String origin = "https://npn-seeker.example.workers.dev";
        String account = "account-A";
        JSONObject pending = new JSONObject("{\"success\":true,\"result\":{\"accountId\":\"account-A\"}}");
        JSONObject confirmed = new JSONObject("{\"success\":false,\"errors\":[{\"code\":1008,\"message\":\"claim_already_claimed\"}]}");
        ensure(RelayOwnership.claimStatus(200,pending,account) == RelayOwnership.Status.PENDING);
        ensure(RelayOwnership.claimStatus(200,pending,"other") == RelayOwnership.Status.UNKNOWN);
        ensure(RelayOwnership.claimStatus(409,confirmed,account) == RelayOwnership.Status.CLAIMED);
        for (int http : new int[]{200,301,401,403,404,410,429,503}) {
            ensure(RelayOwnership.claimStatus(http,confirmed,account) == RelayOwnership.Status.UNKNOWN);
        }
        ensure(RelayOwnership.claimStatus(409,new JSONObject(),account) == RelayOwnership.Status.UNKNOWN);
        confirmed.getJSONArray("errors").getJSONObject(0).put("message","claim_expired");
        ensure(RelayOwnership.claimStatus(409,confirmed,account) == RelayOwnership.Status.UNKNOWN);
        JSONObject relay = new JSONObject().put("protocol","npn-relay/1").put("operator","wallet-A");
        ensure(RelayOwnership.servesWallet(200,relay,"wallet-A"));
        ensure(!RelayOwnership.servesWallet(200,relay,"wallet-B"));
        ensure(!RelayOwnership.servesWallet(503,relay,"wallet-A"));
        ensure(!RelayOwnership.servesWallet(200,relay.put("protocol","other"),"wallet-A"));
        JSONObject previous = new JSONObject().put(PhoneRelay.APPROVED,origin).put("relay",origin).put("pendingTunnel",origin)
            .put("rpc","https://example.invalid/custom-rpc").put("rpcChosen",true).put("peer","synthetic").put("margin","42");
        ensure(PhoneRelay.discardUnverified(ctx,previous));
        ensure(origin.equals(previous.optString(PhoneRelay.UNVERIFIED)));
        ensure(!PhoneRelay.allowed(ctx,previous, origin) && !previous.has("pendingTunnel"));
        ensure(Relay.DEFAULT_ORIGIN.equals(previous.getString("relay")));
        PhoneRelay.remember(ctx, origin);
        previous.put(PhoneRelay.APPROVED,origin).put("relay",origin).put("pendingTunnel",origin);
        ensure(PhoneRelay.allowed(ctx,previous,origin));
        JSONObject background = new JSONObject(previous.toString());
        PhoneRelay.remember(ctx,"");
        PhoneRelay.remove(previous);
        PhoneRelay.remove(previous);
        ensure(PhoneRelay.discardUnverified(ctx,background) && !PhoneRelay.allowed(ctx,background,origin));
        ensure(!previous.has(PhoneRelay.APPROVED) && !previous.has(PhoneRelay.UNVERIFIED) && !previous.has("pendingTunnel"));
        ensure(Relay.DEFAULT_ORIGIN.equals(previous.getString("relay")) && previous.getBoolean("sharedRoutes"));
        for (JSONObject s : new JSONObject[]{previous,background}) {
            ensure("https://example.invalid/custom-rpc".equals(s.getString("rpc")) && s.getBoolean("rpcChosen"));
            ensure("synthetic".equals(s.getString("peer")) && "42".equals(s.getString("margin")));
        }
        System.out.println("PASS: Cloudflare claim states and wallet binding, legacy migration, repeated removal, revoked restart, custom RPC and policy retention");
    }
}
