//! Google Cloud KMS holds the Ed25519 key. Only the version name and pinned address are persisted.
use anyhow::{anyhow, ensure, Result};
use base64::{engine::general_purpose::STANDARD, Engine};
use google_cloud_kms_v1::{
    client::KeyManagementService, model::crypto_key_version::CryptoKeyVersionAlgorithm,
};
use solana_keychain::GcpKmsSigner;
use solana_sdk::pubkey::Pubkey;
use std::time::Duration;

pub fn validate_name(name: &str) -> Result<()> {
    let parts: Vec<_> = name.split('/').collect();
    let labels = [
        "projects",
        "locations",
        "keyRings",
        "cryptoKeys",
        "cryptoKeyVersions",
    ];
    ensure!(
        parts.len() == 10 && labels.iter().enumerate().all(|(i, label)| {
            let value = parts[i * 2 + 1];
            parts[i * 2] == *label && !value.is_empty() && value.len() <= 128
                && value.bytes().all(|b| b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_'))
        }) && parts[9].bytes().all(|b| b.is_ascii_digit()) && !parts[9].starts_with('0'),
        "Paste the full KMS key version path, ending in /cryptoKeyVersions/1 or your version number."
    );
    Ok(())
}

fn parse_address(pem: &str) -> Result<Pubkey> {
    let body = pem
        .trim()
        .strip_prefix("-----BEGIN PUBLIC KEY-----")
        .and_then(|v| v.strip_suffix("-----END PUBLIC KEY-----"))
        .ok_or_else(|| anyhow!("Expected an Ed25519 public key"))?;
    let encoded: String = body.split_ascii_whitespace().collect();
    let bytes = STANDARD.decode(encoded)?;
    // RFC 8410 SubjectPublicKeyInfo with id-Ed25519 and a 32-byte BIT STRING.
    let prefix = [
        0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00,
    ];
    ensure!(
        bytes.len() == 44 && bytes.starts_with(&prefix),
        "Invalid Ed25519 key"
    );
    let address = Pubkey::try_from(&bytes[12..])?;
    ensure!(address.is_on_curve(), "Invalid Solana signer");
    Ok(address)
}

async fn checked_signer(
    client: KeyManagementService,
    name: &str,
    expected: Option<Pubkey>,
) -> Result<GcpKmsSigner> {
    let key = client.get_public_key().set_name(name).send().await
        .map_err(|_| anyhow!("Cannot read this KMS version. Check the key path, Google credentials and viewPublicKey access."))?;
    ensure!(
        key.algorithm == CryptoKeyVersionAlgorithm::EcSignEd25519,
        "Choose an EC_SIGN_ED25519 key version."
    );
    let address = parse_address(&key.pem)?;
    ensure!(
        expected.is_none_or(|old| old == address),
        "KMS returned a different signing address."
    );
    let signer = GcpKmsSigner::with_client(client, name.to_owned(), address.to_string())
        .map_err(|_| anyhow!("Cannot initialize the KMS signer"))?;
    Ok(signer)
}

use google_cloud_auth::credentials::{CacheableResource, CredentialsProvider, EntityTag};
use google_cloud_auth::errors::CredentialsError;
use http::{Extensions, HeaderMap, HeaderValue};
use jni::objects::{JClass, JString};
use zeroize::Zeroizing;

#[derive(Debug)]
struct DeviceCredentials(String);

fn token(account: &str) -> Result<HeaderValue> {
    let (vm, class) = super::PRICE_JVM
        .get()
        .ok_or_else(|| anyhow!("Android authentication is unavailable"))?;
    let mut env = vm.attach_current_thread()?;
    let email = env.new_string(account)?;
    let result = env.call_static_method(
        <&JClass>::from(class.as_obj()),
        "cloudAccessToken",
        "(Ljava/lang/String;)Ljava/lang/String;",
        &[(&email).into()],
    );
    if env.exception_check()? {
        env.exception_clear()?;
        anyhow::bail!("Cannot authorize this device");
    }
    let raw = JString::from(result?.l()?);
    let value = Zeroizing::new(String::from(env.get_string(&raw)?));
    let mut header = HeaderValue::from_str(&Zeroizing::new(format!("Bearer {}", value.as_str())))?;
    header.set_sensitive(true);
    Ok(header)
}

impl CredentialsProvider for DeviceCredentials {
    async fn universe_domain(&self) -> Option<String> {
        Some("googleapis.com".to_owned())
    }

    async fn headers(
        &self,
        _: Extensions,
    ) -> Result<CacheableResource<HeaderMap>, CredentialsError> {
        let account = self.0.clone();
        let value = tokio::task::spawn_blocking(move || token(&account))
            .await
            .ok()
            .and_then(Result::ok)
            .ok_or_else(|| {
                CredentialsError::from_source(
                    false,
                    std::io::Error::other("Device authorization failed"),
                )
            })?;
        let mut data = HeaderMap::new();
        data.insert(http::header::AUTHORIZATION, value);
        Ok(CacheableResource::New {
            data,
            entity_tag: EntityTag::new(),
        })
    }
}

pub async fn connect(name: &str, account: &str, expected: Option<Pubkey>) -> Result<GcpKmsSigner> {
    validate_name(name)?;
    let _ = rustls::crypto::ring::default_provider().install_default();
    tokio::time::timeout(Duration::from_secs(22), async {
        let client = KeyManagementService::builder()
            .with_credentials(google_cloud_auth::credentials::Credentials::from(
                DeviceCredentials(format!("{account}\n{name}")),
            ))
            .with_attempt_timeout(Duration::from_secs(12))
            .build()
            .await
            .map_err(|_| anyhow!("Cannot create the Google Cloud KMS client."))?;
        checked_signer(client, name, expected).await
    })
    .await
    .map_err(|_| anyhow!("Google Cloud KMS timed out. Check your connection."))?
}
