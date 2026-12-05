import {Buffer} from 'node:buffer';
import {createHash} from 'node:crypto';
import {ed25519} from '@noble/curves/ed25519.js';
import {keybytes,keystring,recordAddress,MINT} from '../cloudflare/record.mjs';

const reads=new Set(['getGenesisHash','getVersion','getHealth','getSlot','getLatestBlockhash','getBlockHeight','getBalance','getAccountInfo','getMultipleAccounts','getTokenAccountBalance','getTokenSupply','getFeeForMessage','getMinimumBalanceForRentExemption','getSignatureStatuses','getSignaturesForAddress','getTransaction','getTokenAccountsByOwner','isBlockhashValid','getEpochInfo','getRecentPrioritizationFees']);
const programs=['11111111111111111111111111111111','TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA','ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL','recr1L3PCGKLbckBqMNcJhuuyU1zgo8nBhfLVsJNwr5'].map(keybytes);
const raydium=keybytes('675kPX9MHTjS2zt1qfr1NYHuzeLXfQM9H24wFSUt1Mp8');
const swapPool=keybytes('HvAqakZgurMR2br1eGWPU6EeFcxzmeW8n6Mn7ejEf3DV');
export function feeAccount(payer){
  for(let bump=255;bump>=0;bump--){
    const digest=createHash('sha256').update(Buffer.concat([keybytes(payer),programs[1],keybytes(MINT),Buffer.from([bump]),programs[2],Buffer.from('ProgramDerivedAddress')])).digest();
    try{ed25519.Point.fromBytes(digest,true);}catch{return keystring(digest);}
  }
  throw Error('Cannot derive token account');
}
// Unlisted devices can submit their own setup, exit and basic wallet transactions.
function bootstrapWire(encoded,payer){
  if(typeof encoded!=='string'||encoded.length>1644)return false;
  const buf=Buffer.from(encoded,'base64');
  if(buf.length<139||buf.length>1232||buf[0]!==1||buf[65]!==1)return false;
  let i=68;
  function take(n){if(n<0||i+n>buf.length)throw Error();const v=buf.subarray(i,i+n);i+=n;return v;}
  function len(){let v=0;for(let shift=0;shift<=14;shift+=7){let b=take(1)[0];v|=(b&127)<<shift;if(!(b&128))return v;}throw Error();}
  try{
    const count=len();if(count>36)return false;
    const keys=Array.from({length:count},()=>take(32));
    if(!keys.length || !keys[0].equals(keybytes(payer)))return false;
    take(32);const n=len();if(!n||n>12)return false;
    for(let j=0;j<n;j++){
      const prog=keys[take(1)[0]],accounts=take(len()),data=take(len());
      if(!prog||accounts.some(idx=>idx>=count))return false;
      if(programs.some(p=>p.equals(prog)))continue;
      if(!prog.equals(raydium)||data.length!==17||data[0]!==16||accounts.length!==8||
        !keys[accounts[1]].equals(swapPool)||accounts[7]!==0||
        !keys[accounts[5]].equals(keybytes(feeAccount(payer))))return false;
    }
    return i===buf.length;
  }catch{return false;}
}
export function normalizeRequest(body){
  // Solana's Rust RPC client encodes a parameterless request as JSON null.
  if(body && typeof body==='object' && !Array.isArray(body) && body.params==null)body.params=[];
  return body;
}
export function allowed(body,payer,listed){
  if(!body || body.jsonrpc!=='2.0'||!Number.isSafeInteger(body.id)||!Array.isArray(body.params))return false;
  const p=body.params;
  if(['sendTransaction','simulateTransaction'].includes(body.method))return p[1]?.encoding==='base64' && typeof p[0]==='string' && p[0].length<=1644 && (listed||bootstrapWire(p[0],payer));
  if(!reads.has(body.method))return false;
  if(body.method==='getMultipleAccounts')return Array.isArray(p[0]) && p[0].length<=(listed?100:4) && (listed||p[0].includes(payer));
  if(!listed && body.method==='getAccountInfo')return [payer,MINT,recordAddress(payer),feeAccount(payer)].includes(p[0]);
  if(!listed && body.method==='getBalance')return p[0]===payer;
  if(!listed && ['getEpochInfo','getRecentPrioritizationFees','getTokenSupply','getTokenAccountBalance'].includes(body.method))return false;
  if(!listed && body.method==='getTransaction')return false;
  if(body.method==='getSignaturesForAddress')return (listed||p[0]===payer)&&Number.isInteger(p[1]?.limit)&&p[1].limit>0&&p[1].limit<=100;
  if(body.method==='getSignatureStatuses')return Array.isArray(p[0])&&p[0].length<=64;
  if(body.method==='getTokenAccountsByOwner')return (listed||p[0]===payer)&&p[1]?.mint===MINT;
  return true;
}

// JSON.stringify rounds Solana u64 values above 2^53. Preserve successful wire bytes.
export function providerReply({text,decoded},id){
  const headers={'Cache-Control':'no-store','Content-Type':'application/json'};
  if(decoded?.id!==id || decoded.jsonrpc!=='2.0')return Response.json({error:'Invalid upstream response'},{status:503,headers});
  if(decoded.error)return Response.json({jsonrpc:'2.0',id,error:{code:Number(decoded.error.code)||-32000,message:'Solana RPC rejected this request'}},{headers});
  if(!Object.hasOwn(decoded,'result')||Object.keys(decoded).some(k=>!['result','id','jsonrpc'].includes(k)))
    return Response.json({error:'Invalid upstream response'},{status:503,headers});
  return new Response(text,{headers});
}
