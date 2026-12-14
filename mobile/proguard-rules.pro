# Preserve JNI native entry points and Java callbacks invoked from Rust (libneiro_seeker.so)
-keep class com.neiropay.seeker.Engine {
    native <methods>;
    static java.lang.String priceResponse(java.lang.String);
    static java.lang.String waitSignature(java.lang.String, java.lang.String, java.lang.String, int);
    static java.lang.String cloudAccessToken(java.lang.String);
}

-keep class com.neiropay.seeker.OperatorService {
    private synchronized void peerPort(int);
}

-keep class com.neiropay.seeker.OperatorKey {
    byte[] sign(byte[]);
    void recordSponsorship(java.lang.String, java.lang.String);
    byte[] openPrivySession();
}

-keep class com.neiropay.seeker.BuildConfig { *; }

# Keep Android entry points explicitly
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver

# rustls-platform-verifier Java classes invoked via JNI from verify05/verify06/verify07
-keep class org.rustls.platformverifier.** { *; }

# Solana Mobile Wallet Adapter client & common protocol classes
-keep class com.solana.mobilewalletadapter.** { *; }

# WebSocket client library (nv-websocket-client)
-keep class com.neovisionaries.ws.client.** { *; }

# BouncyCastle classes used directly by WalletBackup, OperatorKey, MainActivity, RelayIdentity
-keep class org.bouncycastle.crypto.generators.Argon2BytesGenerator { *; }
-keep class org.bouncycastle.crypto.params.Argon2Parameters { *; }
-keep class org.bouncycastle.crypto.params.Argon2Parameters$Builder { *; }
-keep class org.bouncycastle.math.ec.rfc8032.Ed25519 { *; }
-dontwarn org.bouncycastle.**

# Preserve Kotlin metadata & Compose / Coroutines runtime
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class kotlin.Metadata { *; }
-dontwarn kotlinx.coroutines.**
-dontwarn java.lang.invoke.**
