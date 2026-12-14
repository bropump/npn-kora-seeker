import {isListed,invalidateListing} from './cloudflare/membership.mjs';
import {keybytes} from './cloudflare/record.mjs';
import {createRelay} from './cloudflare/relay.mjs';
import {rateLimiter} from './http.mjs';

const DEFAULT_REGISTRY_CACHE_MS=180_000;

export function createService(config) {
  const limit=rateLimiter(180);
  const cacheMs=config.LISTING_CACHE_MS==='0'
    ? 0
    : Number.isSafeInteger(Number(config.LISTING_CACHE_MS)) && Number(config.LISTING_CACHE_MS)>0
      ? Number(config.LISTING_CACHE_MS)
      : DEFAULT_REGISTRY_CACHE_MS;
  const registry={
    invalidate(payer){invalidateListing(payer);},
    async listed(payer,url,session=''){
      keybytes(payer);
      if(!limit(payer))throw Error('Listing check busy');
      return isListed(payer,url,fetch,config.TRITON_MAINNET_RPC,{cacheMs,session});
    },
  };
  return createRelay(config,registry);
}

if(import.meta.main){
  const server=createService(process.env);
  server.listen(Number(process.env.PORT||8790),'127.0.0.1');
}
