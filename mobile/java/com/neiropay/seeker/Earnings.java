package com.neiropay.seeker;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import org.json.*;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Only the Kora transaction signer writes receipts. Owner actions use a separate signing path. */
final class Earnings extends SQLiteOpenHelper {
    private static final int DATABASE_VERSION = 3;
    private static final int MAX_ATTEMPTS = 24;
    private static final int MAX_EVENTS_PER_PAYER = 2000;
    private static final int HISTORY_LIMIT = 150;
    private static final int PRUNE_EVERY = 50;
    private static Earnings instance;

    static final class EventRow {
        final long id, timestampMs, latencyMs, feeLamports;
        final String method, signature, feeNeiro, status, purpose;
        final boolean ok;
        final int errorCode;

        EventRow(long id, long timestampMs, long latencyMs, long feeLamports,
                 String method, String signature, String feeNeiro, String status,
                 boolean ok, int errorCode, String purpose) {
            this.id = id;
            this.timestampMs = timestampMs;
            this.latencyMs = latencyMs;
            this.feeLamports = feeLamports;
            this.method = method;
            this.signature = signature;
            this.feeNeiro = feeNeiro;
            this.status = status;
            this.purpose = purpose;
            this.ok = ok;
            this.errorCode = errorCode;
        }
    }

    static final class AnalyticsSnapshot {
        final int totalPayments, payments24h, totalQuotes, quotes24h, totalRequests24h, successRequests24h;
        final long avgLatencyMs;
        final int[] hourlyCounts;
        final int[] hourlyPayments;
        final List<EventRow> payments;
        final List<EventRow> events, quotes;

        AnalyticsSnapshot(int totalPayments, int payments24h, int totalQuotes, int quotes24h,
                          int totalRequests24h, int successRequests24h, long avgLatencyMs,
                          int[] hourlyCounts, int[] hourlyPayments,
                          List<EventRow> payments, List<EventRow> events, List<EventRow> quotes) {
            this.totalPayments = totalPayments;
            this.payments24h = payments24h;
            this.totalQuotes = totalQuotes;
            this.quotes24h = quotes24h;
            this.totalRequests24h = totalRequests24h;
            this.successRequests24h = successRequests24h;
            this.avgLatencyMs = avgLatencyMs;
            this.hourlyCounts = hourlyCounts;
            this.hourlyPayments = hourlyPayments;
            this.payments = payments;
            this.events = events;
            this.quotes = quotes;
        }
    }

