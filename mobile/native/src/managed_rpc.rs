use async_trait::async_trait;
use serde_json::{json,Value};
use solana_rpc_client::rpc_sender::{RpcSender,RpcTransportStats};
use solana_rpc_client_api::{client_error::{Result,ErrorKind},request::RpcRequest};
use jni::objects::{JClass,JString};

pub const URL:&str="https://rpc.neiropay.app";
pub struct ManagedRpc;

#[async_trait]
impl RpcSender for ManagedRpc {
    async fn send(&self,request:RpcRequest,params:Value)->Result<Value>{
        let params=if params.is_null(){json!([])}else{params};
        let body=json!({"jsonrpc":"2.0","id":1,"method":request.to_string(),"params":params}).to_string();
        let response=tokio::task::spawn_blocking(move || -> anyhow::Result<Value>{
            let (vm,class)=crate::PRICE_JVM.get().ok_or_else(||anyhow::anyhow!("Android transport unavailable"))?;
            let mut env=vm.attach_current_thread()?;
            let jbody=env.new_string(body)?;
            let result=env.call_static_method(<&JClass>::from(class.as_obj()),"managedRpc","(Ljava/lang/String;)Ljava/lang/String;",&[(&jbody).into()]);
            if env.exception_check()?{env.exception_clear()?;anyhow::bail!("Managed RPC unavailable");}
            let s=JString::from(result?.l()?);let value:String=env.get_string(&s)?.into();
            let reply:Value=serde_json::from_str(&value)?;
            Ok(reply)
        }).await.map_err(|_|ErrorKind::Custom("Android RPC task interrupted".into()))?
          .map_err(|e|ErrorKind::Custom(format!("Android RPC transport: {e}")))?;
        if let Some(result)=response.get("result"){return Ok(result.clone());}
        Err(ErrorKind::Custom("Solana rejected the managed RPC request".into()).into())
    }
    fn get_transport_stats(&self)->RpcTransportStats{RpcTransportStats::default()}
    fn url(&self)->String{URL.into()}
}
