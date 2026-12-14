import {randomBytes,randomUUID,createPublicKey,verify} from 'node:crypto';
import {nodeRoute,nodeAuth} from './relay-v2.mjs';
import {WebSocketServer} from 'ws';
import {keybytes} from './record.mjs';
import {clientIP,json,rateLimiter,readBytes,serverFor} from '../http.mjs';

const bootstrap=new Set(['npnOperatorProof','getPayerSigner','getConfig','getVersion']);
const methods=new Set(["npnOperatorProof","signTransaction","signAndSendTransaction","getVersion","getConfig","getPayerSigner","getBlockhash","getSupportedTokens","estimateTransactionFee","liveness"]);
function legacyWallet(host){
  const m=/^op-([a-z2-7]{52})\.neiropay\.com$/.exec(host);if(!m)return;
  let acc=0,bits=0;const key=[];
  for(const c of m[1]){acc=(acc<<5)|"abcdefghijklmnopqrstuvwxyz234567".indexOf(c);bits+=5;if(bits>=8){bits-=8;key.push((acc>>bits)&255);acc&=(1<<bits)-1;}}
  if(acc!==0||key.length!==32)return;
  let n=0n;for(const byte of key)n=n*256n+BigInt(byte);let text="";
  while(n){text="123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"[Number(n%58n)]+text;n/=58n;}
  let zero=0;while(zero<32&&key[zero]===0)zero++;
  return {payer:"1".repeat(zero)+text,key:new Uint8Array(key)};
}

