import test from 'node:test';
import assert from 'node:assert/strict';
import {generateKeyPairSync,sign} from 'node:crypto';
import {once} from 'node:events';
import http from 'node:http';
import WebSocket from 'ws';
import {keystring} from './cloudflare/record.mjs';
import {createRelay} from './cloudflare/relay.mjs';

const key=generateKeyPairSync('ed25519');
const payer=keystring(key.publicKey.export({format:'der',type:'spki'}).subarray(-32));
const host='seeker.neiropay.com';
async function listen(server){
  server.listen(0,'127.0.0.1');
  await once(server,'listening');
  return server.address().port;
}
function post(port,host,path,body,headers={}){
  return new Promise((resolve,reject)=>{
    const req=http.request({hostname:'127.0.0.1',port,path,method:'POST',headers:{host,'content-type':'application/json',...headers}},res=>{
      const chunks=[];
      res.on('data',c=>chunks.push(c));
      res.on('end',()=>resolve({status:res.statusCode,body:JSON.parse(Buffer.concat(chunks))}));
    });
    req.on('error',reject);req.end(JSON.stringify(body));
  });
}
async function stop(server){const done=once(server,'close');server.close();await done;}

test('Seeker WebSocket, public RPC, replacement, listing removal and outage',async()=>{
  let listed=false;
  const registry={listed:async(p,url)=>{
    assert.equal(p,payer);assert.equal(url,'https://'+host+'/'+payer);
    if(listed===null)throw Error('unavailable');
    return listed;
  }};
  const server=createRelay({},registry);
  const port=await listen(server), clients=[];
  const open=()=>{const ws=new WebSocket('ws://127.0.0.1:'+port+'/connect/'+payer,{headers:{host}});clients.push(ws);return ws;};
  async function connect(signingKey){
    const ws=open();
    const [frame]=await once(ws,'message');
    const challenge=JSON.parse(frame);
    const msg=Buffer.concat([Buffer.from([255]),Buffer.from(['NeiroPayRelay/1','https://'+host,payer,challenge.nonce].join('\n'))]);
    ws.send(JSON.stringify({type:'auth',payer,payments:false,signature:sign(null,msg,signingKey).toString('base64')}));
    return ws;
  }
  const get=(method='getVersion')=>post(port,host,'/'+payer,{jsonrpc:'2.0',id:33,method,params:{}});
  try{
    assert.equal((await get()).status,404);
    const denied=open();
    const rejected=await once(denied,'unexpected-response');
    assert.equal(rejected[1].statusCode,404);
    denied.on('error',()=>{});denied.terminate();
    listed=true;
    const wrong=await connect(generateKeyPairSync('ed25519').privateKey);
    assert.equal((await once(wrong,'close'))[0],1008);
    const first=await connect(key.privateKey);assert.equal(JSON.parse((await once(first,'message'))[0]).type,'ready');
    const delivered=once(first,'message');
    const pending=get();await delivered;
    const ws=await connect(key.privateKey);assert.equal(JSON.parse((await once(ws,'message'))[0]).type,'ready');
    assert.equal((await pending).status,503);
    ws.on('message',raw=>{const m=JSON.parse(raw);ws.send(JSON.stringify({type:'reply',ticket:m.ticket,body:{jsonrpc:'2.0',id:m.body.id,result:'3'}}));});
    assert.equal((await get()).body.result,'3');
    assert.equal((await get('signTransaction')).body.error.code,-32601);
    listed=false;assert.equal((await get()).status,404);
    listed=null;assert.equal((await get()).status,503);
  }finally{for(const ws of clients)ws.terminate();await stop(server);}
});

