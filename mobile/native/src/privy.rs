use anyhow::{anyhow, ensure, Result};
use jni::{
    objects::{JByteArray, JClass, JObject},
    sys::{jboolean, jbyteArray},
    JNIEnv,
};
use serde::Deserialize;
use solana_keychain::{
    privy::PrivyAuthorizationContext, PrivySigner, SolanaSigner, TransactionSigner,
};
use solana_sdk::{pubkey::Pubkey, transaction::VersionedTransaction};
use zeroize::{ZeroizeOnDrop, Zeroizing};

#[derive(Deserialize, ZeroizeOnDrop)]
pub struct PrivyConfig {
    app_id: String,
    app_secret: String,
    wallet_id: String,
    auth_key: String,
}

#[derive(Deserialize, ZeroizeOnDrop)]
#[serde(deny_unknown_fields)]
pub struct GcpConfig {
    key_version: String,
    service_account: String,
}

pub enum Credentials {
    Privy(PrivyConfig),
    Gcp(GcpConfig),
}

pub fn credentials(bytes: &[u8]) -> Result<Credentials> {
    if let Ok(c) = serde_json::from_slice::<GcpConfig>(bytes) {
        crate::gcp::validate_name(&c.key_version)?;
        return Ok(Credentials::Gcp(c));
    }
    let c: PrivyConfig =
        serde_json::from_slice(bytes).map_err(|_| anyhow!("Invalid Privy credentials"))?;
    ensure!(
        [&c.app_id, &c.wallet_id].iter().all(|id| !id.is_empty()
            && id.len() <= 150
            && id
                .bytes()
                .all(|c| c.is_ascii_alphanumeric() || c == b'_' || c == b'-')),
        "Enter the Privy App ID and Wallet ID"
    );
    ensure!(!c.app_secret.is_empty(), "Enter your Privy app secret");
    Ok(Credentials::Privy(c))
}

pub async fn connect(
    c: Credentials,
    expected: Option<Pubkey>,
) -> Result<Box<dyn TransactionSigner>> {
    let c = match c {
        Credentials::Gcp(gcp) => {
            return Ok(Box::new(
                crate::gcp::connect(&gcp.key_version, &gcp.service_account, expected).await?,
            ))
        }
        Credentials::Privy(c) => c,
    };
    let mut s = PrivySigner::new(c.app_id.clone(), c.app_secret.clone(), c.wallet_id.clone())
        .map_err(|_| anyhow!("Unable to configure the Privy client"))?;
    if !c.auth_key.is_empty() {
        s = s.with_authorization_context(PrivyAuthorizationContext {
            authorization_private_keys: vec![c.auth_key.clone()],
            ..Default::default()
        });
    }
    s.init().await.map_err(|_| anyhow!("Cannot look up this Privy wallet. Check the connection, App ID, app secret and Wallet ID."))?;
    ensure!(
        expected.is_none_or(|address| address == s.pubkey()),
        "Privy wallet address changed"
    );
    Ok(Box::new(s))
}

// Owner operations use a short-lived client. The running operator retains one initialized signer.
#[no_mangle]
pub extern "system" fn Java_com_neiropay_seeker_Engine_privySign(
    mut env: JNIEnv,
    _: JClass,
    context: JObject,
    config: JByteArray,
    expected: JByteArray,
    input: JByteArray,
    transaction: jboolean,
) -> jbyteArray {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> Result<_> {
        super::init_tls(&mut env, &context)?;
        let c = credentials(&Zeroizing::new(env.convert_byte_array(config)?))?;
        let addr = env.convert_byte_array(expected)?;
        let expected = if addr.is_empty() { None } else { Some(Pubkey::try_from(addr.as_slice())?) };
        let data = env.convert_byte_array(input)?;
        let rt = tokio::runtime::Builder::new_current_thread().enable_all().build()?;
        let response = rt.block_on(async {
            let google = matches!(c, Credentials::Gcp(_));
            let signer = connect(c, expected).await?;
            let address = signer.pubkey();
            let signature = if transaction != 0 {
                ensure!(expected.is_some() && data.len() <= 1232, "Invalid owner transaction");
                let tx: VersionedTransaction = bincode::deserialize(&data).map_err(|_| anyhow!("Invalid Solana transaction"))?;
                ensure!(bincode::serialize(&tx)? == data, "Invalid Solana wire data");
                kora_lib::signer::sign_transaction_slot(signer.as_ref(), &tx).await
                    .map_err(|_| if google { anyhow!("Google Cloud KMS declined this transaction. Check useToSign permission.") } else { anyhow!("Privy declined transaction signing. Check signTransaction permission and wallet policy.") })?
            } else {
                let sig = signer.sign_message(&data).await
                    .map_err(|_| if google { anyhow!("Google Cloud KMS declined signing. Check useToSign permission.") } else { anyhow!("Privy declined message signing. Check the authorization key and signMessage permission.") })?;
                ensure!(sig.verify(address.as_ref(), &data), "Invalid remote signature");
                sig
            };
            Ok::<_, anyhow::Error>(if expected.is_none() { address.to_bytes().to_vec() } else { signature.as_ref().to_vec() })
        })?;
        Ok(env.byte_array_from_slice(&response)?.into_raw())
    })).unwrap_or_else(|_| Err(anyhow!("Remote signing unavailable")));
    result.unwrap_or_else(|e| {
        let _ = env.throw_new("java/security/GeneralSecurityException", e.to_string());
        std::ptr::null_mut()
    })
}
