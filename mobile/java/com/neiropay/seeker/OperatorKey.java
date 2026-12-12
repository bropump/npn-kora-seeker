package com.neiropay.seeker;

import android.content.Context;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import org.bouncycastle.math.ec.rfc8032.Ed25519;
import org.json.JSONObject;

final class OperatorKey {
    static final String MAINNET="5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d";
    final byte[] address;
    final String protection;
    private final HardwareEd25519 hardware;
    private final JSONObject entry;
    private final WalletCatalog catalog;
    private final boolean holdsSessionLease;

    OperatorKey(Context context, String genesis) throws Exception {
        this(context, genesis, false);
    }
    OperatorKey(Context context, String genesis, boolean holdsSessionLease) throws Exception {
        this.holdsSessionLease = holdsSessionLease;
        catalog = new WalletCatalog(context);
        if (!MAINNET.equals(genesis)) throw new GeneralSecurityException("Invalid cluster identity");
        entry = catalog.activeOrCreate();
        address = Listing.key(entry.getString("address"));
        protection = entry.getString("storage");
        hardware = entry.has("alias") ? new HardwareEd25519(entry.getString("alias"), false) : null;
        if (hardware != null && !Arrays.equals(address, hardware.address)) throw new GeneralSecurityException("Device key mismatch");
    }

    Earnings earnings;
    void recordSponsorship(String signature,String recipient){
        if(earnings==null)throw new IllegalStateException("No operator journal");
        earnings.record(MainActivity.base58(address),recipient,signature);
    }
    byte[] sign(byte[] message)throws GeneralSecurityException {
        return signChecked(message,false);
    }

    // Owner flows assemble single-signer wires. Kora handles multi-signer requests in Rust.
    byte[] signTransaction(byte[] wire) throws GeneralSecurityException {
        if (wire.length <= 65 || wire.length > 1232 || wire[0] != 1)
            throw new GeneralSecurityException("Invalid owner transaction");
        return signChecked(wire,true);
    }

    byte[] openPrivySession() throws Exception {
        if (!WalletCatalog.remote(entry)) return null;
        if (!holdsSessionLease) throw new GeneralSecurityException("Operator session required");
        return WalletCatalog.unlock(entry);
    }

    private byte[] signChecked(byte[] input, boolean transaction) throws GeneralSecurityException {
        if (holdsSessionLease) return signSelected(input,transaction);
        try { return catalog.signIfActive(WalletBackup.base58(address), () -> signSelected(input,transaction)); }
        catch (GeneralSecurityException e) { throw e; }
        catch (Exception e) { throw new GeneralSecurityException("Could not verify the active wallet",e); }
    }
    private byte[] signSelected(byte[] input, boolean transaction) throws GeneralSecurityException {
        byte[] message = transaction ? Arrays.copyOfRange(input,65,input.length) : input;
        if (hardware != null) return hardware.sign(message);
        try {
            byte[] material = WalletCatalog.unlock(entry);
            try {
                if (WalletCatalog.remote(entry)) return Engine.privySign(catalog.app,material,address,input,transaction);
                byte[] result = new byte[64];
                Ed25519.sign(material, 0, message, 0, message.length, result, 0);
                return result;
            } finally { Arrays.fill(material,(byte) 0); }
        } catch (GeneralSecurityException e) { throw e; }
          catch (Exception e) { throw new GeneralSecurityException("Unable to use wallet signing key",e); }
    }
}
