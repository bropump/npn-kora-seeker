import {DurableObject,WorkerEntrypoint} from 'cloudflare:workers';
import {Buffer} from 'node:buffer';
import {verify,createPublicKey,createHmac,timingSafeEqual} from 'node:crypto';
import {attest,trustData} from './attest.mjs';
import {allowed,normalizeRequest,providerReply} from './policy.mjs';
import {isListed} from '../cloudflare/membership.mjs';
import {keybytes} from '../cloudflare/record.mjs';

const SEC_HEADERS={'Cache-Control':'no-store','X-Content-Type-Options':'nosniff','Strict-Transport-Security':'max-age=31536000; includeSubDomains'};
const reply=(status,message)=>Response.json({error:message},{status,headers:SEC_HEADERS});
const ok=data=>Response.json(data,{headers:SEC_HEADERS});
const diagnosticMethod=b=>['simulateTransaction','sendTransaction','getMultipleAccounts','getAccountInfo','getFeeForMessage','getTokenAccountsByOwner','getLatestBlockhash','getTransaction'].includes(b?.method)?b.method:'other';
const random=()=>Buffer.from(crypto.getRandomValues(new Uint8Array(32))).toString('base64');
const envInt=(value,fallback)=>{const n=Number(value);return Number.isSafeInteger(n)&&n>0?n:fallback;};
const dayKey=ms=>new Date(ms).toISOString().slice(0,10);
const hourKey=ms=>new Date(ms).toISOString().slice(0,13);
const LISTED_CACHE_MS=20_000;
const SESSION_TTL_MS=900_000;
const RECENT_PRUNE_MS=10_000;
const MAINNET_GENESIS='5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d';
const GENESIS_CACHE_MS=3_600_000;

let checkedUpstream;
let checkedUpstreamUntil=0;

async function limitedBody(req,limit){
  const declared=Number(req.headers.get('content-length'));
  if(Number.isFinite(declared) && declared>limit)throw Error('Body too large');
  const reader=req.body?.getReader();if(!reader)throw Error();
  const parts=[];let size=0;
  while(true){const {value,done}=await reader.read();if(done)break;size+=value.length;if(size>limit){await reader.cancel();throw Error();}parts.push(value);}
  return Buffer.concat(parts);
}

const parseSpki=spki=>createPublicKey({key:Buffer.from(spki,'base64'),format:'der',type:'spki'});
const verifyWithKey=(keyObj,message,signature)=>verify('sha256',Buffer.from(message),keyObj,Buffer.from(signature,'base64'));
export function verifySessionProof(secret,message,signature){
  if(!secret || typeof signature!=='string' || signature.length===0 || signature.length>128 || !/^[A-Za-z0-9+/]+={0,2}$/.test(signature))return false;
  const expected=createHmac('sha256',secret).update(message).digest();
  const actual=Buffer.from(signature,'base64');
  if(actual.length!==expected.length)return false;
  return timingSafeEqual(actual,expected);
}

export default {async fetch(req,env){
  const url=new URL(req.url);
  const expectedHost=env.GATEWAY_HOST||'rpc.neiropay.app';
  if(req.method!=='POST'||url.protocol!=='https:'||url.host!==expectedHost||url.search||!['/challenge','/enroll','/status','/'].includes(url.pathname))return reply(404,'Unknown route');
  const contentType=req.headers.get('content-type')||'';
  if(!contentType.toLowerCase().startsWith('application/json'))return reply(415,'JSON content type required');
  const payer=req.headers.get('NPN-Payer');
  try{keybytes(payer);}catch{return reply(403,'Device proof required');}
  const ip=req.headers.get('CF-Connecting-IP')||'unknown';
  const bucket=['/','/status'].includes(url.pathname)?env.TRAFFIC:env.ENROLLMENT;
  if(!(await bucket.limit({key:ip})).success)return reply(429,'Try again later');
  if(url.pathname==='/challenge' && env.UNLISTED_TRAFFIC && !(await env.UNLISTED_TRAFFIC.limit({key:ip})).success)return reply(429,'Try again later');
  return env.DEVICES.get(env.DEVICES.idFromName(payer)).fetch(req);
}};

