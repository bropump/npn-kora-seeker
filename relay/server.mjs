import {Readable} from 'node:stream';
import {openDatabase} from './gateway/database.mjs';
import {Device,gatewayRequest,ListingRegistry} from './gateway/device.mjs';
import {clientIP,rateLimiter} from './http.mjs';
import {createRelay} from './cloudflare/relay.mjs';

export function createService(config,db) {
  const bucket=max=>{
    const limit=rateLimiter(max);
    return {limit:({key})=>Promise.resolve({success:limit(key)})};
  };
  const env={...config,TRAFFIC:bucket(600),ENROLLMENT:bucket(30),REGISTRY_LIMIT:bucket(180)};
  if(config.UNLISTED_IP_RPM){
    const value=Number(config.UNLISTED_IP_RPM);
    if(!Number.isSafeInteger(value)||value<1)throw Error('Invalid UNLISTED_IP_RPM');
    env.UNLISTED_TRAFFIC=bucket(value);
  }
  // Request state is per wallet. Session secrets expire in memory; keys, quotas
  // and consumed proofs survive process restarts in SQLite.
  const devices=new Map();
  function deviceFor(payer){
    let device=devices.get(payer);
    if(!device){
      if(devices.size>=16384)throw Error('Gateway is busy');
      device=new Device(db,payer,env);
      devices.set(payer,device);
    }
    device.lastUsed=Date.now();
    return device;
  }
  const registry=new ListingRegistry(env,deviceFor);
  async function gateway(req,res){
    const host=env.GATEWAY_HOST||'rpc.neiropay.app';
    if(!['/challenge','/enroll','/status','/'].includes(req.url)){
      res.writeHead(404);res.end();return;
    }
    const headers=new Headers();
    for(const [name,value] of Object.entries(req.headers))if(value)headers.set(name,String(value));
    headers.set('CF-Connecting-IP',clientIP(req));
    const init={method:req.method,headers};
    if(req.method==='POST'){init.body=Readable.toWeb(req);init.duplex='half';}
    const result=await gatewayRequest(new Request('https://'+host+req.url,init),env,deviceFor);
    res.writeHead(result.status,Object.fromEntries(result.headers));
    res.end(Buffer.from(await result.arrayBuffer()));
  }
  const server=createRelay(env,registry,gateway);
  const cleanup=setInterval(()=>{
    const now=Date.now();
    for(const [payer,device] of devices)if(now-device.lastUsed>20*60_000)devices.delete(payer);
    db.prepare('DELETE FROM challenges WHERE until < ?').run(now);
    db.prepare('DELETE FROM recent WHERE ts < ?').run(now-95_000);
    db.prepare('DELETE FROM daily_usage WHERE day < ?').run(new Date(now-3*86_400_000).toISOString().slice(0,10));
    db.prepare('DELETE FROM hourly_usage WHERE hour < ?').run(new Date(now-48*3_600_000).toISOString().slice(0,13));
  },60_000);
  cleanup.unref();
  server.once('close',()=>clearInterval(cleanup));
  return server;
}

if(import.meta.main){
  const filename=process.env.SEEKER_DB;
  if(!filename || filename===':memory:')throw Error('Set SEEKER_DB to a persistent local SQLite file');
  const db=openDatabase(filename);
  const server=createService(process.env,db);
  server.listen(Number(process.env.PORT||8790),'127.0.0.1');
}
