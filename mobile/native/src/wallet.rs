use anyhow::{anyhow, ensure, Result};
use async_trait::async_trait;
use jni::{objects::{GlobalRef, JByteArray, JObject, JValue}, JNIEnv, JavaVM};
use solana_keychain::{SignerError, SolanaSigner};
use solana_sdk::{pubkey::Pubkey, signature::Signature};
use std::sync::Arc;

struct SignerInner {
    address: Pubkey,
    vm: JavaVM,
    handle: GlobalRef,
}

impl SignerInner {
    fn sign_with_env(&self, env: &mut JNIEnv, message: &[u8]) -> Result<Signature> {
        let data = env.byte_array_from_slice(message)?;
        let result = env.call_method(self.handle.as_obj(), "sign", "([B)[B", &[JValue::Object(&data)]);
        if env.exception_check()? {
            env.exception_clear()?;
            return Err(anyhow!("Android Keystore refused the signing operation"));
        }
        let bytes = env.convert_byte_array(JByteArray::from(result?.l()?))?;
        let sig = Signature::try_from(bytes.as_slice())?;
        ensure!(sig.verify(self.address.as_ref(), message), "Invalid Android Keystore signature");
        Ok(sig)
    }

    fn sign(&self, message: &[u8]) -> Result<Signature> {
        let mut env = self.vm.attach_current_thread()?;
        self.sign_with_env(&mut env, message)
    }

    fn record_sponsorship_with_env(&self, env: &mut JNIEnv, signature: &Signature, payment: &str) -> Result<()> {
        let sig = env.new_string(signature.to_string())?;
        let receiver = env.new_string(payment)?;
        let logged = env.call_method(self.handle.as_obj(), "recordSponsorship", "(Ljava/lang/String;Ljava/lang/String;)V", &[(&sig).into(), (&receiver).into()]);
        if env.exception_check()? {
            env.exception_clear()?;
            return Err(anyhow!("Could not save sponsorship receipt"));
        }
        logged?;
        Ok(())
    }
}

pub struct Wallet {
    pub address: Pubkey,
    pub payment: String,
    inner: Arc<SignerInner>,
}

impl Wallet {
    pub fn new(env: &mut JNIEnv, object: JObject, address: &[u8]) -> Result<Self> {
        let pubkey = Pubkey::try_from(address).map_err(|_| anyhow!("Invalid Ed25519 wallet address"))?;
        let inner = Arc::new(SignerInner {
            address: pubkey,
            vm: env.get_java_vm()?,
            handle: env.new_global_ref(object)?,
        });
        inner.sign(b"NeiroPay Android operator startup key check")?;
        Ok(Self {
            payment: String::new(),
            address: pubkey,
            inner,
        })
    }

    pub fn sign(&self, message: &[u8]) -> Result<Signature> {
        self.inner.sign(message)
    }
}

#[async_trait]
impl SolanaSigner for Wallet {
    fn pubkey(&self) -> Pubkey {
        self.address
    }

    async fn is_available(&self) -> bool {
        true
    }

    async fn sign_message(&self, message: &[u8]) -> Result<Signature, SignerError> {
        let inner = Arc::clone(&self.inner);
        let payment = self.payment.clone();
        let data = message.to_vec();
        tokio::task::spawn_blocking(move || -> Result<Signature> {
            let mut env = inner.vm.attach_current_thread()?;
            let signature = inner.sign_with_env(&mut env, &data)?;
            inner.record_sponsorship_with_env(&mut env, &signature, &payment)?;
            Ok(signature)
        })
        .await
        .map_err(|_| SignerError::SigningFailed("Hardware signing task interrupted".into()))?
        .map_err(|e| SignerError::SigningFailed(e.to_string()))
    }
}