test('Seeker relay makes 0 RPC calls while idle, on OPTIONS preflight, and on invalid JSON; invalidates on disconnect',async()=>{
  let checks=0, invalidations=0;
  const registry={
    listed:async()=>{checks++;return true;},
    invalidate:p=>{assert.equal(p,payer);invalidations++;},
  };
  const server=createRelay({},registry);
  const port=await listen(server), clients=[];
  try{
    const ws=new WebSocket('ws://127.0.0.1:'+port+'/connect/'+payer,{headers:{host}});
    clients.push(ws);
    const [frame]=await once(ws,'message');
    const challenge=JSON.parse(frame);
    const msg=Buffer.concat([Buffer.from([255]),Buffer.from(['NeiroPayRelay/1','https://'+host,payer,challenge.nonce].join('\n'))]);
    ws.send(JSON.stringify({type:'auth',payer,payments:true,signature:sign(null,msg,key.privateKey).toString('base64')}));
    assert.equal(JSON.parse((await once(ws,'message'))[0]).type,'ready');
    const checksAfterConnect=checks;
    assert.equal(checksAfterConnect,1);

    // Idle connected period makes 0 additional registry RPC calls
    await new Promise(r=>setTimeout(r,150));
    assert.equal(checks,checksAfterConnect,'expected 0 idle registry checks');

    // OPTIONS preflight makes 0 registry RPC calls
    const optStatus=await new Promise((resolve,reject)=>{
      const req=http.request({hostname:'127.0.0.1',port,path:'/'+payer,method:'OPTIONS',headers:{host}},res=>{res.resume();resolve(res.statusCode);});
      req.on('error',reject);req.end();
    });
    assert.equal(optStatus,204);
    assert.equal(checks,checksAfterConnect,'OPTIONS preflight must not query Solana RPC');

    // Unsupported JSON-RPC method makes 0 registry RPC calls
    assert.equal((await post(port,host,'/'+payer,{jsonrpc:'2.0',id:1,method:'getProgramAccounts'})).status,400);
    assert.equal(checks,checksAfterConnect,'unsupported method must not query Solana RPC');

    // Closing operator WebSocket immediately invalidates cached listing
    const closed=once(ws,'close');
    ws.close();
    await closed;
    await new Promise(r=>setTimeout(r,20));
    assert.equal(invalidations,1);
  }finally{for(const ws of clients)ws.terminate();await stop(server);}
});

test('stable server node checks both signatures and the current payer listing before serving', async()=>{
  const keys=()=>{const kp=generateKeyPairSync('ed25519');return {...kp,addr:keystring(kp.publicKey.export({format:'der',type:'spki'}).subarray(-32))};};
  const node=keys(),next=keys(),bad=keys();
  const url='https://'+host+'/n/'+node.addr;
  const listed=new Set([payer,next.addr]);
  const registry={listed:async(p,endpoint,scope)=>{
    assert.equal(endpoint,url);assert.match(scope,/^[A-Za-z0-9_-]{43}$/);
    return listed.has(p);
  }};
  const server=createRelay({},registry);
  const port=await listen(server), clients=[];
  async function login(p,walletKey,nodeKey=node) {
    const ws=new WebSocket('ws://127.0.0.1:'+port+'/connect/n/'+node.addr,{headers:{host}});
    clients.push(ws);
    const [frame]=await once(ws,'message');
    const proof=Buffer.concat([Buffer.from([255]),Buffer.from(['NPN-Relay/2','https://'+host,node.addr,p,JSON.parse(frame).nonce].join('\n'))]);
    const outcome=new Promise(resolve=>{
      ws.once('message',raw=>resolve(JSON.parse(raw).type));
      ws.once('close',()=>resolve('closed'));
    });
    ws.send(JSON.stringify({type:'auth',node:node.addr,payer:p,walletSignature:sign(null,proof,walletKey.privateKey).toString('base64'),
      nodeSignature:sign(null,proof,nodeKey.privateKey).toString('base64')}));
    const status=await outcome;
    if (status==='ready') ws.on('message',raw=>{const m=JSON.parse(raw);
      ws.send(JSON.stringify({type:'reply',ticket:m.ticket,body:{jsonrpc:'2.0',id:m.body.id,result:p}}));});
    return status;
  }
  const get=(method='getVersion')=>post(port,host,'/n/'+node.addr,{jsonrpc:'2.0',id:1,method});
  try {
    assert.equal(await login(payer,key),'ready');
    assert.equal(await login(next.addr,bad),'closed');
    assert.equal(await login(next.addr,next,bad),'closed');
    assert.equal((await get()).body.result,payer);
    assert.equal(await login(next.addr,next),'ready');
    assert.equal((await get()).body.result,next.addr);
    assert.equal((await get('estimateTransactionFee')).body.result,next.addr);
    listed.delete(next.addr);
    assert.equal((await get('estimateTransactionFee')).status,404);
    assert.equal((await get()).body.result,next.addr);
  } finally {for(const ws of clients)ws.terminate();await stop(server);}
});
