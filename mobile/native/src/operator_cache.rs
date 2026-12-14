// Android uses Kora's native bounded in-process memory:// TTL cache (zero Redis
// daemon, zero external IPC). A saved Redis URL from 0.30.x is migrated to memory://.
use anyhow::Result;
use kora_lib::Config;

pub(super) fn configure(text: &str) -> Result<Config> {
    let mut config: Config = toml::from_str(text)?;
    let cache = &mut config.kora.cache;
    cache.enabled = true;
    cache.url = Some("memory://".to_string());
    if cache.default_ttl == 0 {
        cache.default_ttl = 60;
    }
    if cache.account_ttl == 0 {
        cache.account_ttl = 60;
    }
    // The Android PriceFeed owns per-provider 5-second price caching so switching
    // feeds never serves stale prices. Keep account and blockhash caching enabled.
    cache.price_ttl = 0;

    // Never weaken a configured persistent per-wallet spending rule by
    // silently converting it to a counter that resets on every restart.
    let limits = &mut config.kora.usage_limit;
    anyhow::ensure!(
        !limits.enabled || limits.cache_url.is_none(),
        "Persistent usage limits require a server. Review your usage limit policy before starting."
    );
    limits.cache_url = None;
    Ok(config)
}

fn upgraded_policy(text: &str) -> Option<String> {
    use toml_edit::{value, DocumentMut, Item, Table};
    let mut doc = text.parse::<DocumentMut>().ok()?;
    let kora = doc.get_mut("kora")?.as_table_like_mut()?;
    let cache = kora
        .entry("cache")
        .or_insert(Item::Table(Table::new()))
        .as_table_like_mut()?;
    match cache.get_mut("enabled") {
        Some(flag) if flag.as_bool() == Some(false) => {
            let decor = flag.as_value()?.decor().clone();
            *flag = value(true);
            *flag.as_value_mut()?.decor_mut() = decor;
        }
        None => {
            cache.insert("enabled", value(true));
        }
        _ => {}
    }
    match cache.get_mut("url") {
        Some(url_item) if url_item.as_str() != Some("memory://") => {
            let decor = url_item.as_value()?.decor().clone();
            *url_item = value("memory://");
            *url_item.as_value_mut()?.decor_mut() = decor;
        }
        None => {
            cache.insert("url", value("memory://"));
        }
        _ => {}
    }
    cache.entry("default_ttl").or_insert(value(60));
    cache.entry("account_ttl").or_insert(value(60));
    cache.insert("price_ttl", value(0));
    let out = doc.to_string();
    toml::from_str::<Config>(&out).ok()?;
    Some(out)
}

