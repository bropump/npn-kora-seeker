use async_trait::async_trait;
use jni::objects::{JClass, JString};
use serde_json::{json, Value};
use solana_rpc_client::rpc_sender::{RpcSender, RpcTransportStats};
use solana_rpc_client_api::{client_error::{ErrorKind, Result}, request::RpcRequest};
use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};
use std::time::Instant;

pub const URL: &str = "https://rpc.neiropay.app";

pub struct ManagedRpc {
    request_count: AtomicUsize,
    elapsed_us: AtomicU64,
}

impl ManagedRpc {
    pub fn new() -> Self {
        Self {
            request_count: AtomicUsize::new(0),
            elapsed_us: AtomicU64::new(0),
        }
    }
}

#[async_trait]
impl RpcSender for ManagedRpc {
    async fn send(&self, request: RpcRequest, params: Value) -> Result<Value> {
        let started = Instant::now();
        let params = if params.is_null() { json!([]) } else { params };
        let body = json!({"jsonrpc": "2.0", "id": 1, "method": request.to_string(), "params": params}).to_string();
        let response = tokio::task::spawn_blocking(move || -> anyhow::Result<Value> {
            let (vm, class) = crate::PRICE_JVM.get().ok_or_else(|| anyhow::anyhow!("Android transport unavailable"))?;
            let mut env = vm.attach_current_thread()?;
            let jbody = env.new_string(body)?;
            let result = env.call_static_method(<&JClass>::from(class.as_obj()), "managedRpc", "(Ljava/lang/String;)Ljava/lang/String;", &[(&jbody).into()]);
            if env.exception_check()? {
                let detail = env.exception_occurred().ok().and_then(|ex| {
                    let _ = env.exception_clear();
                    env.call_method(ex, "getMessage", "()Ljava/lang/String;", &[]).ok()
                        .and_then(|v| v.l().ok())
                        .filter(|obj| !obj.is_null())
                        .and_then(|obj| {
                            let s = JString::from(obj);
                            env.get_string(&s).ok().map(String::from)
                        })
                });
                let _ = env.exception_clear();
                anyhow::bail!("{}", detail.unwrap_or_else(|| "Managed RPC unavailable".into()));
            }
            let s = JString::from(result?.l()?);
            let value: String = env.get_string(&s)?.into();
            let reply: Value = serde_json::from_str(&value)?;
            Ok(reply)
        }).await.map_err(|_| ErrorKind::Custom("Android RPC task interrupted".into()))?
          .map_err(|e| ErrorKind::Custom(format!("Android RPC transport: {e}")))?;

        self.request_count.fetch_add(1, Ordering::Relaxed);
        self.elapsed_us.fetch_add(started.elapsed().as_micros() as u64, Ordering::Relaxed);

        if let Some(result) = response.get("result") {
            return Ok(result.clone());
        }
        if let Some(err) = response.get("error") {
            let code = err.get("code").and_then(|v| v.as_i64()).unwrap_or(-32000);
            let msg = err.get("message").and_then(|v| v.as_str()).unwrap_or("Solana rejected the managed RPC request");
            return Err(ErrorKind::Custom(format!("Managed RPC error {code}: {msg}")).into());
        }
        Err(ErrorKind::Custom("Solana rejected the managed RPC request".into()).into())
    }

    fn get_transport_stats(&self) -> RpcTransportStats {
        RpcTransportStats {
            request_count: self.request_count.load(Ordering::Relaxed),
            elapsed_time: std::time::Duration::from_micros(self.elapsed_us.load(Ordering::Relaxed)),
            rate_limited_time: std::time::Duration::ZERO,
        }
    }

    fn url(&self) -> String {
        URL.into()
    }
}
