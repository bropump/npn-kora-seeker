import test from 'node:test';
import assert from 'node:assert/strict';
import {generateKeyPairSync,sign} from 'node:crypto';
import {registerHooks} from 'node:module';
import {keybytes,keystring,recordAddress,attestationMessage,PROGRAM,MINT} from './record.mjs';
import {isListed} from './membership.mjs';

registerHooks({resolve(specifier,context,next) {
  if(specifier==='cloudflare:workers')return {url:'data:text/javascript,export class DurableObject {}',shortCircuit:true};
  return next(specifier,context);
}});
const {default:worker,OperatorRelay}=await import('./worker.js');
const {privateKey,publicKey}=generateKeyPairSync('ed25519');
const payer=keystring(publicKey.export({format:'der',type:'spki'}).subarray(-32));
const url='https://seeker.neiropay.com/'+payer;
const address=recordAddress(payer);
const genesis='5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d';
function account(overrides={}) {
  const terms=Buffer.from(JSON.stringify({v:6,operator:payer,payment:payer,url,mint:MINT,genesis,oracle:'Jupiter',price:{type:'free'},...overrides}));
  const buf=Buffer.alloc(733);
  buf[0]=1;keybytes(payer).copy(buf,1);buf.write('NEIRO069',33);
  buf.writeUInt16LE(terms.length,41);terms.copy(buf,43);
  sign(null,attestationMessage(address,genesis,terms),privateKey).copy(buf,43+terms.length);
  return {owner:PROGRAM,executable:false,lamports:4373880,data:[buf.toString('base64'),'base64']};
}
const rpc=value=>async (_endpoint,opts)=>{
  assert.deepEqual(JSON.parse(opts.body).params,[address,{commitment:'finalized',encoding:'base64'}]);
  return Response.json({jsonrpc:'2.0',id:1,result:{context:{slot:1},value}});
};
test('only the signed mainnet listing for this URL and payer passes',async()=>{
  assert.equal(await isListed(payer,url,rpc(account())),true);
  const tampered=account(),bytes=Buffer.from(tampered.data[0],'base64');
  bytes[43]^=1;tampered.data[0]=bytes.toString('base64');
  for(const record of [null,account({url:url+'/other'}),account({genesis:payer}),account({payment:MINT}),
    {...account(),owner:payer},{...account(),lamports:0},tampered]){
    assert.equal(await isListed(payer,url,rpc(record)),false);
  }
});
test('join enables the route and leave immediately denies new requests before relay allocation',async t=>{
  let value=null, lookups=0, unavailable=false;
  t.mock.method(globalThis,'fetch',async (...args)=>unavailable?new Response(null,{status:503}):rpc(value)(...args));
  const env={LIMIT:{limit:async()=>({success:true})},RELAY:{
    idFromName:()=>{lookups++;return payer;},get:()=>({fetch:()=>new Response('admitted')})}};
  const post=()=>worker.fetch(new Request(url,{method:'POST'}),env);
  const connect=()=>worker.fetch(new Request('https://seeker.neiropay.com/connect/'+payer,{headers:{Upgrade:'websocket'}}),env);
  assert.equal((await connect()).status,404);assert.equal((await post()).status,404);assert.equal(lookups,0);
  value=account();assert.equal((await post()).status,200);assert.equal((await connect()).status,200);
  value=null;assert.equal((await post()).status,404);assert.equal((await connect()).status,404);
  const d={ready:true,payer,publicUrl:url};
  let closed=false;
  const ws={deserializeAttachment:()=>d,serializeAttachment:()=>{},close:()=>{closed=true;},get readyState(){return closed?3:1;}};
  await OperatorRelay.prototype.alarm.call({env:{},ctx:{getWebSockets:()=>[ws],storage:{}}});
  assert.equal(closed,true);
  unavailable=true;assert.equal((await post()).status,503);assert.equal((await connect()).status,503);
  assert.equal(lookups,2);
});

test('rejects a configured RPC on another chain',async()=>{
  await assert.rejects(isListed(payer,url,async()=>Response.json({id:1,result:payer}),'https://registry.invalid'),/mainnet/);
});

test('throttled registry keeps an admitted socket through retry, then enforces removal',async t=>{
  let limited=true, value=account(), closed=false, alarm=0;
  let attachment={ready:true,payer,publicUrl:url,verifiedAt:Date.now(),nextCheck:0};
  t.mock.method(globalThis,'fetch',async (...args)=>limited?new Response(null,{status:429}):rpc(value)(...args));
  const ws={deserializeAttachment:()=>attachment,serializeAttachment:d=>{attachment=d;},close:()=>{closed=true;},get readyState(){return closed?3:1;}};
  const relay={env:{},ctx:{getWebSockets:()=>[ws],storage:{setAlarm:async when=>{alarm=when;}}}};
  await OperatorRelay.prototype.alarm.call(relay);assert.equal(closed,false);assert.ok(alarm>Date.now());
  limited=false;attachment.nextCheck=0;
  await OperatorRelay.prototype.alarm.call(relay);assert.equal(closed,false);assert.ok(attachment.verifiedAt>0);
  value=null;attachment.nextCheck=0;
  await OperatorRelay.prototype.alarm.call(relay);assert.equal(closed,true);
});
test('a sustained registry outage eventually expires an idle socket',async t=>{
  t.mock.method(globalThis,'fetch',async()=>new Response(null,{status:503}));
  let closed=false;
  const ws={deserializeAttachment:()=>({ready:true,payer,publicUrl:url,verifiedAt:Date.now()-300001}),serializeAttachment:()=>{},close:()=>{closed=true;},get readyState(){return closed?3:1;}};
  await OperatorRelay.prototype.alarm.call({env:{},ctx:{getWebSockets:()=>[ws],storage:{}}});
  assert.equal(closed,true);
});