    private final ExecutorService eventWriter = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "npn-analytics");
        t.setDaemon(true);
        return t;
    });
    private final AtomicInteger eventWrites = new AtomicInteger();

    static synchronized Earnings get(Context context) {
        if (instance == null) instance = new Earnings(context.getApplicationContext());
        return instance;
    }

    private Earnings(Context c) {
        super(c, "operator-earnings.db", null, DATABASE_VERSION);
        setWriteAheadLoggingEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE receipts (signature TEXT PRIMARY KEY, payer TEXT NOT NULL, recipient TEXT NOT NULL, next_check INTEGER NOT NULL DEFAULT 0, attempts INTEGER NOT NULL DEFAULT 0, settled INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL DEFAULT 0, earned TEXT NOT NULL DEFAULT '0', status TEXT NOT NULL DEFAULT 'pending')");
        db.execSQL("CREATE INDEX pending ON receipts(payer,settled,next_check)");
        db.execSQL("CREATE INDEX receipts_recent ON receipts(payer,created_at DESC)");
        db.execSQL("CREATE TABLE totals (payer TEXT PRIMARY KEY, amount TEXT NOT NULL)");
        db.execSQL("CREATE TABLE events (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, payer TEXT NOT NULL, method TEXT NOT NULL, ok INTEGER NOT NULL, latency_ms INTEGER NOT NULL, signature TEXT NOT NULL DEFAULT '', fee_neiro TEXT NOT NULL DEFAULT '', fee_lamports INTEGER NOT NULL DEFAULT 0, error_code INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX events_payer_ts ON events(payer,ts DESC)");
        addPurposeColumns(db);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE receipts ADD COLUMN created_at INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE receipts ADD COLUMN earned TEXT NOT NULL DEFAULT '0'");
            db.execSQL("ALTER TABLE receipts ADD COLUMN status TEXT NOT NULL DEFAULT 'pending'");
            db.execSQL("UPDATE receipts SET status='finalized' WHERE settled=1 AND status='pending'");
            db.execSQL("CREATE INDEX IF NOT EXISTS receipts_recent ON receipts(payer,created_at DESC)");
            db.execSQL("CREATE TABLE IF NOT EXISTS events (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, payer TEXT NOT NULL, method TEXT NOT NULL, ok INTEGER NOT NULL, latency_ms INTEGER NOT NULL, signature TEXT NOT NULL DEFAULT '', fee_neiro TEXT NOT NULL DEFAULT '', fee_lamports INTEGER NOT NULL DEFAULT 0, error_code INTEGER NOT NULL DEFAULT 0)");
            db.execSQL("CREATE INDEX IF NOT EXISTS events_payer_ts ON events(payer,ts DESC)");
        }
        if (oldVersion < 3) {
            addPurposeColumns(db);
            // Old requests have no transaction payload. Their customer/test origin is unknowable.
            db.execSQL("UPDATE events SET method='legacyEstimate' WHERE method='estimateTransactionFee'");
        }
    }

    private static void addPurposeColumns(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE events ADD COLUMN purpose TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE receipts ADD COLUMN purpose TEXT NOT NULL DEFAULT ''");
        db.execSQL("CREATE TABLE quote_totals(payer TEXT PRIMARY KEY, count INTEGER NOT NULL)");
        db.execSQL("CREATE TRIGGER count_quotes AFTER INSERT ON events WHEN NEW.method='estimateTransactionFee' AND NEW.ok=1 " +
            "BEGIN INSERT INTO quote_totals(payer,count) VALUES(NEW.payer,1) ON CONFLICT(payer) DO UPDATE SET count=count+1; END");
    }

    void record(String payer, String recipient, String sig) {
        getWritableDatabase().execSQL(
            "INSERT OR IGNORE INTO receipts(signature,payer,recipient,created_at,status) VALUES(?,?,?,?,'pending')",
            new Object[]{sig, payer, recipient, System.currentTimeMillis()});
    }

    void logEventAsync(String payer, String method, boolean ok, long latencyMs,
                       String signature, String feeNeiroRaw, long feeLamports, int errorCode, String purpose) {
        if (payer == null || payer.isEmpty() || method == null || method.isEmpty()) return;
        final long ts = System.currentTimeMillis();
        final long lat = Math.max(0L, latencyMs);
        final String sig = signature == null ? "" : signature;
        final String fee = feeNeiroRaw == null ? "" : feeNeiroRaw;
        final long lamps = Math.max(0L, feeLamports);
        try {
            eventWriter.execute(() -> {
                try {
                    SQLiteDatabase db = getWritableDatabase();
                    db.execSQL(
                        "INSERT INTO events(ts,payer,method,ok,latency_ms,signature,fee_neiro,fee_lamports,error_code,purpose) VALUES(?,?,?,?,?,?,?,?,?,?)",
                        new Object[]{ts, payer, method, ok ? 1 : 0, lat, sig, fee, lamps, errorCode, purpose});
                    if (ok && !sig.isEmpty() && !purpose.isEmpty())
                        db.execSQL("UPDATE receipts SET purpose=? WHERE signature=? AND payer=?", new Object[]{purpose,sig,payer});
                    if ((eventWrites.incrementAndGet() % PRUNE_EVERY) == 0) {
                        db.execSQL(
                            "DELETE FROM events WHERE payer=? AND (method!='estimateTransactionFee' OR ts<?) " +
                            "AND id NOT IN (SELECT id FROM events WHERE payer=? ORDER BY id DESC LIMIT " + MAX_EVENTS_PER_PAYER + ") " +
                            "AND id NOT IN (SELECT id FROM events WHERE payer=? AND method='estimateTransactionFee' AND ok=1 ORDER BY id DESC LIMIT " + HISTORY_LIMIT + ")",
                            new Object[]{payer, ts - 86_400_000L, payer, payer});
                    }
                } catch (Throwable ignored) {}
            });
        } catch (Throwable ignored) {}
    }

    private static String formatNeiro(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        try {
            return new BigDecimal(new BigInteger(raw), 6).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException e) {
            return "";
        }
    }

    AnalyticsSnapshot snapshot(String payer) {
        int[] hourlyCounts = new int[24];
        int[] hourlyPayments = new int[24];
        if (payer == null || payer.isEmpty()) {
            return new AnalyticsSnapshot(0, 0, 0, 0, 0, 0, 0L, hourlyCounts, hourlyPayments,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList());
        }
        long now = System.currentTimeMillis();
        long since24h = now - 86_400_000L;
        SQLiteDatabase db = getReadableDatabase();

        int totalPayments = 0, payments24h = 0, totalQuotes = 0, quotes24h = 0, totalRequests24h = 0, successRequests24h = 0;
        long hotLatSum = 0L, allLatSum = 0L;
        int hotLatCount = 0, allLatCount = 0;

        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM receipts WHERE payer=? AND (status='finalized' OR (settled=1 AND status='pending'))", new String[]{payer})) {
            if (c.moveToFirst()) totalPayments = c.getInt(0);
        }
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM receipts WHERE payer=? AND created_at>=? AND status='finalized'", new String[]{payer, Long.toString(since24h)})) {
            if (c.moveToFirst()) payments24h = c.getInt(0);
        }
        try (Cursor c = db.rawQuery("SELECT count FROM quote_totals WHERE payer=?", new String[]{payer})) {
            if (c.moveToFirst()) totalQuotes = c.getInt(0);
        }
        try (Cursor c = db.rawQuery("SELECT ts,method,ok,latency_ms FROM events WHERE payer=? AND ts>=?", new String[]{payer, Long.toString(since24h)})) {
            while (c.moveToNext()) {
                long ts = c.getLong(0);
                String method = c.getString(1);
                boolean ok = c.getInt(2) != 0;
                long lat = c.getLong(3);
                totalRequests24h++;
                if (ok) successRequests24h++;
                boolean isQuote = ok && "estimateTransactionFee".equals(method);
                boolean isSign = "signTransaction".equals(method) || "signAndSendTransaction".equals(method);
                if (isQuote) quotes24h++;
                if (lat >= 0) {
                    allLatSum += lat;
                    allLatCount++;
                    if (isQuote || isSign) {
                        hotLatSum += lat;
                        hotLatCount++;
                    }
                }
                long ageMs = now - ts;
                if (ageMs >= 0 && ageMs < 86_400_000L) {
                    int bucket = 23 - (int) (ageMs / 3_600_000L);
                    if (bucket >= 0 && bucket < 24) {
                        hourlyCounts[bucket]++;

                    }
                }
            }
        }
        long avgLatencyMs = hotLatCount > 0 ? (hotLatSum / hotLatCount) : (allLatCount > 0 ? (allLatSum / allLatCount) : 0L);

        try (Cursor c = db.rawQuery("SELECT created_at FROM receipts WHERE payer=? AND status='finalized' AND created_at>=?",new String[]{payer,Long.toString(since24h)})) {
            while (c.moveToNext()) {
                long age = now-c.getLong(0);
                if (age>=0 && age<86_400_000L) hourlyPayments[23-(int)(age/3_600_000L)]++;
            }
        }
        List<EventRow> payments = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT rowid,signature,created_at,earned,status,settled,purpose FROM receipts WHERE payer=? ORDER BY created_at DESC, rowid DESC LIMIT 100", new String[]{payer})) {
            while (c.moveToNext()) {
                long rowId = c.getLong(0);
                String sig = c.getString(1);
                long createdAt = c.getLong(2);
                String earnedRaw = c.getString(3);
                String st = c.getString(4);
                int settled = c.getInt(5);
                if (st == null || st.isEmpty()) st = settled == 1 ? "finalized" : "pending";
                boolean ok = "finalized".equals(st) || "pending".equals(st);
                payments.add(new EventRow(rowId, createdAt, 0L, 0L, "payment", sig, formatNeiro(earnedRaw), st, ok, 0, c.getString(6)));
            }
        }

        List<EventRow> events = recentEvents(db,payer,"");
        List<EventRow> quotes = recentEvents(db,payer," AND method='estimateTransactionFee' AND ok=1");
        return new AnalyticsSnapshot(totalPayments, payments24h, totalQuotes, quotes24h,
            totalRequests24h, successRequests24h, avgLatencyMs, hourlyCounts, hourlyPayments,
            payments, events, quotes);
    }

    private List<EventRow> recentEvents(SQLiteDatabase db, String payer, String filter) {
        List<EventRow> events = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT id,ts,method,ok,latency_ms,signature,fee_neiro,fee_lamports,error_code,purpose FROM events WHERE payer=?" + filter + " ORDER BY id DESC LIMIT " + HISTORY_LIMIT, new String[]{payer})) {
            while (c.moveToNext()) {
                long id = c.getLong(0);
                long ts = c.getLong(1);
                String method = c.getString(2);
                boolean ok = c.getInt(3) != 0;
                long lat = c.getLong(4);
                String sig = c.getString(5);
                String feeRaw = c.getString(6);
                long lamps = c.getLong(7);
                int errCode = c.getInt(8);
                events.add(new EventRow(id, ts, lat, lamps, method, sig, formatNeiro(feeRaw), ok ? "ok" : "error", ok, errCode, c.getString(9)));
            }
        }

        return events;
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

    private void settle(String payer, String signature, BigInteger credit, String finalStatus) {
        SQLiteDatabase db = getWritableDatabase(); db.beginTransaction();
        try {
            ContentValues done = new ContentValues();
            done.put("settled", 1);
            done.put("earned", credit.toString());
            done.put("status", finalStatus);
            if (db.update("receipts", done, "signature=? AND settled=0", new String[]{signature}) == 1) {
                BigInteger sum = total(db, payer).add(credit);
                db.execSQL("INSERT OR REPLACE INTO totals(payer,amount) VALUES(?,?)", new Object[]{payer, sum.toString()});
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    private void recoverPurposes(SQLiteDatabase db,String rpc,String payer,long now) throws Exception {
        try (Cursor c=db.rawQuery("SELECT signature,recipient FROM receipts WHERE payer=? AND status='finalized' AND purpose='' AND next_check<=? ORDER BY created_at DESC LIMIT 3",new String[]{payer,Long.toString(now)})) {
            if (c.getCount() > 0) Chain.checkMainnet(rpc);
            while(c.moveToNext()){
                String sig=c.getString(0),recipient=c.getString(1);
                db.execSQL("UPDATE receipts SET next_check=? WHERE signature=?",new Object[]{now+3600000L,sig});
                try {
                    Object result=Chain.call(rpc,"getTransaction",new JSONArray().put(sig).put(new JSONObject()
                        .put("commitment","finalized").put("encoding","base64").put("maxSupportedTransactionVersion",1)));
                    if (!(result instanceof JSONObject tx) || tx.optJSONObject("meta") == null || !tx.getJSONObject("meta").isNull("err")) continue;
                    JSONArray wire=tx.optJSONArray("transaction");
                    if(wire==null || !"base64".equals(wire.optString(1)))continue;
                    JSONObject info=details(wire.optString(0),recipient);
                    if(info!=null && sig.equals(info.optString("signature")) && payer.equals(info.optString("payer")))
                        db.execSQL("UPDATE receipts SET purpose=? WHERE signature=? AND payer=?",new Object[]{info.optString("purpose").isEmpty()?"No application instruction":info.getString("purpose"),sig,payer});
                } catch(Exception ignored) { /* Retry historical lookup later. */ }
            }
        }
    }

    static String quoteMethod(JSONObject info, boolean success) {
        if (info == null) return "unclassifiedEstimate";
        if (info.optString("purpose").isEmpty()) return "configurationProbe";
        return success ? "estimateTransactionFee" : "failedEstimate";
    }

    static JSONObject details(String wire,String recipient) {
        if(wire.isEmpty())return null;
        try {
            String result=Engine.describeTransaction(wire,recipient);
            return result==null?null:new JSONObject(result);
        } catch(Exception e) { return null; }
    }

    void sync(String rpc, String payer) throws Exception {
        long now = System.currentTimeMillis(); SQLiteDatabase db = getWritableDatabase();
        JSONArray sigs = new JSONArray();
        List<String> recipients = new ArrayList<>();
        List<Integer> attempts = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT signature,recipient,attempts FROM receipts WHERE payer=? AND settled=0 AND next_check<=? ORDER BY next_check LIMIT 20", new String[]{payer, Long.toString(now)})) {
            while (c.moveToNext()) {
                sigs.put(c.getString(0));
                recipients.add(c.getString(1));
                attempts.add(c.getInt(2));
            }
        }
        if (sigs.length() == 0) { recoverPurposes(db,rpc,payer,now); return; }
        Chain.checkMainnet(rpc);
        JSONArray statuses = ((JSONObject) Chain.call(rpc, "getSignatureStatuses", new JSONArray().put(sigs).put(new JSONObject().put("searchTransactionHistory", true)))).getJSONArray("value");
        for (int i = 0; i < sigs.length(); i++) {
            String signature = sigs.getString(i);
            int nextAttempt = attempts.get(i) + 1;
            try {
                db.execSQL("UPDATE receipts SET next_check=?+min(3600000,15000*(1<<min(attempts,8))),attempts=attempts+1 WHERE signature=?", new Object[]{now, signature});
                JSONObject status = statuses.optJSONObject(i);
                if (status == null || !"finalized".equals(status.optString("confirmationStatus"))) {
                    if (nextAttempt >= MAX_ATTEMPTS) settle(payer, signature, BigInteger.ZERO, "expired");
                    continue;
                }
                if (!status.isNull("err")) { settle(payer, signature, BigInteger.ZERO, "failed"); continue; }
                Object tx = Chain.call(rpc, "getTransaction", new JSONArray().put(signature).put(new JSONObject().put("commitment", "finalized").put("encoding", "json").put("maxSupportedTransactionVersion", 1)));
                if (tx instanceof JSONObject) {
                    JSONObject txObj = (JSONObject) tx;
                    BigInteger credit = received(txObj, signature, payer, recipients.get(i));
                    boolean failed = !txObj.getJSONObject("meta").isNull("err");
                    settle(payer, signature, credit, failed ? "failed" : "finalized");
                } else if (nextAttempt >= MAX_ATTEMPTS) {
                    settle(payer, signature, BigInteger.ZERO, "expired");
                }
            } catch (Exception e) {
                if (nextAttempt >= MAX_ATTEMPTS) {
                    settle(payer, signature, BigInteger.ZERO, "expired");
                }
                android.util.Log.d("NpnEarnings", "Receipt sync deferred: " + e.getClass().getSimpleName());
            }
        }
    }
}
