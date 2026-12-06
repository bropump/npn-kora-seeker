import {Buffer} from 'node:buffer';
import {createHash} from 'node:crypto';
import {ed25519} from '@noble/curves/ed25519.js';
import {keybytes,keystring,recordAddress,MINT} from '../cloudflare/record.mjs';

const reads=new Set(['getGenesisHash','getVersion','getHealth','getSlot','getLatestBlockhash','getBlockHeight','getBalance','getAccountInfo','getMultipleAccounts','getTokenAccountBalance','getTokenSupply','getFeeForMessage','getMinimumBalanceForRentExemption','getSignatureStatuses','getSignaturesForAddress','getTransaction','getTokenAccountsByOwner','isBlockhashValid','getEpochInfo','getRecentPrioritizationFees']);
const programs=['11111111111111111111111111111111','TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA','ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL','recr1L3PCGKLbckBqMNcJhuuyU1zgo8nBhfLVsJNwr5'].map(keybytes);
const raydium=keybytes('675kPX9MHTjS2zt1qfr1NYHuzeLXfQM9H24wFSUt1Mp8');
const swapPool=keybytes('HvAqakZgurMR2br1eGWPU6EeFcxzmeW8n6Mn7ejEf3DV');
const SIG_RE=/^[1-9A-HJ-NP-Za-km-z]{64,88}$/;

function isPubkey(value){
  try{keybytes(value);return true;}catch{return false;}
}
function isPlainObject(value){
  return value!==null && typeof value==='object' && !Array.isArray(value);
}

export function feeAccount(payer){
  for(let bump=255;bump>=0;bump--){
    const digest=createHash('sha256').update(Buffer.concat([keybytes(payer),programs[1],keybytes(MINT),Buffer.from([bump]),programs[2],Buffer.from('ProgramDerivedAddress')])).digest();
    try{ed25519.Point.fromBytes(digest,true);}catch{return keystring(digest);}
  }
  throw Error('Cannot derive token account');
}

function readCompactU16(buf,state){
  let v=0;
  for(let shift=0;shift<=14;shift+=7){
    if(state.i>=buf.length)return null;
    const b=buf[state.i++];
    if(shift===14 && b>3)return null;
    v|=(b&0x7f)<<shift;
    if((b&0x80)===0){
      if(shift>0 && b===0)return null;
      return v;
    }
  }
  return null;
}

