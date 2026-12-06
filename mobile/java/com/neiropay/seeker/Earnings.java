package com.neiropay.seeker;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import org.json.*;
import java.math.BigInteger;
import java.math.BigDecimal;

/** Only the Kora transaction signer writes receipts. Owner actions use a separate signing path. */
final class Earnings extends SQLiteOpenHelper {
    private static final int MAX_ATTEMPTS = 24;
    private static Earnings instance;
    static synchronized Earnings get(Context context) {
        if (instance == null) instance = new Earnings(context.getApplicationContext());
        return instance;
    }
    private Earnings(Context c) { super(c, "operator-earnings.db", null, 1); setWriteAheadLoggingEnabled(true); }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE receipts (signature TEXT PRIMARY KEY, payer TEXT NOT NULL, recipient TEXT NOT NULL, next_check INTEGER NOT NULL DEFAULT 0, attempts INTEGER NOT NULL DEFAULT 0, settled INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX pending ON receipts(payer,settled,next_check)");
        db.execSQL("CREATE TABLE totals (payer TEXT PRIMARY KEY, amount TEXT NOT NULL)");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int before, int after) { throw new IllegalStateException("Unknown earnings schema"); }
    void record(String payer, String recipient, String sig) {
        getWritableDatabase().execSQL("INSERT OR IGNORE INTO receipts(signature,payer,recipient) VALUES(?,?,?)", new Object[]{sig, payer, recipient});
    }
    private BigInteger total(SQLiteDatabase db, String payer) {
        try (Cursor c = db.rawQuery("SELECT amount FROM totals WHERE payer=?", new String[]{payer})) {
            return c.moveToFirst() ? new BigInteger(c.getString(0)) : BigInteger.ZERO;
        }
    }
    String display(String payer) { return new BigDecimal(total(getReadableDatabase(), payer), 6).stripTrailingZeros().toPlainString(); }
    private static BigInteger tokenBalance(JSONArray balances, String recipient) throws Exception {
        BigInteger amount = BigInteger.ZERO;
        for (int i = 0; i < balances.length(); i++) {
            JSONObject row = balances.getJSONObject(i);
            if (Chain.NEIRO.equals(row.getString("mint")) && recipient.equals(row.getString("owner")))
                amount = amount.add(new BigInteger(row.getJSONObject("uiTokenAmount").getString("amount")));
        } return amount;
    }
    static BigInteger received(JSONObject tx, String signature, String payer, String recipient) throws Exception {
        JSONObject meta = tx.getJSONObject("meta"), wire = tx.getJSONObject("transaction");
        Listing.require(signature.equals(wire.getJSONArray("signatures").getString(0)), "Wrong transaction");
        Listing.require(payer.equals(wire.getJSONObject("message").getJSONArray("accountKeys").getString(0)), "Wrong fee payer");
        if (!meta.isNull("err")) return BigInteger.ZERO;
        return tokenBalance(meta.getJSONArray("postTokenBalances"), recipient)
            .subtract(tokenBalance(meta.getJSONArray("preTokenBalances"), recipient)).max(BigInteger.ZERO);
    }
    private void settle(String payer, String signature, BigInteger credit) {
        SQLiteDatabase db = getWritableDatabase(); db.beginTransaction();
        try {
            ContentValues done = new ContentValues(); done.put("settled", 1);
            if (db.update("receipts", done, "signature=? AND settled=0", new String[]{signature}) == 1) {
                BigInteger sum = total(db, payer).add(credit);
                db.execSQL("INSERT OR REPLACE INTO totals(payer,amount) VALUES(?,?)", new Object[]{payer, sum.toString()});
            } db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    void sync(String rpc, String payer) throws Exception {
        long now = System.currentTimeMillis(); SQLiteDatabase db = getWritableDatabase();
        JSONArray sigs = new JSONArray();
        java.util.List<String> recipients = new java.util.ArrayList<>();
        java.util.List<Integer> attempts = new java.util.ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT signature,recipient,attempts FROM receipts WHERE payer=? AND settled=0 AND next_check<=? ORDER BY next_check LIMIT 20", new String[]{payer, Long.toString(now)})) {
            while (c.moveToNext()) {
                sigs.put(c.getString(0));
                recipients.add(c.getString(1));
                attempts.add(c.getInt(2));
            }
        }
        if (sigs.length() == 0) return;
        Chain.checkMainnet(rpc);
        JSONArray statuses = ((JSONObject) Chain.call(rpc, "getSignatureStatuses", new JSONArray().put(sigs).put(new JSONObject().put("searchTransactionHistory", true)))).getJSONArray("value");
        for (int i = 0; i < sigs.length(); i++) {
            String signature = sigs.getString(i);
            int nextAttempt = attempts.get(i) + 1;
            try {
                db.execSQL("UPDATE receipts SET next_check=?+min(3600000,15000*(1<<min(attempts,8))),attempts=attempts+1 WHERE signature=?", new Object[]{now, signature});
                JSONObject status = statuses.optJSONObject(i);
                if (status == null || !"finalized".equals(status.optString("confirmationStatus"))) {
                    if (nextAttempt >= MAX_ATTEMPTS) settle(payer, signature, BigInteger.ZERO);
                    continue;
                }
                if (!status.isNull("err")) { settle(payer, signature, BigInteger.ZERO); continue; }
                Object tx = Chain.call(rpc, "getTransaction", new JSONArray().put(signature).put(new JSONObject().put("commitment", "finalized").put("encoding", "json").put("maxSupportedTransactionVersion", 0)));
                if (tx instanceof JSONObject) {
                    settle(payer, signature, received((JSONObject) tx, signature, payer, recipients.get(i)));
                } else if (nextAttempt >= MAX_ATTEMPTS) {
                    settle(payer, signature, BigInteger.ZERO);
                }
            } catch (Exception e) {
                if (nextAttempt >= MAX_ATTEMPTS) {
                    settle(payer, signature, BigInteger.ZERO);
                }
                android.util.Log.d("NpnEarnings", "Receipt sync deferred: " + e.getClass().getSimpleName());
            }
        }
    }
}
