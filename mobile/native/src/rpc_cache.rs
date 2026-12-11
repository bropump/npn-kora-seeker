use async_trait::async_trait;
use serde_json::Value;
use solana_rpc_client::rpc_sender::{RpcSender, RpcTransportStats};
use solana_rpc_client_api::{client_error::Result, request::RpcRequest};
use std::collections::HashMap;
use std::sync::Mutex;
use std::time::{Duration, Instant};
use tokio::sync::watch;

const NEIRO_MINT: &str = "CTg3ZgYx79zrE1MteDVkmkcGniiFrK1hJ6yiabropump";
const IMMUTABLE_ACCOUNTS: &[&str] = &[
    NEIRO_MINT,
    "11111111111111111111111111111111",
    "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA",
    "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL",
    "ComputeBudget111111111111111111111111111111",
];
const MAX_CACHE_ENTRIES: usize = 128;

fn cache_ttl(request: &RpcRequest, params: &Value) -> Option<Duration> {
    match request {
        RpcRequest::GetGenesisHash
        | RpcRequest::GetVersion
        | RpcRequest::GetMinimumBalanceForRentExemption => Some(Duration::from_secs(3600)),
        RpcRequest::GetLatestBlockhash => Some(Duration::from_millis(2000)),
        RpcRequest::GetEpochInfo | RpcRequest::GetRecentPrioritizationFees => {
            Some(Duration::from_millis(4000))
        }
        RpcRequest::GetSlot | RpcRequest::GetTokenSupply => Some(Duration::from_millis(1500)),
        RpcRequest::GetAccountInfo => {
            let pubkey = params
                .as_array()
                .and_then(|arr| arr.first())
                .and_then(|v| v.as_str());
            if pubkey.is_some_and(|p| IMMUTABLE_ACCOUNTS.contains(&p)) {
                Some(Duration::from_secs(3600))
            } else {
                None
            }
        }
        RpcRequest::GetMultipleAccounts => {
            let keys = params
                .as_array()
                .and_then(|arr| arr.first())
                .and_then(|v| v.as_array());
            if keys.is_some_and(|arr| {
                !arr.is_empty()
                    && arr
                        .iter()
                        .all(|k| k.as_str().is_some_and(|p| IMMUTABLE_ACCOUNTS.contains(&p)))
            }) {
                Some(Duration::from_secs(3600))
            } else {
                None
            }
        }
        _ => None,
    }
}

fn cache_key(request: &RpcRequest, params: &Value) -> String {
    let params_str = if params.is_null() {
        "[]".to_string()
    } else {
        serde_json::to_string(params).unwrap_or_else(|_| "[]".to_string())
    };
    let method = request.as_str();
    let mut key = String::with_capacity(method.len() + 1 + params_str.len());
    key.push_str(method);
    key.push(':');
    key.push_str(&params_str);
    key
}

struct CacheEntry {
    value: Value,
    expires_at: Instant,
}

#[derive(Clone)]
enum InflightState {
    Pending,
    Done(Option<Value>),
}

#[derive(Default)]
struct CacheState {
    entries: HashMap<String, CacheEntry>,
    inflight: HashMap<String, watch::Receiver<InflightState>>,
}

struct InflightGuard<'a> {
    state: &'a Mutex<CacheState>,
    key: String,
    tx: Option<watch::Sender<InflightState>>,
}

impl<'a> InflightGuard<'a> {
    fn finish_ok(mut self, value: Value, ttl: Duration) -> Value {
        let now = Instant::now();
        if let Ok(mut state) = self.state.lock() {
            state.inflight.remove(&self.key);
            if state.entries.len() >= MAX_CACHE_ENTRIES && !state.entries.contains_key(&self.key) {
                state.entries.retain(|_, entry| entry.expires_at > now);
                if state.entries.len() >= MAX_CACHE_ENTRIES {
                    if let Some(oldest_key) = state
                        .entries
                        .iter()
                        .min_by_key(|(_, entry)| entry.expires_at)
                        .map(|(k, _)| k.clone())
                    {
                        state.entries.remove(&oldest_key);
                    }
                }
            }
            state.entries.insert(
                self.key.clone(),
                CacheEntry {
                    value: value.clone(),
                    expires_at: now + ttl,
                },
            );
        }
        if let Some(tx) = self.tx.take() {
            let _ = tx.send(InflightState::Done(Some(value.clone())));
        }
        value
    }
}

impl Drop for InflightGuard<'_> {
    fn drop(&mut self) {
        if let Some(tx) = self.tx.take() {
            if let Ok(mut state) = self.state.lock() {
                state.inflight.remove(&self.key);
            }
            let _ = tx.send(InflightState::Done(None));
        }
    }
}

pub struct CachingRpcSender<S: RpcSender + Send + Sync> {
    inner: S,
    state: Mutex<CacheState>,
}

impl<S: RpcSender + Send + Sync> CachingRpcSender<S> {
    pub fn new(inner: S) -> Self {
        Self {
            inner,
            state: Mutex::new(CacheState::default()),
        }
    }
}

#[async_trait]
impl<S: RpcSender + Send + Sync> RpcSender for CachingRpcSender<S> {
    async fn send(&self, request: RpcRequest, params: Value) -> Result<Value> {
        let Some(ttl) = cache_ttl(&request, &params) else {
            return self.inner.send(request, params).await;
        };

        let key = cache_key(&request, &params);
        let action = {
            let mut state = self.state.lock().unwrap_or_else(|e| e.into_inner());
            let now = Instant::now();
            if let Some(entry) = state.entries.get(&key) {
                if entry.expires_at > now {
                    return Ok(entry.value.clone());
                }
                state.entries.remove(&key);
            }
            if let Some(rx) = state.inflight.get(&key) {
                Err(rx.clone())
            } else {
                let (tx, rx) = watch::channel(InflightState::Pending);
                state.inflight.insert(key.clone(), rx);
                Ok(InflightGuard {
                    state: &self.state,
                    key,
                    tx: Some(tx),
                })
            }
        };

        match action {
            Ok(guard) => {
                let value = self.inner.send(request, params).await?;
                Ok(guard.finish_ok(value, ttl))
            }
            Err(mut rx) => {
                if let Ok(done) = rx
                    .wait_for(|s| !matches!(s, InflightState::Pending))
                    .await
                {
                    if let InflightState::Done(Some(val)) = &*done {
                        return Ok(val.clone());
                    }
                }
                // Leader failed or was cancelled; fall through directly without caching errors.
                self.inner.send(request, params).await
            }
        }
    }

    fn get_transport_stats(&self) -> RpcTransportStats {
        self.inner.get_transport_stats()
    }

    fn url(&self) -> String {
        self.inner.url()
    }
}
