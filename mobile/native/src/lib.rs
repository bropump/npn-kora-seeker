mod activity;
mod rpc_cache;
mod operator_cache;
mod swap;
mod listing;
mod withdraw;
mod wallet;
mod privy;
mod gcp;
mod portable;
use anyhow::{anyhow, Result};
use jni::{objects::{JClass, JObject, JString}, sys::jstring, JNIEnv};
use kora_lib::{Config, CacheUtil, rpc_server::{run_rpc_server, KoraRpc}, validator::config_validator::ConfigValidator, state::init_config};
use std::{str::FromStr, sync::{atomic::{AtomicBool, Ordering}, Arc, Mutex}};
use solana_sdk::pubkey::Pubkey;
use tokio::sync::oneshot;

static STOPPING: AtomicBool = AtomicBool::new(false);
static TLS_INIT: Mutex<bool> = Mutex::new(false);
static STOP: Mutex<Option<oneshot::Sender<()>>> = Mutex::new(None);

// Kora's Solana and HTTP dependencies use three versions of the Android
// certificate verifier. Each has its own Java context and class-loader storage.
static PRICE_JVM: std::sync::OnceLock<(jni::JavaVM, jni::objects::GlobalRef)> = std::sync::OnceLock::new();

fn fetch_prices(ids: String) -> Result<String, String> {
    let (vm, class) = PRICE_JVM.get().ok_or("Price client uninitialized")?;
    let mut env = vm.attach_current_thread().map_err(|_| "Price client unavailable")?;
    let ids = env.new_string(ids).map_err(|_| "Invalid price request")?;
    let response = env.call_static_method(<&JClass>::from(class.as_obj()), "priceResponse", "(Ljava/lang/String;)Ljava/lang/String;", &[(&ids).into()]);
    if env.exception_check().unwrap_or(true) {
        let _ = env.exception_clear();
        return Err("Pricing service unavailable".into());
    }
    let s = JString::from(response.and_then(|v| v.l()).map_err(|_| "Cannot read price data")?);
    let value: String = env.get_string(&s).map_err(|_| "Invalid pricing response")?.into();
    Ok(value)
}

fn wait_signature(rpc_url: String, signature: String, commitment: String, timeout_ms: u32) -> String {
    let Some((vm, class)) = PRICE_JVM.get() else {
        return "fallback:uninitialized".into();
    };
    let Ok(mut env) = vm.attach_current_thread() else {
        return "fallback:attach".into();
    };
    let (Ok(jurl), Ok(jsig), Ok(jcommit)) = (
        env.new_string(rpc_url),
        env.new_string(signature),
        env.new_string(commitment),
    ) else {
        return "fallback:string".into();
    };
    let res = env.call_static_method(
        <&JClass>::from(class.as_obj()),
        "waitSignature",
        "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)Ljava/lang/String;",
        &[
            (&jurl).into(),
            (&jsig).into(),
            (&jcommit).into(),
            jni::objects::JValue::Int(timeout_ms as i32),
        ],
    );
    if env.exception_check().unwrap_or(true) {
        let _ = env.exception_clear();
        return "fallback:exception".into();
    }
    res.and_then(|v| v.l())
        .ok()
        .filter(|obj| !obj.is_null())
        .and_then(|obj| {
            let s = JString::from(obj);
            env.get_string(&s).ok().map(String::from)
        })
        .unwrap_or_else(|| "fallback:null".into())
}

