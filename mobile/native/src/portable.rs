use anyhow::{anyhow, ensure, Result};
use bip39::{Language, Mnemonic};
use jni::{objects::{JByteArray, JClass}, sys::{jboolean, jbyteArray}, JNIEnv};
use serde::Serialize;
use solana_derivation_path::DerivationPath;
use solana_keypair::seed_derivable::keypair_from_seed_and_derivation_path;
use zeroize::Zeroizing;

#[derive(Serialize)]
struct Payload<'a> {
    secret_key_b58: &'a str,
    mnemonic: &'a str,
}

fn derive(input: &[u8], from_words: bool) -> Result<Zeroizing<Vec<u8>>> {
    let mnemonic = if from_words {
        let words = std::str::from_utf8(input)?;
        ensure!(matches!(words.split_whitespace().count(), 12 | 24), "Use 12 or 24 recovery words");
        Mnemonic::parse_in(Language::English, words)?
    } else {
        ensure!(input.len() == 16, "Invalid wallet entropy");
        Mnemonic::from_entropy_in(Language::English, input)?
    };
    let seed = Zeroizing::new(mnemonic.to_seed(""));
    let path = DerivationPath::new_bip44(Some(0), Some(0));
    let key = keypair_from_seed_and_derivation_path(seed.as_ref(), Some(path))
        .map_err(|_| anyhow!("Unable to derive wallet"))?;
    let encoded = Zeroizing::new(key.to_base58_string());
    let words = Zeroizing::new(mnemonic.to_string());
    let mut material = Zeroizing::new(key.secret_bytes().to_vec());
    serde_json::to_writer(&mut *material, &Payload { secret_key_b58: &encoded, mnemonic: &words })?;
    Ok(material)
}

#[no_mangle]
pub extern "system" fn Java_com_neiropay_seeker_Engine_deriveWallet(mut env: JNIEnv, _: JClass, input: JByteArray, from_words: jboolean) -> jbyteArray {
    let result = (|| -> Result<_> {
        let bytes = Zeroizing::new(env.convert_byte_array(input)?);
        let material = derive(&bytes, from_words != 0)?;
        Ok(env.byte_array_from_slice(&material)?.into_raw())
    })();
    result.unwrap_or_else(|_| {
        let _ = env.throw_new("java/lang/IllegalArgumentException", "Invalid recovery words or wallet entropy");
        std::ptr::null_mut()
    })
}
