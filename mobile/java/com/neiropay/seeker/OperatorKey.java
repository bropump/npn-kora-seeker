package com.neiropay.seeker;

import java.security.GeneralSecurityException;

final class OperatorKey {
    static final String MAINNET="5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d";
    final byte[] address;
    final String protection;
    private final HardwareEd25519 key;

    OperatorKey(String genesis) throws Exception {
        if (!MAINNET.equals(genesis)) throw new GeneralSecurityException("Invalid cluster identity");
        key = new HardwareEd25519("neiropay.payer.v1." + genesis);
        address = key.address;
        protection = key.protection;
    }

    Earnings earnings;
    void recordSponsorship(String signature,String recipient){
        if(earnings==null)throw new IllegalStateException("No operator journal");
        earnings.record(MainActivity.base58(address),recipient,signature);
    }
    byte[] sign(byte[] message)throws GeneralSecurityException {
        return key.sign(message);
    }
}
