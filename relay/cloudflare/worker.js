import {DurableObject} from "cloudflare:workers";
const registryInterval=60000, registryRetry=30000, maxUnverifiedIdle=300000;
const enc=new TextEncoder(), dec=new TextDecoder(), base58="123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
const methods=new Set(["signTransaction","signAndSendTransaction","getVersion","getConfig","getPayerSigner","getBlockhash","getSupportedTokens","estimateTransactionFee","liveness"]);
const response=(body,status=200)=>Response.json(body,{status,headers:{"cache-control":"no-store","access-control-allow-origin":"*","x-content-type-options":"nosniff","strict-transport-security":"max-age=31536000; includeSubDomains"}});
function route(host){
  const m=/^op-([a-z2-7]{52})\.neiropay\.com$/.exec(host);if(!m)return;
  let acc=0,bits=0;const key=[];
  for(const c of m[1]){acc=(acc<<5)|"abcdefghijklmnopqrstuvwxyz234567".indexOf(c);bits+=5;if(bits>=8){bits-=8;key.push((acc>>bits)&255);acc&=(1<<bits)-1;}}
  if(acc!==0||key.length!==32)return;
  let n=0n;for(const byte of key)n=n*256n+BigInt(byte);let text="";
  while(n){text=base58[Number(n%58n)]+text;n/=58n;}
  let zero=0;while(zero<32&&key[zero]===0)zero++;
  return {payer:"1".repeat(zero)+text,key:new Uint8Array(key)};
}
const managed="seeker.neiropay.com";
function target(url){
  if(url.hostname!==managed)return route(url.hostname);
  const match=/^\/(?:connect\/)?([1-9A-HJ-NP-Za-km-z]{32,44})\/?$/.exec(url.pathname);
  if(!match)return;
  let n=0n;for(const c of match[1])n=n*58n+BigInt(base58.indexOf(c));
  let hex=n.toString(16);if(hex.length>64)return;hex=hex.padStart(64,"0");const key=Uint8Array.from(hex.match(/../g),b=>parseInt(b,16));
  const leading=key.findIndex(b=>b!==0);
  if((leading<0?32:leading)!==match[1].match(/^1*/)[0].length)return;
  return {payer:match[1],key};
}
function connectPath(url){return url.hostname===managed?url.pathname.startsWith("/connect/"):url.pathname==="/connect";}
async function activeListing(env,payer,url){
  return (await env.REGISTRY.listed(payer,url))===true;
}
export default {async fetch(req,env){
  const url=new URL(req.url), who=target(url);
  if(!who || url.protocol!=="https:" || (url.hostname!==managed && !env.OPERATORS.split(",").includes(who.payer)))return response({error:"Unknown operator"},404);
  if(url.hostname!==managed && url.pathname!=="/" && url.pathname!=="/connect")return response({error:"Unknown route"},404);
  const socket = connectPath(url) && req.method==="GET" && req.headers.get("Upgrade")?.toLowerCase()==="websocket";
  if(!socket && (connectPath(url) || !["POST","OPTIONS"].includes(req.method)))return response({error:"Unknown route"},404);
  const publicUrl=url.hostname===managed?"https://"+managed+"/"+who.payer:"https://"+url.hostname+"/";
  const ipKey=req.headers.get("CF-Connecting-IP")||"unknown";
  const [limitRes,listingRes]=await Promise.all([
    env.LIMIT.limit({key:ipKey}),
    activeListing(env,who.payer,publicUrl).then(listed=>({ok:true,listed}),error=>({ok:false,error})),
  ]);
  if(!limitRes.success)return response({error:"Rate limited"},429);
  if(!listingRes.ok){console.warn("Membership check failed",listingRes.error?.name);return response({error:"Unable to verify mainnet listing"},503);}
  if(!listingRes.listed)return response({error:"No active mainnet listing"},404);
  if(req.method==="OPTIONS")return new Response(null,{status:204,headers:{"access-control-allow-origin":"*","access-control-allow-methods":"POST, OPTIONS","access-control-allow-headers":"content-type"}});
  return env.RELAY.get(env.RELAY.idFromName(who.payer)).fetch(req);
}};
export class OperatorRelay extends DurableObject{
  constructor(ctx,env){super(ctx,env);this.pending=new Map();}
  async fetch(req){
    const u=new URL(req.url),identity=target(u);
    if(connectPath(u) && req.method==="GET" && req.headers.get("Upgrade")?.toLowerCase()==="websocket"){
      const now=Date.now();
      for(const w of this.ctx.getWebSockets()){const d=w.deserializeAttachment();if(!d.ready && now>d.until)w.close(1008,"Expired");}
      if(this.ctx.getWebSockets().filter(w=>w.readyState===1).length>=12)return response({error:"Busy"},429);
      const pair=new WebSocketPair(),ws=pair[1];this.ctx.acceptWebSocket(ws);
      const nonce=btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(32)))).replaceAll("+","-").replaceAll("/","_").replace(/=+$/,"");
      ws.serializeAttachment({payer:identity.payer,origin:u.origin,path:u.pathname,nonce,ready:false,until:now+8000});
      const nextAlarm=await this.ctx.storage.getAlarm();
      if(nextAlarm===null || nextAlarm>now+8500)await this.ctx.storage.setAlarm(now+8500);
      ws.send(JSON.stringify({type:"challenge",nonce}));
      return new Response(null,{status:101,webSocket:pair[0]});
    }
    if(req.method!=="POST"||connectPath(u))return response({error:"Use JSON-RPC POST"},405);
    if(Number(req.headers.get("content-length"))>64000)return response({error:"Request too large"},413);
    const reader=req.body?.getReader();if(!reader)return response({error:"Missing body"},400);
    const chunks=[];let len=0;
    while(true){const {done,value}=await reader.read();if(done)break;len+=value.length;if(len>64000){await reader.cancel();return response({error:"Request too large"},413);}chunks.push(value);}
    let body;
    try{
      let bytes;
      if(chunks.length===1){
        bytes=chunks[0];
      }else{
        bytes=new Uint8Array(len);
        let offset=0;
        for(const chunk of chunks){bytes.set(chunk,offset);offset+=chunk.length;}
      }
      body=JSON.parse(dec.decode(bytes));
    }catch{return response({error:"Invalid JSON"},400);}
    if(!body || body.jsonrpc!=="2.0"||!methods.has(body.method)||!(Number.isSafeInteger(body.id)||typeof body.id==="string"))
      return response({jsonrpc:"2.0",id:body?.id??null,error:{code:-32601,message:"Unsupported Kora method"}});
    const publicUrl=u.hostname===managed?"https://"+managed+"/"+identity.payer:"https://"+u.hostname+"/";
    let ws,attachment;
    for(const w of this.ctx.getWebSockets()){
      const d=w.deserializeAttachment();
      if(d?.ready && !d.publicUrl){w.close(1012,"Refresh membership");continue;}
      if(w.readyState===1 && d?.ready && d.publicUrl===publicUrl){ws=w;attachment=d;break;}
    }
    if(!ws)return response({error:"Operator offline"},503);
    // Arrival here means the edge just checked the finalized record. Active
    // operators can also renew their idle verification deadline through traffic.
    const now=Date.now();
    if(!attachment.verifiedAt || now-attachment.verifiedAt>=registryRetry){
      attachment={...attachment,verifiedAt:now,nextCheck:now+registryInterval};
      ws.serializeAttachment(attachment);
    }
    if((body.method==="signTransaction"||body.method==="signAndSendTransaction") && !attachment.payments)
      return response({jsonrpc:"2.0",id:body.id,error:{code:-32601,message:"Public sponsorship is disabled on this operator"}});
    if(this.pending.size>=12)return response({error:"Operator busy"},429);
    const ticket=crypto.randomUUID();
    return new Promise(resolve=>{
      const done=reply=>{clearTimeout(timer);this.pending.delete(ticket);resolve(reply?.jsonrpc==="2.0"&&reply.id===body.id?response(reply):response({error:"Operator disconnected or timed out"},503));};
      const timer=setTimeout(()=>done(null),105000);this.pending.set(ticket,{done,ws});
      try{ws.send(JSON.stringify({type:"request",ticket,body}));}catch{done(null);}
    });
  }
  async webSocketMessage(ws,data){
    try{
      if(typeof data!=="string"||data.length>262144)throw Error();
      const m=JSON.parse(data),d=ws.deserializeAttachment();
      if(!d.ready){
        if(Date.now()>d.until || m.type!=="auth" || m.payer!==d.payer || typeof m.signature!=="string" || m.signature.length!==88)throw Error();
        const raw=target(new URL(d.path,d.origin)).key;
        const key=await crypto.subtle.importKey("raw",raw,{name:"Ed25519"},false,["verify"]);
        const proof=enc.encode("\0NeiroPayRelay/1\n"+d.origin+"\n"+d.payer+"\n"+d.nonce);proof[0]=255;
        const valid=await crypto.subtle.verify("Ed25519",key,Uint8Array.from(atob(m.signature),c=>c.charCodeAt(0)),proof);
        if(!valid)throw Error();
        const publicUrl=d.origin==="https://"+managed?d.origin+"/"+d.payer:d.origin+"/";
        // The edge verified the listing before opening this short-lived challenge.
        // Every public call independently checks finalized membership again.
        if(Date.now()>d.until || ws.readyState!==1)throw Error();
        for(const other of this.ctx.getWebSockets())if(other!==ws&&other.deserializeAttachment().ready){other.serializeAttachment({ready:false,until:0});other.close(1000,"Reconnected");}
        ws.serializeAttachment({ready:true,payments:m.payments===true,payer:d.payer,publicUrl,verifiedAt:Date.now(),nextCheck:Date.now()+registryInterval});
        ws.send(JSON.stringify({type:"ready"}));return;
      }
      if(!d.publicUrl || m.type!=="reply")throw Error();
      const pending=this.pending.get(m.ticket);if(pending?.ws===ws)pending.done(m.body);
    }catch{ws.close(1008,"Message rejected");}
  }
  async alarm(){
    for(const ws of this.ctx.getWebSockets()){
      const d=ws.deserializeAttachment();
      if(!d?.ready){if(Date.now()>d?.until)ws.close(1008,"Expired");continue;}
      if(ws.readyState!==1 || d.nextCheck>Date.now())continue;
      try{
        if(d.publicUrl && await activeListing(this.env,d.payer,d.publicUrl)){
          ws.serializeAttachment({...d,verifiedAt:Date.now(),nextCheck:Date.now()+registryInterval});
          continue;
        }
      }catch{
        // Fail closed on traffic at the edge, but preserve an authenticated idle
        // connection across a short provider outage. Limit idle resource use.
        const lastVerified=ws.deserializeAttachment().verifiedAt ?? Date.now();
        if(d.publicUrl && Date.now()-lastVerified<maxUnverifiedIdle){
          ws.serializeAttachment({...d,verifiedAt:lastVerified,nextCheck:Date.now()+registryRetry});
          continue;
        }
      }
      ws.serializeAttachment({ready:false,until:0});ws.close(1008,"Listing unavailable");
    }
    let next=Infinity;
    for(const ws of this.ctx.getWebSockets()){
      if(ws.readyState!==1)continue;
      const d=ws.deserializeAttachment();
      next=Math.min(next,d?.ready?d.nextCheck:d.until+1);
    }
    if(Number.isFinite(next))await this.ctx.storage.setAlarm(next);
  }
  webSocketClose(ws){for(const p of this.pending.values())if(p.ws===ws)p.done(null);}
  webSocketError(ws){this.webSocketClose(ws);}
}