export function createRelay(env, registry) {
  const host=env.RELAY_HOST||'seeker.neiropay.com';
  const operators=new Set((env.OPERATORS||'').split(',').map(p=>p.trim()).filter(Boolean));
  const sessions=new Map(), slots=new Map();
  const limit=rateLimiter(60);
  const sockets=new WebSocketServer({noServer:true,maxPayload:262144,perMessageDeflate:false});
  function route(req, connect) {
    const hostname=req.headers.host;
    if(hostname===host){
      const node=nodeRoute(req.url,'https://'+host);
      if (node) return node.connect===connect ? {...node,url:node.publicUrl} : null;
      const pattern=connect ? /^\/connect\/([1-9A-HJ-NP-Za-km-z]{32,44})\/?$/ : /^\/([1-9A-HJ-NP-Za-km-z]{32,44})\/?$/;
      const payer=pattern.exec(req.url)?.[1];
      try{keybytes(payer);}catch{return null;}
      return {payer,sessionKey:payer,origin:'https://'+host,url:'https://'+host+'/'+payer};
    }
    const legacy=legacyWallet(hostname||'');
    if(!legacy || !operators.has(legacy.payer) || req.url!==(connect?'/connect':'/'))return null;
    return {payer:legacy.payer,sessionKey:legacy.payer,origin:'https://'+hostname,url:'https://'+hostname+'/'};
  }

  const server=serverFor(async (req,res)=>{
    const target=route(req,false);
    if (!target) return json(res,404,{error:'Unknown operator'});
    const {payer,url,sessionKey}=target;
    if (!limit(clientIP(req))) return json(res,429,{error:'Rate limited'});
    res.setHeader('access-control-allow-origin','*');
    if (target.node && req.method==='GET') return json(res,200,{protocol:'npn-relay/2',node:target.node,listingVersion:7});
    if (req.method==='OPTIONS') {
      res.writeHead(204,{'access-control-allow-methods':'POST, OPTIONS','access-control-allow-headers':'content-type'});
      return res.end();
    }
    if (req.method!=='POST') return json(res,405,{error:'Use JSON-RPC POST'});
    const bytes=await readBytes(req,64000);
    let body;
    try { body=JSON.parse(bytes); } catch {return json(res,400,{error:'Invalid JSON'});}
    if (body?.jsonrpc!=='2.0' || !methods.has(body.method) || !(Number.isSafeInteger(body.id)||typeof body.id==='string'))
      return json(res,400,{jsonrpc:'2.0',id:body?.id,error:{code:-32601,message:'Unsupported Kora method'}});
    if (!target.node && !await registry.listed(payer,url)) return json(res,404,{error:'No active mainnet listing'});
    const session=sessions.get(sessionKey);
    if (!session || session.url!==url) return json(res,503,{error:'Operator offline'});
    if (body.method==='npnOperatorProof' && !session.operatorProof) return json(res,200,{jsonrpc:'2.0',id:body.id,error:{code:-32601,message:'Operator proof method unavailable'}});
    if (session.inFlight>=12) return json(res,429,{error:'Operator busy'});
    session.inFlight++;
    try {
      if (target.node && !bootstrap.has(body.method) && !await registry.listed(session.payer,url,session.scope))
        return json(res,404,{error:'No active mainnet listing'});
      if (sessions.get(sessionKey)!==session || session.ws.readyState!==1) return json(res,503,{error:'Operator disconnected'});
      if (['signTransaction','signAndSendTransaction'].includes(body.method) && !session.payments)
        return json(res,200,{jsonrpc:'2.0',id:body.id,error:{code:-32601,message:'Public sponsorship disabled'}});
      const ticket=randomUUID();
      const reply=await new Promise(resolve=>{
        const finish=value=>{clearTimeout(timer);session.pending.delete(ticket);resolve(value);};
        const timer=setTimeout(()=>finish(null),105_000);
        session.pending.set(ticket,finish);
        session.ws.send(JSON.stringify({type:'request',ticket,body}),error=>{if(error)finish(null);});
      });
      if (reply?.jsonrpc!=='2.0' || reply.id!==body.id) return json(res,503,{error:'Operator disconnected or timed out'});
      json(res,200,reply);
    } finally {session.inFlight--;}
  });

  server.on('upgrade',async (req,socket,head)=>{
    socket.on('error',()=>socket.destroy());
    const target=route(req,true);
    const reject=status=>socket.end('HTTP/1.1 '+status+'\r\nConnection: close\r\nContent-Length: 0\r\n\r\n');
    if (!target || req.method!=='GET') return reject('404 Not Found');
    const {payer,origin,url,sessionKey}=target;
    if (!limit(clientIP(req)) || sockets.clients.size>=512 || (slots.get(sessionKey)||0)>=12) return reject('429 Too Many Requests');
    try {
      if(!target.node && !await registry.listed(payer,url))return reject('404 Not Found');
    }catch{return reject('503 Service Unavailable');}
    if(socket.destroyed)return;
    if(sockets.clients.size>=512 || (slots.get(sessionKey)||0)>=12)return reject('429 Too Many Requests');
    sockets.handleUpgrade(req,socket,head,ws=>{
      slots.set(sessionKey,(slots.get(sessionKey)||0)+1);
      const nonce=randomBytes(32).toString('base64url'), deadline=Date.now()+8000;
      const timer=setTimeout(()=>ws.terminate(),8000);
      const session={ws,url,payer,pending:new Map(),inFlight:0,payments:false,operatorProof:false};
      let authenticated=false;
      let authenticating=false;
      let alive=true;
      const heartbeat=setInterval(()=>{
        if (!alive) return ws.terminate();
        alive=false;ws.ping();
      },30_000);
      heartbeat.unref();
      ws.on('pong',()=>{alive=true;});
      ws.on('error',()=>ws.terminate());
      ws.on('close',()=>{
        clearTimeout(timer);clearInterval(heartbeat);
        const remaining=slots.get(sessionKey)-1;
        if (remaining) slots.set(sessionKey,remaining); else slots.delete(sessionKey);
        if (sessions.get(sessionKey)===session) {
          sessions.delete(sessionKey);
          registry.invalidate?.(session.payer);
        }
        for (const finish of session.pending.values()) finish(null);
      });
      ws.on('message',async(data,binary)=>{
        try {
          if (binary) throw Error();
          const msg=JSON.parse(data);
          if (!authenticated) {
            if (authenticating || Date.now()>deadline || msg.type!=='auth') throw Error();
            authenticating=true;
            if (target.node) {
              if (!nodeAuth(msg,target,nonce)) throw Error();
              session.scope=nonce;
            } else {
              if (Date.now()>deadline || msg.type!=='auth' || msg.payer!==payer || typeof msg.signature!=='string' || msg.signature.length!==88) throw Error();
              const publicKey=createPublicKey({key:Buffer.concat([Buffer.from('302a300506032b6570032100','hex'),keybytes(payer)]),type:'spki',format:'der'});
              const proof=Buffer.concat([Buffer.from([255]),Buffer.from(['NeiroPayRelay/1',origin,payer,nonce].join('\n'))]);
              if (!verify(null,proof,publicKey,Buffer.from(msg.signature,'base64'))) throw Error();
            }
            if (Date.now()>deadline || ws.readyState!==1) throw Error();
            session.payer=msg.payer;
            clearTimeout(timer);
            authenticated=true;
            session.payments=msg.payments===true;
            session.operatorProof=msg.operatorProof===true;
            const prev=sessions.get(sessionKey);
            if (prev) {
              registry.invalidate?.(prev.payer);
              prev.ws.terminate();
            }
            sessions.set(sessionKey,session);
            return ws.send(JSON.stringify({type:'ready'}));
          }
          if (sessions.get(sessionKey)!==session || msg.type!=='reply') throw Error();
          session.pending.get(msg.ticket)?.(msg.body);
        } catch {ws.close(1008,'Message rejected');}
      });
      ws.send(JSON.stringify({type:'challenge',nonce}));
    });
  });
  return server;
}