fn init_tls(env: &mut JNIEnv, context: &JObject) -> Result<()> {
    let mut ready = TLS_INIT.lock().unwrap();
    if *ready {
        return Ok(());
    }
    let class = env.find_class("com/neiropay/seeker/Engine")?;
    let _ = PRICE_JVM.set((env.get_java_vm()?, env.new_global_ref(class)?));
    let _ = kora_lib::oracle::jupiter::ANDROID_PRICES.set(fetch_prices);
    let _ = kora_lib::transaction::ANDROID_SIGNATURE_WAIT.set(wait_signature);
    let c = env.new_local_ref(context)?;
    verify05::android::init_with_env(env, c)?;
    let c = env.new_local_ref(context)?;
    verify06::android::init_with_env(env, c)?;
    let c = env.new_local_ref(context)?.into_raw();
    let mut newer = unsafe { jni22::EnvUnowned::from_raw(env.get_raw().cast()) };
    let outcome = newer.with_env(|e| {
        let c = unsafe { jni22::objects::JObject::from_raw(e, c.cast()) };
        verify07::android::init_with_env(e, c)
    }).into_outcome();
    match outcome {
        jni22::Outcome::Ok(()) => {
            *ready = true;
            Ok(())
        }
        _ => Err(anyhow!("Unable to initialize the Android TLS verifier")),
    }
}

struct Lifecycle(jni::JavaVM, jni::objects::GlobalRef);
impl Lifecycle {
    fn notify(&self, port: i32) -> Result<()> {
        let mut env = self.0.attach_current_thread()?;
        let result = env.call_method(self.1.as_obj(), "peerPort", "(I)V", &[jni::objects::JValue::Int(port)]);
        if env.exception_check()? {
            env.exception_clear()?;
            return Err(anyhow!("Cannot open the HTTPS peer listener"));
        }
        result?;
        Ok(())
    }
}

async fn serve(lifecycle: Lifecycle, mut config: Config, wallet: wallet::Wallet, rpc_url: String, genesis: String, listing_seed: String, stop: oneshot::Receiver<()>) -> Result<()> {
    config.metrics.enabled = false;
    anyhow::ensure!(genesis == "5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d" && rpc_url.starts_with("https://"), "An HTTPS Solana mainnet RPC is required");
    anyhow::ensure!(matches!(config.validation.price_source, kora_lib::oracle::PriceSource::Jupiter), "Mainnet operator requires Jupiter pricing");
    let rpc_config = solana_rpc_client::rpc_client::RpcClientConfig::with_commitment(
        solana_commitment_config::CommitmentConfig::confirmed(),
    );
    let sender = solana_rpc_client::http_sender::HttpSender::new_with_timeout(
        rpc_url,
        std::time::Duration::from_secs(90),
    );
    let rpc = Arc::new(solana_rpc_client::nonblocking::rpc_client::RpcClient::new_sender(
        rpc_cache::CachingRpcSender::new(sender),
        rpc_config,
    ));
    anyhow::ensure!(
        rpc.get_genesis_hash().await.map_err(|_| anyhow!("Cannot verify Solana RPC network"))?.to_string() == genesis,
        "RPC network changed"
    );
    let record_program = Pubkey::from_str("recr1L3PCGKLbckBqMNcJhuuyU1zgo8nBhfLVsJNwr5")?;
    listing::validate_device_seed(&listing_seed)?;
    for seed in [listing::LEGACY_SEED, listing_seed.as_str()] {
        let listing = Pubkey::create_with_seed(&wallet.address, seed, &record_program)?.to_string();
        if !config.validation.disallowed_accounts.contains(&listing) {
            config.validation.disallowed_accounts.push(listing);
        }
    }
    config.kora.payment_address = None;
    let payment = wallet.address.to_string();
    let mut wallet = wallet;
    wallet.payment = payment;
    init_config(config)?;
    ConfigValidator::validate_with_result(&rpc, true).await.map_err(|errors| anyhow!(errors.join("\n")))?;
    kora_lib::state::init_signer_pool(wallet.into_pool().await?)?;
    CacheUtil::init(&rpc).await?;
    let handles = run_rpc_server(KoraRpc::new(rpc), 0).await?;
    lifecycle.notify(handles.bound_port.into())?;
    let _ = stop.await;
    let _ = lifecycle.notify(0);
    handles.shutdown().await;
    Ok(())
}

