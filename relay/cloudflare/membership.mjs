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

const GENESIS_TTL_MS = 3_600_000;
const genesisCache = new Map();     // rpc -> untilMs
const genesisInFlight = new Map();  // rpc -> Promise<void>
const listingCache = new Map();     // `${rpc}\0${payer}\0${urlKey}` -> untilMs (positive hits only)
const listingInFlight = new Map();  // `${rpc}\0${payer}\0${urlKey}` -> Promise<boolean>

export function invalidateListing(payer) {
  const needle = `\0${payer}\0`;
  for (const key of listingCache.keys()) if (key.includes(needle)) listingCache.delete(key);
}

export function resetListingCache() {
  genesisCache.clear();
  genesisInFlight.clear();
  listingCache.clear();
  listingInFlight.clear();
}

async function ensureMainnetGenesis(rpc, rpcFetch) {
  const until = genesisCache.get(rpc) || 0;
  if (Date.now() < until) return;
  let pending = genesisInFlight.get(rpc);
  if (!pending) {
    pending = (async () => {
      if (await rpcCall(rpc, 'getGenesisHash', [], rpcFetch) !== MAINNET)
        throw Error('Expected Solana mainnet');
      genesisCache.set(rpc, Date.now() + GENESIS_TTL_MS);
    })().finally(() => { genesisInFlight.delete(rpc); });
    genesisInFlight.set(rpc, pending);
  }
  return pending;
}

// Verify the finalized SPL Record on mainnet. Coalesces concurrent checks for the
// same operator/URL and supports an optional short positive TTL cache (invalidated
// on disconnect). Negative results and errors are never cached.
export async function isListed(payer, publicUrl, rpcFetch, rpc, options = {}) {
  if (!rpc) throw Error('Triton registry endpoint required');
  const endpoint = new URL(rpc);
  if (endpoint.protocol !== 'https:' || !['.rpcpool.com', '.triton.one'].some(s => endpoint.hostname.endsWith(s)))
    throw Error('Triton registry endpoint required');

  const cacheMs = Number.isSafeInteger(options.cacheMs) && options.cacheMs > 0 ? options.cacheMs : 0;
  const urlKey = Array.isArray(publicUrl) ? publicUrl.join('|') : String(publicUrl);
  const key = `${rpc}\0${payer}\0${urlKey}`;
  const now = Date.now();
  if (cacheMs > 0) {
    const until = listingCache.get(key);
    if (until !== undefined) {
      if (until > now) return true;
      listingCache.delete(key);
    }
  }
  const existing = listingInFlight.get(key);
  if (existing) return existing;

  const job = (async () => {
    await ensureMainnetGenesis(rpc, rpcFetch);
    const address = recordAddress(payer);
    const result = await rpcCall(rpc, 'getAccountInfo', [address, {commitment: 'finalized', encoding: 'base64'}], rpcFetch);
    if (!Number.isSafeInteger(result?.context?.slot) || !Object.hasOwn(result, 'value')) throw Error('Incomplete registry response');
    const account = result.value;
    if (!account || !Number.isSafeInteger(account.lamports) || account.lamports <= 0) {
      listingCache.delete(key);
      return false;
    }
    let ok = false;
    try {
      const listing = readRecord(address, account, MAINNET);
      ok = listing.operator === payer && listing.payment === payer &&
        (Array.isArray(publicUrl) ? publicUrl.includes(listing.url) : listing.url === publicUrl);
    } catch {
      ok = false;
    }
    if (ok && cacheMs > 0) {
      if (listingCache.size >= 16_384) {
        const ts = Date.now();
        for (const [k, u] of listingCache) if (u <= ts) listingCache.delete(k);
        if (listingCache.size >= 16_384) listingCache.delete(listingCache.keys().next().value);
      }
      listingCache.set(key, Date.now() + cacheMs);
    } else {
      listingCache.delete(key);
    }
    return ok;
  })().finally(() => { listingInFlight.delete(key); });

  listingInFlight.set(key, job);
  return job;
}