#[no_mangle]
pub extern "system" fn Java_com_neiropay_seeker_Engine_managedCachePolicy(
    mut env: jni::JNIEnv, _: jni::objects::JClass, policy: jni::objects::JString,
) -> jni::sys::jstring {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let text = String::from(env.get_string(&policy).ok()?);
        let upgraded = upgraded_policy(&text)?;
        if upgraded == text {
            return None;
        }
        Some(env.new_string(upgraded).ok()?.into_raw())
    }));
    result.ok().flatten().unwrap_or_else(|| policy.into_raw())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rpc_cache::CachingRpcSender;
    use base64::{engine::general_purpose::STANDARD, Engine as _};
    use kora_lib::{validator::cache_validator::CacheValidator, CacheUtil};
    use serde_json::json;
    use solana_commitment_config::CommitmentConfig;
    use solana_rpc_client::{
        http_sender::HttpSender, nonblocking::rpc_client::RpcClient, rpc_client::RpcClientConfig,
    };
    use solana_sdk::{account::Account, hash::Hash, pubkey::Pubkey};
    use std::collections::HashMap;
    use std::sync::{
        atomic::{AtomicUsize, Ordering},
        Arc, Mutex,
    };
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio::net::TcpListener;

    async fn start_counting_mock_rpc(
        genesis: Hash,
        blockhash: Hash,
        accounts: HashMap<String, Account>,
    ) -> (
        String,
        Arc<AtomicUsize>,
        Arc<Mutex<HashMap<String, usize>>>,
        tokio::task::JoinHandle<()>,
    ) {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let total = Arc::new(AtomicUsize::new(0));
        let per_method: Arc<Mutex<HashMap<String, usize>>> = Arc::new(Mutex::new(HashMap::new()));
        let total_c = Arc::clone(&total);
        let per_method_c = Arc::clone(&per_method);
        let accounts = Arc::new(accounts);

        let handle = tokio::spawn(async move {
            loop {
                let Ok((mut socket, _)) = listener.accept().await else {
                    break;
                };
                let total_c = Arc::clone(&total_c);
                let per_method_c = Arc::clone(&per_method_c);
                let accounts = Arc::clone(&accounts);
                tokio::spawn(async move {
                    let mut buf = Vec::with_capacity(4096);
                    let mut tmp = [0u8; 4096];
                    let mut header_end = None;
                    let mut content_len = 0usize;
                    while let Ok(n) = socket.read(&mut tmp).await {
                        if n == 0 {
                            break;
                        }
                        buf.extend_from_slice(&tmp[..n]);
                        if header_end.is_none() {
                            if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
                                header_end = Some(pos + 4);
                                let headers = String::from_utf8_lossy(&buf[..pos]);
                                for line in headers.lines() {
                                    if let Some((k, v)) = line.split_once(':') {
                                        if k.eq_ignore_ascii_case("content-length") {
                                            content_len = v.trim().parse().unwrap_or(0);
                                        }
                                    }
                                }
                            }
                        }
                        if let Some(end) = header_end {
                            if buf.len() >= end + content_len {
                                break;
                            }
                        }
                    }
                    let Some(end) = header_end else { return };
                    let body_bytes = &buf[end..end + content_len.min(buf.len() - end)];
                    let req: serde_json::Value =
                        serde_json::from_slice(body_bytes).unwrap_or_default();
                    let id = req.get("id").cloned().unwrap_or(json!(1));
                    let method = req.get("method").and_then(|m| m.as_str()).unwrap_or("").to_string();
                    total_c.fetch_add(1, Ordering::SeqCst);
                    *per_method_c.lock().unwrap().entry(method.clone()).or_insert(0) += 1;

                    let encode_acc = |acc: &Account| {
                        json!({
                            "lamports": acc.lamports,
                            "data": [STANDARD.encode(&acc.data), "base64"],
                            "owner": acc.owner.to_string(),
                            "executable": acc.executable,
                            "rentEpoch": acc.rent_epoch,
                            "space": acc.data.len()
                        })
                    };

                    let result = match method.as_str() {
                        "getGenesisHash" => json!(genesis.to_string()),
                        "getSlot" => json!(350_000_000u64),
                        "getLatestBlockhash" => json!({
                            "context": { "slot": 350_000_000u64 },
                            "value": {
                                "blockhash": blockhash.to_string(),
                                "lastValidBlockHeight": 350_000_150u64
                            }
                        }),
                        "getAccountInfo" => {
                            let pk = req["params"][0].as_str().unwrap_or("");
                            let val = accounts.get(pk).map(encode_acc);
                            json!({ "context": { "slot": 350_000_000u64 }, "value": val })
                        }
                        "getMultipleAccounts" => {
                            let list = req["params"][0]
                                .as_array()
                                .map(|arr| {
                                    arr.iter()
                                        .map(|v| {
                                            v.as_str()
                                                .and_then(|pk| accounts.get(pk))
                                                .map(encode_acc)
                                        })
                                        .collect::<Vec<_>>()
                                })
                                .unwrap_or_default();
                            json!({ "context": { "slot": 350_000_000u64 }, "value": list })
                        }
                        _ => json!(null),
                    };

                    let resp_body =
                        json!({ "jsonrpc": "2.0", "id": id, "result": result }).to_string();
                    let resp = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                        resp_body.len(),
                        resp_body
                    );
                    let _ = socket.write_all(resp.as_bytes()).await;
                });
            }
        });

        (format!("http://{addr}"), total, per_method, handle)
    }

    #[tokio::test]
    async fn benchmark_in_process_memory_cache_vs_uncached() {
        let priced_toml = include_str!("../../assets/priced.toml");
        let cfg_on = configure(priced_toml).expect("priced.toml must parse cleanly");
        assert!(cfg_on.kora.cache.enabled);
        assert_eq!(cfg_on.kora.cache.url.as_deref(), Some("memory://"));
        assert_eq!(cfg_on.kora.cache.price_ttl, 0);

        let (errors, warnings) = CacheValidator::validate_rpc_cache(&cfg_on.kora.cache).await;
        assert!(errors.is_empty(), "memory:// cache must pass validation: {errors:?}");
        assert!(warnings.is_empty(), "memory:// cache should produce no warnings: {warnings:?}");

        let mut cfg_off = cfg_on.clone();
        cfg_off.kora.cache.enabled = false;

        let genesis = Hash::new_unique();
        let blockhash = Hash::new_unique();
        let payer = Pubkey::new_unique();
        let mint = Pubkey::new_unique();
        let payer_ata = Pubkey::new_unique();
        let user_ata = Pubkey::new_unique();
        let token_program = Pubkey::new_unique();

        let mut accounts = HashMap::new();
        for pk in [payer, mint, payer_ata, user_ata] {
            accounts.insert(
                pk.to_string(),
                Account {
                    lamports: 2_039_280,
                    data: vec![7u8; 165],
                    owner: token_program,
                    executable: false,
                    rent_epoch: 0,
                },
            );
        }

        // Simulate 20 consecutive Kora quote/sign cycles:
        // Each cycle performs: get_or_fetch_latest_blockhash, get_account(payer),
        // get_account(mint), get_multiple_accounts([payer_ata, user_ata]), and get_slot.
        const CYCLES: usize = 20;

        // 1) Uncached baseline (cache.enabled = false, direct HttpSender)
        let (url_off, calls_off, methods_off, h_off) =
            start_counting_mock_rpc(genesis, blockhash, accounts.clone()).await;
        let rpc_off = RpcClient::new_with_commitment(url_off, CommitmentConfig::confirmed());
        for _ in 0..CYCLES {
            assert_eq!(
                CacheUtil::get_or_fetch_latest_blockhash(&cfg_off, &rpc_off).await.unwrap(),
                blockhash
            );
            let _ = CacheUtil::get_account(&cfg_off, &rpc_off, &payer, false).await.unwrap();
            let _ = CacheUtil::get_account(&cfg_off, &rpc_off, &mint, false).await.unwrap();
            let batch = CacheUtil::get_multiple_accounts(&cfg_off, &rpc_off, &[payer_ata, user_ata])
                .await
                .unwrap();
            assert_eq!(batch.len(), 2);
            let _ = rpc_off.get_slot().await.unwrap();
        }
        let baseline_total = calls_off.load(Ordering::SeqCst);
        let baseline_methods = methods_off.lock().unwrap().clone();
        h_off.abort();

        // 2) Kora in-process memory:// cache + CachingRpcSender (exact Android runtime stack)
        let (url_on, calls_on, methods_on, h_on) =
            start_counting_mock_rpc(genesis, blockhash, accounts).await;
        let rpc_on = RpcClient::new_sender(
            CachingRpcSender::new(HttpSender::new(url_on)),
            RpcClientConfig::with_commitment(CommitmentConfig::confirmed()),
        );
        kora_lib::state::init_config(cfg_on.clone()).expect("init_config");
        CacheUtil::init(&rpc_on).await.expect("CacheUtil::init with memory://");
        let init_calls = calls_on.swap(0, Ordering::SeqCst);
        methods_on.lock().unwrap().clear();

        for _ in 0..CYCLES {
            assert_eq!(
                CacheUtil::get_or_fetch_latest_blockhash(&cfg_on, &rpc_on).await.unwrap(),
                blockhash
            );
            let _ = CacheUtil::get_account(&cfg_on, &rpc_on, &payer, false).await.unwrap();
            let _ = CacheUtil::get_account(&cfg_on, &rpc_on, &mint, false).await.unwrap();
            let batch = CacheUtil::get_multiple_accounts(&cfg_on, &rpc_on, &[payer_ata, user_ata])
                .await
                .unwrap();
            assert_eq!(batch.len(), 2);
            let _ = rpc_on.get_slot().await.unwrap();
        }
        // Verify force_refresh bypasses cache and hits RPC
        let before_force = calls_on.load(Ordering::SeqCst);
        let _ = CacheUtil::get_account(&cfg_on, &rpc_on, &payer, true).await.unwrap();
        let after_force = calls_on.load(Ordering::SeqCst);
        assert_eq!(after_force, before_force + 1, "force_refresh must hit RPC");

        let cached_methods = methods_on.lock().unwrap().clone();
        h_on.abort();

        let reduction_pct =
            ((baseline_total - before_force) as f64 / baseline_total as f64) * 100.0;
        println!(
            "\n=== KORA IN-PROCESS MEMORY CACHE RPC BENCHMARK ({CYCLES} quote/sign cycles) ===\n\
             Baseline (cache.enabled=false) : {baseline_total} RPC calls | {baseline_methods:?}\n\
             In-process memory:// cache     : {before_force} RPC calls (+{init_calls} init getGenesisHash) | {cached_methods:?}\n\
             Reduction                      : {:.1}% ({baseline_total} -> {before_force} RPC calls)\n",
            reduction_pct
        );

        assert_eq!(baseline_total, CYCLES * 5);
        assert_eq!(before_force, 5);
        assert!(reduction_pct >= 90.0);
    }

    #[test]
    fn migrates_legacy_redis_policy_to_memory_cache() {
        let legacy = include_str!("../../assets/bunny.toml")
            .replace("url = \"memory://\"", "url = \"redis://localhost:6379\"");
        let migrated = upgraded_policy(&legacy).expect("legacy redis policy must migrate");
        assert!(migrated.contains("url = \"memory://\""));
        assert!(!migrated.contains("redis://localhost:6379"));
    }
}