#[no_mangle]
pub extern "system" fn Java_com_neiropay_seeker_Engine_run(mut env: JNIEnv, _: JClass, context: JObject, config: JString, rpc: JString, genesis: JString, handle: JObject, key: jni::objects::JByteArray, api: JString, listing_seed: JString, redis_url: JString) -> jstring {
    STOPPING.store(false, Ordering::SeqCst);
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> Result<()> {
        init_tls(&mut env, &context)?;
        let lifecycle = Lifecycle(env.get_java_vm()?, env.new_global_ref(&context)?);
        let text = String::from(env.get_string(&config)?);
        let config = operator_cache::configure(&text, env.get_string(&redis_url)?.into())?;
        let genesis = String::from(env.get_string(&genesis)?);
        let rpc_url: String = env.get_string(&rpc)?.into();
        let token: String = env.get_string(&api)?.into();
        let listing_seed = String::from(env.get_string(&listing_seed)?);
        let key = env.convert_byte_array(key)?;
        let wallet = wallet::Wallet::new(&mut env, handle, &key)?;

        std::env::set_var("KORA_API_KEY", token);
        let (tx, rx) = oneshot::channel();
        {
            let mut guard = STOP.lock().unwrap();
            if STOPPING.load(Ordering::SeqCst) {
                return Ok(());
            }
            *guard = Some(tx);
        }
        let rt = tokio::runtime::Builder::new_multi_thread().worker_threads(4).enable_all().build()?;
        rt.block_on(serve(lifecycle, config, wallet, rpc_url, genesis, listing_seed, rx))
    }));
    let message = match result {
        Ok(Ok(())) => String::new(),
        Ok(Err(e)) => e.to_string(),
        Err(_) => "Kora stopped after a native runtime error".into(),
    };
    env.new_string(message).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_neiropay_seeker_Engine_stop(_: JNIEnv, _: JClass) {
    STOPPING.store(true, Ordering::SeqCst);
    if let Some(tx) = STOP.lock().unwrap().take() {
        let _ = tx.send(());
    }
}

// Local diagnostic invokes the same oracle and parsing as Kora fee estimation.
#[no_mangle]
pub extern "system" fn Java_com_neiropay_seeker_Engine_priceCheck(mut env: JNIEnv, _: JClass, context: JObject) -> jstring {
    use kora_lib::oracle::{get_price_oracle, PriceSource, RetryingPriceOracle};
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> Result<String> {
        init_tls(&mut env, &context)?;
        let rt = tokio::runtime::Builder::new_current_thread().enable_all().build()?;
        let price = rt.block_on(async {
            let oracle = RetryingPriceOracle::new(2, std::time::Duration::from_secs(1), get_price_oracle(PriceSource::Jupiter)?);
            oracle.get_token_price("CTg3ZgYx79zrE1MteDVkmkcGniiFrK1hJ6yiabropump").await
        })?;
        Ok(format!("1 NEIRO = {} SOL · price slot {}", price.price.round_dp(12), price.block_id.unwrap_or(0)))
    })).unwrap_or_else(|_| Err(anyhow!("Price check failed")));
    match result {
        Ok(v) => env.new_string(v).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut()),
        Err(e) => {
            let _ = env.throw_new("java/lang/IllegalStateException", format!("Price check: {e}"));
            std::ptr::null_mut()
        }
    }
}

// Diagnostic runs the same policy adapter and authenticated Kora connection
// check as startup, without opening a wallet or initializing signer globals.
#[no_mangle]
pub extern "system" fn Java_com_neiropay_seeker_Engine_checkCache(
    mut env: JNIEnv, _: JClass, policy: JString, endpoint: JString,
) -> jni::sys::jboolean {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> Result<bool> {
        let text = String::from(env.get_string(&policy)?);
        let config = operator_cache::configure(&text, env.get_string(&endpoint)?.into())?;
        let cache = &config.kora.cache;
        let runtime = tokio::runtime::Builder::new_current_thread().enable_all().build()?;
        use kora_lib::validator::cache_validator::CacheValidator;
        Ok(cache.enabled && runtime.block_on(CacheValidator::validate_rpc_cache(cache)).0.is_empty())
    })).ok().and_then(Result::ok).unwrap_or(false) as jni::sys::jboolean
}