// Service-binding only. The caller cannot supply an RPC method, account or upstream URL.
export class ListingRegistry extends WorkerEntrypoint {
  async listed(payer,url){
    keybytes(payer);
    const device=this.env.DEVICES.get(this.env.DEVICES.idFromName(payer));
    const [isEnrolled,limit]=await Promise.all([
      device.enrolled(),
      this.env.REGISTRY_LIMIT.limit({key:payer}),
    ]);
    if(!isEnrolled)return false;
    if(!limit.success)throw Error('Listing check busy');
    return isListed(payer,url,fetch,this.env.TRITON_MAINNET_RPC);
  }
}

export class Device extends DurableObject{
  constructor(ctx,env){
    super(ctx,env);
    this.sql=ctx.storage.sql;
    this.sql.exec('CREATE TABLE IF NOT EXISTS recent (nonce TEXT PRIMARY KEY, ts INTEGER NOT NULL, heavy INTEGER NOT NULL DEFAULT 0)');
    this.sql.exec('CREATE INDEX IF NOT EXISTS recent_ts ON recent(ts)');
    try{this.sql.exec('ALTER TABLE recent ADD COLUMN heavy INTEGER NOT NULL DEFAULT 0');}catch{}
    this.sql.exec('CREATE TABLE IF NOT EXISTS daily_usage (day TEXT PRIMARY KEY, total INTEGER NOT NULL DEFAULT 0, heavy INTEGER NOT NULL DEFAULT 0)');
    this.sql.exec('CREATE TABLE IF NOT EXISTS hourly_usage (hour TEXT PRIMARY KEY, total INTEGER NOT NULL DEFAULT 0)');
    this.cachedKey=undefined;
    this.verifySpki=undefined;
    this.verifyKeyObj=undefined;
    this.listedUntil=0;
    this.unlistedUntil=0;
    this.lastPrunedHour=undefined;
    this.lastRecentPrune=0;
    this.sessionSecret=null;
    this.sessionUntil=0;
  }
  clearSession(){
    this.sessionSecret=null;
    this.sessionUntil=0;
  }
  mintSession(key,now=Date.now()){
    const secret=Buffer.from(crypto.getRandomValues(new Uint8Array(32)));
    const until=Math.min(key.until,now+SESSION_TTL_MS);
    this.sessionSecret=secret;
    this.sessionUntil=until;
    return {sessionKey:secret.toString('base64'),sessionUntil:until};
  }
  allowCommunityBuilds(){
    return this.env.ALLOW_COMMUNITY_BUILDS==='true';
  }
  minVersionCode(){
    const v=Number(this.env.MIN_APP_VERSION_CODE||0);
    return Number.isSafeInteger(v)&&v>0?v:0;
  }
  quotasFor(tier){
    if(tier==='community'){
      return {
        unlisted:{
          rpm:envInt(this.env.COMMUNITY_UNLISTED_RPM,20),
          daily:envInt(this.env.COMMUNITY_UNLISTED_DAILY_LIMIT,200),
        },
        listed:{
          rpm:envInt(this.env.COMMUNITY_RPM,120),
          hourly:envInt(this.env.COMMUNITY_HOURLY_LIMIT,1500),
          daily:envInt(this.env.COMMUNITY_DAILY_LIMIT,10000),
          heavyRpm:envInt(this.env.COMMUNITY_HEAVY_RPM,15),
        },
      };
    }
    return {
      unlisted:{
        rpm:envInt(this.env.OFFICIAL_UNLISTED_RPM,60),
        daily:envInt(this.env.OFFICIAL_UNLISTED_DAILY_LIMIT,500),
      },
      listed:{
        rpm:envInt(this.env.OFFICIAL_RPM,180),
        hourly:envInt(this.env.OFFICIAL_HOURLY_LIMIT,3000),
        daily:envInt(this.env.OFFICIAL_DAILY_LIMIT,25000),
        heavyRpm:envInt(this.env.OFFICIAL_HEAVY_RPM,30),
      },
    };
  }
  pruneUsage(now,hour){
    if(this.lastPrunedHour===hour)return;
    this.sql.exec('DELETE FROM daily_usage WHERE day < ?',dayKey(now-3*86_400_000));
    this.sql.exec('DELETE FROM hourly_usage WHERE hour < ?',hourKey(now-48*3_600_000));
    this.lastPrunedHour=hour;
  }
  getDailyUsage(day){
    const rows=this.sql.exec('SELECT total, heavy FROM daily_usage WHERE day = ?',day).toArray();
    return rows.length?rows[0]:{total:0,heavy:0};
  }
  getHourlyUsage(hour){
    const rows=this.sql.exec('SELECT total FROM hourly_usage WHERE hour = ?',hour).toArray();
    return rows.length?rows[0].total:0;
  }
  async loadKey(){
    if(this.cachedKey===undefined)this.cachedKey=await this.ctx.storage.get('key')??null;
    const key=this.cachedKey;
    if(!key||key.until<=Date.now()){this.clearSession();return null;}
    if(key.tier==='community'){
      if(!this.allowCommunityBuilds()){this.clearSession();return null;}
    }else if((key.versionCode||0)<this.minVersionCode()){
      this.clearSession();
      return null;
    }
    return key;
  }
  keyObjectFor(spki){
    if(this.verifySpki!==spki){
      this.verifyKeyObj=parseSpki(spki);
      this.verifySpki=spki;
    }
    return this.verifyKeyObj;
  }
  async enrolled(){
    const key=await this.loadKey();
    if(!key)return false;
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
        const key=await attest(b.chain,b.challenge,this.env.APP_SIGNER_SHA256,await trustData(),{
          minVersionCode:this.minVersionCode(),
          allowCommunityBuilds:this.allowCommunityBuilds(),
        });
        const message='NPN device enrollment v1\n'+payer+'\n'+b.challenge+'\n'+key.spki;
        const operator=createPublicKey({format:'der',type:'spki',key:Buffer.concat([Buffer.from('302a300506032b6570032100','hex'),keybytes(payer)])});
        if(!verifyWithKey(parseSpki(key.spki),message,b.proof)||!verify(null,Buffer.concat([Buffer.from([255]),Buffer.from(message)]),operator,Buffer.from(b.operator,'base64')))return reply(403,'Invalid enrollment');
        const accepted=await store.transaction(async tx=>{
          const latest=await tx.get('challenge');if(!latest||latest.challenge!==b.challenge||latest.until<Date.now())return false;
          await tx.delete('challenge');await tx.put('key',key);return true;
        });
        if(accepted){
          this.cachedKey=key;
          this.verifySpki=undefined;
          this.verifyKeyObj=undefined;
          this.listedUntil=0;
          this.unlistedUntil=0;
          this.clearSession();
          const session=this.mintSession(key);
          return ok({enrolled:true,tier:key.tier||'official',...session});
        }
        return reply(403,'Expired enrollment');
      }
      const key=await this.loadKey();if(!key)return reply(401,'Enrollment required');
      const tier=key.tier==='community'?'community':'official';
      const quotas=this.quotasFor(tier);
      const nonce=req.headers.get('NPN-Nonce'),ts=Number(req.headers.get('NPN-Time')),sig=req.headers.get('NPN-Proof');
      if(!/^[a-f0-9]{32}$/.test(nonce||'')||!Number.isSafeInteger(ts)||Math.abs(Date.now()-ts)>45000||!sig||sig.length>128)return reply(403,'Invalid device proof');
      const hash=Buffer.from(await crypto.subtle.digest('SHA-256',raw)).toString('hex');
      const signedMessage='NPN RPC v1\n'+payer+'\n'+ts+'\n'+nonce+'\n'+hash;
      const useSession=req.headers.get('NPN-Session')==='1';
      if(useSession){
        if(!this.sessionSecret||Date.now()>=this.sessionUntil){
          this.clearSession();
          return reply(401,'Session expired');
        }
        if(!verifySessionProof(this.sessionSecret,signedMessage,sig))return reply(403,'Invalid device proof');
      }else{
        if(!verifyWithKey(this.keyObjectFor(key.spki),signedMessage,sig))return reply(403,'Invalid device proof');
      }
      const now=Date.now();
      const b=path==='/'?normalizeRequest(JSON.parse(raw)):null;
      const isHeavy=b?.method==='getTransaction';
      if(now-this.lastRecentPrune>=RECENT_PRUNE_MS){
        this.sql.exec('DELETE FROM recent WHERE ts < ?',now-95000);
        this.lastRecentPrune=now;
      }
      if(this.sql.exec('SELECT 1 FROM recent WHERE nonce=?',nonce).toArray().length)return reply(403,'Repeated request');
      const minCount=this.sql.exec('SELECT count(*) AS n FROM recent WHERE ts>?',now-60000).one().n;
      if(minCount>=quotas.listed.rpm){console.warn('Device RPC rate limit',tier,'rpm');return reply(429,'Device rate limit');}
      const heavyMinCount=isHeavy?this.sql.exec('SELECT count(*) AS n FROM recent WHERE ts>? AND heavy=1',now-60000).one().n:0;
      if(isHeavy && heavyMinCount>=quotas.listed.heavyRpm){console.warn('Device RPC heavy rate limit',tier);return reply(429,'Device rate limit');}
      this.sql.exec('INSERT INTO recent (nonce, ts, heavy) VALUES (?, ?, ?)',nonce,now,isHeavy?1:0);
      const trust=await trustData();if(key.serials.some(s=>Object.hasOwn(trust.revoked,s))){this.clearSession();return reply(403,'Device credential revoked');}
      if(path==='/status'){
        if(!useSession){
          const session=(this.sessionSecret && now<this.sessionUntil-60_000)
            ? {sessionKey:this.sessionSecret.toString('base64'),sessionUntil:this.sessionUntil}
            : this.mintSession(key,now);
          return ok({enrolled:true,tier,...session});
        }
        return ok({enrolled:true,tier});
      }
      const upstream=this.env.TRITON_MAINNET_RPC;
      if(!upstream)return reply(503,'Managed RPC unavailable');
      if(!allowed(b,payer,true)){
        console.warn('Device RPC policy rejected',diagnosticMethod(b));
        return reply(403,'Unsupported RPC request');
      }
      const day=dayKey(now),hour=hourKey(now);
      this.pruneUsage(now,hour);
      const needsListing=!allowed(b,payer,false);
      const preDaily=this.getDailyUsage(day);
      const exceedsUnlisted=minCount>=quotas.unlisted.rpm || preDaily.total>=quotas.unlisted.daily;
      let full=this.listedUntil>now;
      if(!full && (needsListing || (exceedsUnlisted && this.unlistedUntil<=now))){
        full=await isListed(payer,'https://seeker.neiropay.com/'+payer,fetch,upstream);
        if(full){
          this.listedUntil=now+LISTED_CACHE_MS;
          this.unlistedUntil=0;
        }else{
          this.listedUntil=0;
          this.unlistedUntil=now+LISTED_CACHE_MS;
        }
      }
      if(!allowed(b,payer,full))return reply(403,'RPC method unavailable for this listing');
      if(!full && this.env.UNLISTED_TRAFFIC){
        const ip=req.headers.get('CF-Connecting-IP')||'unknown';
        if(!(await this.env.UNLISTED_TRAFFIC.limit({key:ip})).success)return reply(429,'Try again later');
      }
      const active=full?quotas.listed:quotas.unlisted;
      const curDaily=this.getDailyUsage(day);
      const curHourly=this.getHourlyUsage(hour);
      if(minCount>=active.rpm){console.warn('Device RPC rate limit',tier,full?'listed':'unlisted','rpm');return reply(429,'Device rate limit');}
      if(active.hourly && curHourly>=active.hourly){console.warn('Device RPC hourly limit',tier);return reply(429,'Device hourly limit');}
      if(curDaily.total>=active.daily){console.warn('Device RPC daily limit',tier,full?'listed':'unlisted');return reply(429,'Device daily limit');}
      this.sql.exec('INSERT INTO daily_usage (day, total, heavy) VALUES (?, 1, ?) ON CONFLICT(day) DO UPDATE SET total = total + 1, heavy = heavy + ?',day,isHeavy?1:0,isHeavy?1:0);
      this.sql.exec('INSERT INTO hourly_usage (hour, total) VALUES (?, 1) ON CONFLICT(hour) DO UPDATE SET total = total + 1',hour);
      // Validate the configured cluster even for bootstrap calls. Never return an upstream URL or error body.
      if(checkedUpstream!==upstream || now>=checkedUpstreamUntil){
        const r=await this.upstream(upstream,{jsonrpc:'2.0',id:1,method:'getGenesisHash',params:[]});
        if(r.decoded.result!==MAINNET_GENESIS)return reply(503,'Mainnet unavailable');
        checkedUpstream=upstream;
        checkedUpstreamUntil=now+GENESIS_CACHE_MS;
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
    if(!res.ok){console.warn('Device RPC provider HTTP',diagnosticMethod(body),res.status);throw Error();}
    const text=(await limitedBody(res,2_000_000)).toString('utf8');
    return {text,decoded:JSON.parse(text)};
  }
}
