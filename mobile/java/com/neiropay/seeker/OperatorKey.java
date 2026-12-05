package com.neiropay.seeker;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;

final class OperatorKey {
    static final String MAINNET="5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d";
    final byte[] address;
    final String protection;
    private final PrivateKey key;
    OperatorKey(String genesis) throws Exception {
        if (!MAINNET.equals(genesis)) throw new GeneralSecurityException("Invalid cluster identity");
        String alias="neiropay.payer.v1."+genesis;
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(alias)) {
            KeyPairGenerator generator=KeyPairGenerator.getInstance("Ed25519","AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("ed25519"))
                .setDigests(KeyProperties.DIGEST_NONE).setUserAuthenticationRequired(false).build());
            generator.generateKeyPair();
        }
        key=(PrivateKey)store.getKey(alias,null);
        KeyInfo info=KeyFactory.getInstance("Ed25519","AndroidKeyStore").getKeySpec(key,KeyInfo.class);
        int level=info.getSecurityLevel();
        boolean hardware=level==KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT || level==KeyProperties.SECURITY_LEVEL_STRONGBOX;
        if(!hardware)
            throw new GeneralSecurityException("This device did not report a hardware-backed Ed25519 key");
        protection=level==KeyProperties.SECURITY_LEVEL_STRONGBOX?"StrongBox":"Trusted Execution Environment";
        byte[] spki=store.getCertificate(alias).getPublicKey().getEncoded();
        byte[] prefix={0x30,0x2a,0x30,0x05,0x06,0x03,0x2b,0x65,0x70,0x03,0x21,0x00};
        if(spki.length!=44 || !Arrays.equals(Arrays.copyOf(spki,12),prefix) || key.getEncoded()!=null)
            throw new GeneralSecurityException("Unrecognized operator key");
        address=Arrays.copyOfRange(spki,12,44);
    }
    Earnings earnings;
    void recordSponsorship(String signature,String recipient){
        if(earnings==null)throw new IllegalStateException("No operator journal");
        earnings.record(MainActivity.base58(address),recipient,signature);
    }
    byte[] sign(byte[] message)throws GeneralSecurityException {
        Signature signer=Signature.getInstance("Ed25519");
        signer.initSign(key);signer.update(message);return signer.sign();
    }
}
