import {readRecord, recordAddress} from './record.mjs';

const MAINNET = '5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d';
const MAX_REGISTRY_BYTES = 65536;

async function readBoundedText(response) {
  const reader = response.body?.getReader();
  if (!reader) return response.text();
  const chunks = [];
  let total = 0;
  while (true) {
    const {value, done} = await reader.read();
    if (done) break;
    total += value.length;
    if (total > MAX_REGISTRY_BYTES) {
      await reader.cancel();
      throw Error('Registry response too large');
    }
    chunks.push(value);
  }
  const combined = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    combined.set(chunk, offset);
    offset += chunk.length;
  }
  return new TextDecoder('utf-8').decode(combined);
}

async function rpcCall(rpc,method,params,rpcFetch) {
  const response = await rpcFetch(rpc, {
    method: 'POST',
    redirect: 'manual',
    headers: {'Content-Type':'application/json','Cache-Control':'no-store'},
    body: JSON.stringify({jsonrpc:'2.0',id:1,method,params}),
    signal: AbortSignal.timeout(6000),
  });
  if (!response.ok) {
    console.warn('Registry HTTP status', response.status);
    throw Error('Registry unavailable');
  }
  const reply = JSON.parse(await readBoundedText(response));
  if (reply.error) console.warn('Registry RPC error', Number(reply.error.code));
  if (reply.error || reply.id !== 1 || !Object.hasOwn(reply,'result')) throw Error('Incomplete registry response');
  return reply.result;
}

let checkedRpc;
let checkedUntil=0;

// Check the finalized account for each admission and request. Caching a positive
// result here would keep a removed operator's URL working.
export async function isListed(payer,publicUrl,rpcFetch,rpc) {
  if(!rpc)throw Error('Triton registry endpoint required');
  const endpoint=new URL(rpc);
  if(endpoint.protocol!=='https:' || !['.rpcpool.com','.triton.one'].some(s=>endpoint.hostname.endsWith(s)))
    throw Error('Triton registry endpoint required');
  if (rpc !== checkedRpc || Date.now() >= checkedUntil) {
    if (await rpcCall(rpc,'getGenesisHash',[],rpcFetch) !== MAINNET)
      throw Error('Expected Solana mainnet');
    checkedRpc=rpc;
    checkedUntil=Date.now()+3600000;
  }
  const address=recordAddress(payer);
  const result=await rpcCall(rpc,'getAccountInfo',[address,{commitment:'finalized',encoding:'base64'}],rpcFetch);
  if (!Number.isSafeInteger(result?.context?.slot) || !Object.hasOwn(result,'value')) throw Error('Incomplete registry response');
  const account=result.value;
  if (!account || !Number.isSafeInteger(account.lamports) || account.lamports <= 0) return false;
  try {
    const listing = readRecord(address, account, MAINNET);
    return listing.operator === payer && listing.payment === payer && listing.url === publicUrl;
  } catch {
    return false;
  }
}
