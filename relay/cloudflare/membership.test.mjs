import test from 'node:test';
import assert from 'node:assert/strict';
import {generateKeyPairSync,sign} from 'node:crypto';
import {keybytes,keystring,recordAddress,attestationMessage,PROGRAM,MINT} from './record.mjs';
import {isListed,invalidateListing,resetListingCache} from './membership.mjs';

const {privateKey,publicKey}=generateKeyPairSync('ed25519');
const payer=keystring(publicKey.export({format:'der',type:'spki'}).subarray(-32));
const url='https://seeker.neiropay.com/'+payer;
const endpoint='https://unit.rpcpool.com/test';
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
  if(JSON.parse(opts.body).method==='getGenesisHash')return Response.json({id:1,result:genesis});
  assert.deepEqual(JSON.parse(opts.body).params,[address,{commitment:'finalized',encoding:'base64'}]);
  return Response.json({jsonrpc:'2.0',id:1,result:{context:{slot:1},value}});
};

test('only the signed mainnet listing for this URL and payer passes',async()=>{
  assert.equal(await isListed(payer,url,rpc(account()),endpoint),true);
  const tampered=account(),bytes=Buffer.from(tampered.data[0],'base64');
  bytes[43]^=1;tampered.data[0]=bytes.toString('base64');
  for(const record of [null,account({url:url+'/other'}),account({genesis:payer}),account({payment:MINT}),
    {...account(),owner:payer},{...account(),lamports:0},tampered]){
    assert.equal(await isListed(payer,url,rpc(record),endpoint),false);
  }
});
test('rejects a configured RPC on another chain',async()=>{
  await assert.rejects(isListed(payer,url,async()=>Response.json({id:1,result:payer}),'https://wrong.rpcpool.com'),/mainnet/);
});

test('registry requires Triton and never retries a public provider',async()=>{
  resetListingCache();
  let reads=0;
  const offline=async url=>{assert.equal(url,endpoint);reads++;throw Error('offline');};
  await assert.rejects(isListed(payer,url,offline,undefined),/Triton/);
  await assert.rejects(isListed(payer,url,offline,'https://public.invalid'),/Triton/);
  assert.equal(reads,0);
  await assert.rejects(isListed(payer,url,offline,endpoint),/offline/);
  assert.equal(reads,1);
});

test('isListed caches genesis, coalesces concurrent calls, caches positive TTL, and invalidates immediately',async()=>{
  resetListingCache();
  let genesisReads=0, accountReads=0, present=true;
  const delayedRpc=async (_ep,opts)=>{
    await new Promise(r=>setTimeout(r,20));
    const body=JSON.parse(opts.body);
    if(body.method==='getGenesisHash'){genesisReads++;return Response.json({id:1,result:genesis});}
    accountReads++;
    return Response.json({jsonrpc:'2.0',id:1,result:{context:{slot:1},value:present?account():null}});
  };
  const results=await Promise.all(Array.from({length:6},()=>isListed(payer,url,delayedRpc,endpoint,{cacheMs:5000})));
  assert.deepEqual(results,Array(6).fill(true));
  assert.equal(genesisReads,1,'concurrent callers share 1 getGenesisHash');
  assert.equal(accountReads,1,'concurrent callers share 1 getAccountInfo');

  // Positive TTL hit makes 0 RPC calls
  assert.equal(await isListed(payer,url,delayedRpc,endpoint,{cacheMs:5000}),true);
  assert.equal(accountReads,1);

  // Invalidate immediately forces recheck; negative result is never cached
  present=false;
  invalidateListing(payer);
  assert.equal(await isListed(payer,url,delayedRpc,endpoint,{cacheMs:5000}),false);
  assert.equal(accountReads,2);
  present=true;
  assert.equal(await isListed(payer,url,delayedRpc,endpoint,{cacheMs:5000}),true);
  assert.equal(accountReads,3);
  assert.equal(genesisReads,1);
  resetListingCache();
});
