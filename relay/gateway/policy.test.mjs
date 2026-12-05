import test from 'node:test';
import assert from 'node:assert/strict';
import {allowed,normalizeRequest} from './policy.mjs';
const payer='11111111111111111111111111111111';
test('native SDK parameterless calls work before and after listing',()=>{
 const query=normalizeRequest({id:1,jsonrpc:'2.0',method:'getGenesisHash',params:null});
 for(const listed of [true,false])assert.equal(allowed(query,payer,listed),true);
 assert.deepEqual(query.params,[]);
});
test('unknown methods, batches and unrestricted unlisted transactions are denied',()=>{
 const rpc=(method,params)=>({jsonrpc:'2.0',id:1,method,params});
 for(const b of [[],rpc('getProgramAccounts',[]),rpc('sendTransaction',['invalid',{encoding:'base64'}]),rpc('getBalance',['someone else']),rpc('getMultipleAccounts',[Array(101).fill(payer)])])
  assert.equal(allowed(b,payer,false),false);
});

test('provider replies preserve u64 account data and hide provider errors',async()=>{
  const {providerReply}=await import('./policy.mjs');
  const wire='{"jsonrpc":"2.0","id":1,"result":{"value":{"rentEpoch":18446744073709551615}}}';
  assert.equal(await providerReply({text:wire,decoded:JSON.parse(wire)},1).text(),wire);
  const error={jsonrpc:'2.0',id:1,error:{code:-32002,message:'private provider details'}};
  assert.doesNotMatch(await providerReply({text:JSON.stringify(error),decoded:error},1).text(),/private provider/);
});
