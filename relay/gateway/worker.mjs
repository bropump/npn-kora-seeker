import {DurableObject,WorkerEntrypoint} from 'cloudflare:workers';
import {Buffer} from 'node:buffer';
import {verify,createPublicKey} from 'node:crypto';
import {attest,trustData} from './attest.mjs';
import {allowed,normalizeRequest,providerReply} from './policy.mjs';
import {isListed} from '../cloudflare/membership.mjs';
import {keybytes} from '../cloudflare/record.mjs';

const reply=(status,message)=>Response.json({error:message},{status,headers:{'Cache-Control':'no-store'}});
const ok=data=>Response.json(data,{headers:{'Cache-Control':'no-store'}});
const diagnosticMethod=b=>['simulateTransaction','sendTransaction','getMultipleAccounts','getAccountInfo','getFeeForMessage','getTokenAccountsByOwner','getLatestBlockhash'].includes(b?.method)?b.method:'other';
const random=()=>Buffer.from(crypto.getRandomValues(new Uint8Array(32))).toString('base64');
async function limitedBody(req,limit){
  const reader=req.body?.getReader();if(!reader)throw Error();
  const parts=[];let size=0;
  while(true){const {value,done}=await reader.read();if(done)break;size+=value.length;if(size>limit){await reader.cancel();throw Error();}parts.push(value);}
  return Buffer.concat(parts);
}
const signed=(spki,message,signature)=>verify('sha256',Buffer.from(message),createPublicKey({key:Buffer.from(spki,'base64'),format:'der',type:'spki'}),Buffer.from(signature,'base64'));
export default {async fetch(req,env){
  const url=new URL(req.url);
  if(req.method!=='POST'||url.protocol!=='https:'||url.host!=='rpc.neiropay.app'||url.search||!['/challenge','/enroll','/status','/'].includes(url.pathname))return reply(404,'Unknown route');
  const payer=req.headers.get('NPN-Payer');
  try{keybytes(payer);}catch{return reply(403,'Device proof required');}
  const bucket=['/','/status'].includes(url.pathname)?env.TRAFFIC:env.ENROLLMENT;
  if(!(await bucket.limit({key:req.headers.get('CF-Connecting-IP')||'unknown'})).success)return reply(429,'Try again later');
  return env.DEVICES.get(env.DEVICES.idFromName(payer)).fetch(req);
}};
// Service-binding only. The caller cannot supply an RPC method, account or upstream URL.
export class ListingRegistry extends WorkerEntrypoint {
  async listed(payer,url){
    keybytes(payer);
    const device=this.env.DEVICES.get(this.env.DEVICES.idFromName(payer));
    if(!await device.enrolled())return false;
    if(!(await this.env.REGISTRY_LIMIT.limit({key:payer})).success)throw Error('Listing check busy');
    return isListed(payer,url,fetch,this.env.TRITON_MAINNET_RPC);
  }
}
export class Device extends DurableObject{
  constructor(ctx,env){super(ctx,env);this.sql=ctx.storage.sql;this.sql.exec('CREATE TABLE IF NOT EXISTS recent (nonce TEXT PRIMARY KEY, ts INTEGER NOT NULL)');}
  async enrolled(){
    const key=await this.ctx.storage.get('key');
    if(!key||key.until<=Date.now())return false;
    const trust=await trustData();
    return !key.serials.some(s=>Object.hasOwn(trust.revoked,s));
  }
  async fetch(req){
    const path=new URL(req.url).pathname,payer=req.headers.get('NPN-Payer'),store=this.ctx.storage;
    try{
      if(path==='/challenge'){
        const existing=await store.get('challenge');
        if(existing && existing.until>Date.now()+20000)return ok({challenge:existing.challenge});
        const challenge=random();await store.put('challenge',{challenge,until:Date.now()+90000});
        return ok({challenge});
      }
      const raw=await limitedBody(req,path==='/enroll'?65536:24000);
      if(path==='/enroll'){
        const b=JSON.parse(raw),saved=await store.get('challenge');
        if(!saved||saved.until<Date.now()||saved.challenge!==b.challenge)return reply(403,'Challenge expired');
        const key=await attest(b.chain,b.challenge,this.env.APP_SIGNER_SHA256,await trustData());
        const message='NPN device enrollment v1\n'+payer+'\n'+b.challenge+'\n'+key.spki;
        const operator=createPublicKey({format:'der',type:'spki',key:Buffer.concat([Buffer.from('302a300506032b6570032100','hex'),keybytes(payer)])});
        if(!signed(key.spki,message,b.proof)||!verify(null,Buffer.concat([Buffer.from([255]),Buffer.from(message)]),operator,Buffer.from(b.operator,'base64')))return reply(403,'Invalid enrollment');
        const accepted=await store.transaction(async tx=>{
          const latest=await tx.get('challenge');if(!latest||latest.challenge!==b.challenge||latest.until<Date.now())return false;
          await tx.delete('challenge');await tx.put('key',key);return true;
        });return accepted?ok({enrolled:true}):reply(403,'Expired enrollment');
      }
      const key=await store.get('key');if(!key||key.until<=Date.now())return reply(401,'Enrollment required');
      const nonce=req.headers.get('NPN-Nonce'),ts=Number(req.headers.get('NPN-Time')),sig=req.headers.get('NPN-Proof');
      if(!/^[a-f0-9]{32}$/.test(nonce||'')||!Number.isSafeInteger(ts)||Math.abs(Date.now()-ts)>45000||!sig||sig.length>128)return reply(403,'Invalid device proof');
      const hash=Buffer.from(await crypto.subtle.digest('SHA-256',raw)).toString('hex');
      if(!signed(key.spki,'NPN RPC v1\n'+payer+'\n'+ts+'\n'+nonce+'\n'+hash,sig))return reply(403,'Invalid device proof');
      const now=Date.now();this.sql.exec('DELETE FROM recent WHERE ts < ?',now-95000);
      if(this.sql.exec('SELECT nonce FROM recent WHERE nonce=?',nonce).toArray().length)return reply(403,'Repeated request');
      if(this.sql.exec('SELECT count(*) AS n FROM recent WHERE ts>?',now-60000).one().n>=180){console.warn('Device RPC rate limit');return reply(429,'Device rate limit');}
      this.sql.exec('INSERT INTO recent VALUES(?,?)',nonce,now);
      const trust=await trustData();if(key.serials.some(s=>Object.hasOwn(trust.revoked,s)))return reply(403,'Device credential revoked');
      if(path==='/status')return ok({enrolled:true});
      const b=normalizeRequest(JSON.parse(raw));
      const upstream=this.env.TRITON_MAINNET_RPC;
      if(!upstream)return reply(503,'Managed RPC unavailable');
      if(!allowed(b,payer,true)){
        console.warn('Device RPC policy rejected',diagnosticMethod(b));
        return reply(403,'Unsupported RPC request');
      }
      const full=allowed(b,payer,false)?false:await isListed(payer,'https://seeker.neiropay.com/'+payer,fetch,upstream);
      if(!allowed(b,payer,full))return reply(403,'RPC method unavailable for this listing');
      // Validate the configured cluster even for bootstrap calls. Never return an upstream URL or error body.
      if(this.checked!==upstream){
        const r=await this.upstream(upstream,{jsonrpc:'2.0',id:1,method:'getGenesisHash',params:[]});
        if(r.decoded.result!=='5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d')return reply(503,'Mainnet unavailable');
        this.checked=upstream;
      }
      const out=await this.upstream(upstream,b);
      if(out.decoded.error)console.warn('Device RPC provider error',diagnosticMethod(b),Number(out.decoded.error.code));
      return providerReply(out,b.id);
    }catch{return reply(path==='/enroll'?403:503,path==='/enroll'?'Device enrollment rejected':'Managed RPC unavailable');}
  }
  async upstream(url,body){
    const u=new URL(url);
    if(u.protocol!=='https:'||!['.rpcpool.com','.triton.one'].some(s=>u.hostname.endsWith(s)))throw Error();
    const res=await fetch(url,{method:'POST',redirect:'manual',headers:{'Content-Type':'application/json'},body:JSON.stringify(body),signal:AbortSignal.timeout(15000)});
    if(!res.ok){console.warn('Device RPC provider HTTP',diagnosticMethod(body),res.status);throw Error();}const text=(await limitedBody(res,2_000_000)).toString('utf8');
    return {text,decoded:JSON.parse(text)};
  }
}