// Extracts accountKeys[0] (fee payer) from Legacy and Versioned v0 base64 transactions.
export function txFeePayer(encoded){
  if(typeof encoded!=='string'||encoded.length===0||encoded.length>1644||!/^[A-Za-z0-9+/]+={0,2}$/.test(encoded))return null;
  const buf=Buffer.from(encoded,'base64');
  if(buf.length<1||buf.length>1232)return null;
  const state={i:0};
  const sigCount=readCompactU16(buf,state);
  if(sigCount===null||sigCount<1||sigCount>19)return null;
  state.i+=sigCount*64;
  if(state.i>=buf.length)return null;
  if((buf[state.i]&0x80)!==0){
    if((buf[state.i]&0x7f)!==0)return null;
    state.i+=1;
  }
  if(state.i+3>buf.length)return null;
  const numRequiredSignatures=buf[state.i];
  state.i+=3;
  if(numRequiredSignatures<1||numRequiredSignatures>sigCount)return null;
  const keyCount=readCompactU16(buf,state);
  if(keyCount===null||keyCount<1||keyCount>64)return null;
  if(state.i+32>buf.length)return null;
  try{
    return keystring(buf.subarray(state.i,state.i+32));
  }catch{
    return null;
  }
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

function validTxOptions(method,opts,listed){
  if(!isPlainObject(opts) || opts.encoding!=='base64')return false;
  if(method==='simulateTransaction'){
    if(!listed && opts.replaceRecentBlockhash)return false;
    if(opts.accounts!==undefined){
      if(!isPlainObject(opts.accounts) || !Array.isArray(opts.accounts.addresses))return false;
      const limit=listed?16:4;
      if(opts.accounts.addresses.length>limit || !opts.accounts.addresses.every(isPubkey))return false;
    }
  }
  return true;
}

export function allowed(body,payer,listed){
  if(!isPlainObject(body) || body.jsonrpc!=='2.0'||!Number.isSafeInteger(body.id)||!Array.isArray(body.params))return false;
  const p=body.params;
  if(body.method==='sendTransaction'||body.method==='simulateTransaction'){
    return p.length===2 && validTxOptions(body.method,p[1],listed) &&
      txFeePayer(p[0])===payer && (listed||bootstrapWire(p[0],payer));
  }
  if(!reads.has(body.method))return false;
  if(p.length>2)return false;
  if(['getGenesisHash','getVersion','getHealth'].includes(body.method))return p.length===0;
  if(['getSlot','getLatestBlockhash','getBlockHeight','getEpochInfo','getRecentPrioritizationFees'].includes(body.method)){
    if(!listed && ['getEpochInfo','getRecentPrioritizationFees'].includes(body.method))return false;
    return p.length<=1;
  }
  if(body.method==='getMultipleAccounts'){
    return Array.isArray(p[0]) && p[0].length>0 && p[0].length<=(listed?100:4) &&
      p[0].every(isPubkey) && (listed||p[0].includes(payer));
  }
  if(body.method==='getAccountInfo'){
    if(!isPubkey(p[0]))return false;
    return listed || [payer,MINT,recordAddress(payer),feeAccount(payer)].includes(p[0]);
  }
  if(body.method==='getBalance'){
    return isPubkey(p[0]) && (listed || p[0]===payer);
  }
  if(body.method==='getTokenSupply'||body.method==='getTokenAccountBalance'){
    return listed && isPubkey(p[0]);
  }
  if(body.method==='getMinimumBalanceForRentExemption'){
    return Number.isSafeInteger(p[0]) && p[0]>=0 && p[0]<=10_000_000;
  }
  if(body.method==='getFeeForMessage'){
    return typeof p[0]==='string' && p[0].length>0 && p[0].length<=1644;
  }
  if(body.method==='isBlockhashValid'){
    return isPubkey(p[0]);
  }
  if(body.method==='getTransaction'){
    return listed && typeof p[0]==='string' && SIG_RE.test(p[0]);
  }
  if(body.method==='getSignaturesForAddress'){
    if(!isPubkey(p[0]) || (!listed && p[0]!==payer))return false;
    if(!isPlainObject(p[1]) || !Number.isInteger(p[1].limit) || p[1].limit<=0 || p[1].limit>100)return false;
    if(p[1].before!==undefined && (typeof p[1].before!=='string' || !SIG_RE.test(p[1].before)))return false;
    if(p[1].until!==undefined && (typeof p[1].until!=='string' || !SIG_RE.test(p[1].until)))return false;
    return true;
  }
  if(body.method==='getSignatureStatuses'){
    return Array.isArray(p[0]) && p[0].length>0 && p[0].length<=64 && p[0].every(s=>typeof s==='string' && SIG_RE.test(s));
  }
  if(body.method==='getTokenAccountsByOwner'){
    return isPubkey(p[0]) && (listed||p[0]===payer) && isPlainObject(p[1]) && p[1].mint===MINT;
  }
  return false;
}

// JSON.stringify rounds Solana u64 values above 2^53. Preserve successful wire bytes.
export function providerReply({text,decoded},id){
  const headers={'Cache-Control':'no-store','Content-Type':'application/json','X-Content-Type-Options':'nosniff'};
  if(decoded?.id!==id || decoded.jsonrpc!=='2.0')return Response.json({error:'Invalid upstream response'},{status:503,headers});
  if(decoded.error)return Response.json({jsonrpc:'2.0',id,error:{code:Number(decoded.error.code)||-32000,message:'Solana RPC rejected this request'}},{headers});
  if(!Object.hasOwn(decoded,'result')||Object.keys(decoded).some(k=>!['result','id','jsonrpc'].includes(k)))
    return Response.json({error:'Invalid upstream response'},{status:503,headers});
  return new Response(text,{headers});
}
