var __defProp = Object.defineProperty;
var __name = (target, value) => __defProp(target, "name", { value, configurable: true });

// node_modules/unenv/dist/runtime/_internal/utils.mjs
// @__NO_SIDE_EFFECTS__
function createNotImplementedError(name) {
  return new Error(`[unenv] ${name} is not implemented yet!`);
}
__name(createNotImplementedError, "createNotImplementedError");

// node_modules/unenv/dist/runtime/node/internal/perf_hooks/performance.mjs
var _timeOrigin = globalThis.performance?.timeOrigin ?? Date.now();
var _performanceNow = globalThis.performance?.now ? globalThis.performance.now.bind(globalThis.performance) : () => Date.now() - _timeOrigin;
var nodeTiming = {
  name: "node",
  entryType: "node",
  startTime: 0,
  duration: 0,
  nodeStart: 0,
  v8Start: 0,
  bootstrapComplete: 0,
  environment: 0,
  loopStart: 0,
  loopExit: 0,
  idleTime: 0,
  uvMetricsInfo: {
    loopCount: 0,
    events: 0,
    eventsWaiting: 0
  },
  detail: void 0,
  toJSON() {
    return this;
  }
};
var PerformanceEntry = class {
  static {
    __name(this, "PerformanceEntry");
  }
  __unenv__ = true;
  detail;
  entryType = "event";
  name;
  startTime;
  constructor(name, options) {
    this.name = name;
    this.startTime = options?.startTime || _performanceNow();
    this.detail = options?.detail;
  }
  get duration() {
    return _performanceNow() - this.startTime;
  }
  toJSON() {
    return {
      name: this.name,
      entryType: this.entryType,
      startTime: this.startTime,
      duration: this.duration,
      detail: this.detail
    };
  }
};
var PerformanceMark = class PerformanceMark2 extends PerformanceEntry {
  static {
    __name(this, "PerformanceMark");
  }
  entryType = "mark";
  constructor() {
    super(...arguments);
  }
  get duration() {
    return 0;
  }
};
var PerformanceMeasure = class extends PerformanceEntry {
  static {
    __name(this, "PerformanceMeasure");
  }
  entryType = "measure";
};
var PerformanceResourceTiming = class extends PerformanceEntry {
  static {
    __name(this, "PerformanceResourceTiming");
  }
  entryType = "resource";
  serverTiming = [];
  connectEnd = 0;
  connectStart = 0;
  decodedBodySize = 0;
  domainLookupEnd = 0;
  domainLookupStart = 0;
  encodedBodySize = 0;
  fetchStart = 0;
  initiatorType = "";
  name = "";
  nextHopProtocol = "";
  redirectEnd = 0;
  redirectStart = 0;
  requestStart = 0;
  responseEnd = 0;
  responseStart = 0;
  secureConnectionStart = 0;
  startTime = 0;
  transferSize = 0;
  workerStart = 0;
  responseStatus = 0;
};
var PerformanceObserverEntryList = class {
  static {
    __name(this, "PerformanceObserverEntryList");
  }
  __unenv__ = true;
  getEntries() {
    return [];
  }
  getEntriesByName(_name, _type) {
    return [];
  }
  getEntriesByType(type) {
    return [];
  }
};
var Performance = class {
  static {
    __name(this, "Performance");
  }
  __unenv__ = true;
  timeOrigin = _timeOrigin;
  eventCounts = /* @__PURE__ */ new Map();
  _entries = [];
  _resourceTimingBufferSize = 0;
  navigation = void 0;
  timing = void 0;
  timerify(_fn, _options) {
    throw createNotImplementedError("Performance.timerify");
  }
  get nodeTiming() {
    return nodeTiming;
  }
  eventLoopUtilization() {
    return {};
  }
  markResourceTiming() {
    return new PerformanceResourceTiming("");
  }
  onresourcetimingbufferfull = null;
  now() {
    if (this.timeOrigin === _timeOrigin) {
      return _performanceNow();
    }
    return Date.now() - this.timeOrigin;
  }
  clearMarks(markName) {
    this._entries = markName ? this._entries.filter((e) => e.name !== markName) : this._entries.filter((e) => e.entryType !== "mark");
  }
  clearMeasures(measureName) {
    this._entries = measureName ? this._entries.filter((e) => e.name !== measureName) : this._entries.filter((e) => e.entryType !== "measure");
  }
  clearResourceTimings() {
    this._entries = this._entries.filter((e) => e.entryType !== "resource" || e.entryType !== "navigation");
  }
  getEntries() {
    return this._entries;
  }
  getEntriesByName(name, type) {
    return this._entries.filter((e) => e.name === name && (!type || e.entryType === type));
  }
  getEntriesByType(type) {
    return this._entries.filter((e) => e.entryType === type);
  }
  mark(name, options) {
    const entry = new PerformanceMark(name, options);
    this._entries.push(entry);
    return entry;
  }
  measure(measureName, startOrMeasureOptions, endMark) {
    let start;
    let end;
    if (typeof startOrMeasureOptions === "string") {
      start = this.getEntriesByName(startOrMeasureOptions, "mark")[0]?.startTime;
      end = this.getEntriesByName(endMark, "mark")[0]?.startTime;
    } else {
      start = Number.parseFloat(startOrMeasureOptions?.start) || this.now();
      end = Number.parseFloat(startOrMeasureOptions?.end) || this.now();
    }
    const entry = new PerformanceMeasure(measureName, {
      startTime: start,
      detail: {
        start,
        end
      }
    });
    this._entries.push(entry);
    return entry;
  }
  setResourceTimingBufferSize(maxSize) {
    this._resourceTimingBufferSize = maxSize;
  }
  addEventListener(type, listener, options) {
    throw createNotImplementedError("Performance.addEventListener");
  }
  removeEventListener(type, listener, options) {
    throw createNotImplementedError("Performance.removeEventListener");
  }
  dispatchEvent(event) {
    throw createNotImplementedError("Performance.dispatchEvent");
  }
  toJSON() {
    return this;
  }
};
var PerformanceObserver = class {
  static {
    __name(this, "PerformanceObserver");
  }
  __unenv__ = true;
  static supportedEntryTypes = [];
  _callback = null;
  constructor(callback) {
    this._callback = callback;
  }
  takeRecords() {
    return [];
  }
  disconnect() {
    throw createNotImplementedError("PerformanceObserver.disconnect");
  }
  observe(options) {
    throw createNotImplementedError("PerformanceObserver.observe");
  }
  bind(fn) {
    return fn;
  }
  runInAsyncScope(fn, thisArg, ...args) {
    return fn.call(thisArg, ...args);
  }
  asyncId() {
    return 0;
  }
  triggerAsyncId() {
    return 0;
  }
  emitDestroy() {
    return this;
  }
};
var performance = globalThis.performance && "addEventListener" in globalThis.performance ? globalThis.performance : new Performance();

// node_modules/@cloudflare/unenv-preset/dist/runtime/polyfill/performance.mjs
if (!("__unenv__" in performance)) {
  const proto = Performance.prototype;
  for (const key of Object.getOwnPropertyNames(proto)) {
    if (key !== "constructor" && !(key in performance)) {
      const desc = Object.getOwnPropertyDescriptor(proto, key);
      if (desc) {
        Object.defineProperty(performance, key, desc);
      }
    }
  }
}
globalThis.performance = performance;
globalThis.Performance = Performance;
globalThis.PerformanceEntry = PerformanceEntry;
globalThis.PerformanceMark = PerformanceMark;
globalThis.PerformanceMeasure = PerformanceMeasure;
globalThis.PerformanceObserver = PerformanceObserver;
globalThis.PerformanceObserverEntryList = PerformanceObserverEntryList;
globalThis.PerformanceResourceTiming = PerformanceResourceTiming;

// relay-v2.mjs
import { Buffer as Buffer3 } from "node:buffer";

// record.mjs
import assert2 from "node:assert/strict";
import { createHash, createPublicKey, verify } from "node:crypto";
import { Buffer as Buffer2 } from "node:buffer";

// price.mjs
import assert from "node:assert/strict";
var NEIRO = "CTg3ZgYx79zrE1MteDVkmkcGniiFrK1hJ6yiabropump";
var U64 = (1n << 64n) - 1n;
function uint(value, label) {
  assert.ok(typeof value === "bigint" || typeof value === "number" && Number.isSafeInteger(value) || typeof value === "string" && /^(0|[1-9][0-9]{0,19})$/.test(value), label);
  const n = BigInt(value);
  assert.ok(n >= 0n && n <= U64, label);
  return n;
}
__name(uint, "uint");
function decimal(value) {
  const s = String(value);
  assert.match(s, /^(0|[1-9][0-9]{0,9})(\.[0-9]{1,28})?$/, "plain nonnegative decimal required");
  const [whole, fraction = ""] = s.split(".");
  return [BigInt(whole + fraction), 10n ** BigInt(fraction.length)];
}
__name(decimal, "decimal");
function validatePrice(price) {
  const fields = { free: ["type"], fixed: ["amount", "strict", "token", "type"], margin: ["margin", "type"] }[price?.type];
  assert.ok(fields, "unsupported price model");
  assert.deepEqual(Object.keys(price).sort(), fields, "unexpected price fields");
  if (price.type === "fixed") {
    uint(price.amount, "fixed amount");
    assert.equal(price.token, NEIRO, "fixed mint");
    assert.equal(typeof price.strict, "boolean", "fixed strict");
  }
  if (price.type === "margin") decimal(price.margin);
  return price;
}
__name(validatePrice, "validatePrice");

// record.mjs
var PROGRAM = "recr1L3PCGKLbckBqMNcJhuuyU1zgo8nBhfLVsJNwr5";
var MINT = "CTg3ZgYx79zrE1MteDVkmkcGniiFrK1hJ6yiabropump";
var SEED = "neiro-kora-fees";
var MAGIC = "NEIRO069";
var DOMAIN = Buffer2.from("NEIRO069-MSG1\0", "ascii");
var ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
function keybytes(text) {
  assert2.equal(typeof text, "string", "public key");
  assert2.ok(text.length >= 32 && text.length <= 44, "public key length");
  let n = 0n;
  for (const char of text) {
    const digit = ALPHABET.indexOf(char);
    assert2.ok(digit >= 0, "base58");
    n = n * 58n + BigInt(digit);
  }
  let hex = n.toString(16);
  if (hex.length % 2) hex = "0" + hex;
  const bytes = Buffer2.concat([Buffer2.alloc(text.match(/^1*/)[0].length), n ? Buffer2.from(hex, "hex") : Buffer2.alloc(0)]);
  assert2.equal(bytes.length, 32, "public key bytes");
  return bytes;
}
__name(keybytes, "keybytes");
function keystring(bytes) {
  bytes = Buffer2.from(bytes);
  assert2.equal(bytes.length, 32);
  let n = BigInt("0x" + bytes.toString("hex")), s = "";
  while (n) {
    s = ALPHABET[Number(n % 58n)] + s;
    n /= 58n;
  }
  let zeros = 0;
  while (zeros < bytes.length && bytes[zeros] === 0) zeros++;
  return "1".repeat(zeros) + s;
}
__name(keystring, "keystring");
function attestationMessage(record, genesis, bodyBytes) {
  return Buffer2.concat([DOMAIN, keybytes(record), keybytes(genesis), bodyBytes]);
}
__name(attestationMessage, "attestationMessage");
var little = /* @__PURE__ */ __name((b) => BigInt("0x" + Buffer2.from(b).reverse().toString("hex")), "little");
var P = (1n << 255n) - 19n;
var L = (1n << 252n) + 27742317777372353535851937790883648493n;
var SMALL = /* @__PURE__ */ new Set([0n, 1n, P - 1n, 2707385501144840649318225287225658788936804267575313519463743609750303402022n, 55188659117513257062467267217118295137698188065244968500265048394206261417927n]);
function validPointEncoding(b) {
  const y = little(b) & (1n << 255n) - 1n;
  return y < P && !SMALL.has(y);
}
__name(validPointEncoding, "validPointEncoding");
function verifyAttestation(operator, message, signature) {
  const pub = keybytes(operator), sig = Buffer2.from(signature);
  if (sig.length !== 64 || little(sig.subarray(32)) >= L || !validPointEncoding(pub) || !validPointEncoding(sig.subarray(0, 32))) return false;
  return verify(null, message, createPublicKey({ key: Buffer2.concat([Buffer2.from("302a300506032b6570032100", "hex"), pub]), format: "der", type: "spki" }), sig);
}
__name(verifyAttestation, "verifyAttestation");
function recordAddress(operator) {
  return keystring(createHash("sha256").update(Buffer2.concat([
    keybytes(operator),
    Buffer2.from(SEED),
    keybytes(PROGRAM)
  ])).digest());
}
__name(recordAddress, "recordAddress");
function readRecord(record, account, expectedGenesis) {
  assert2.ok(account && account.owner === PROGRAM && account.executable === false, "owner/account");
  assert2.equal(account.data?.[1], "base64", "encoding");
  const data = Buffer2.from(account.data[0], "base64");
  assert2.equal(data.length, 733, "size");
  assert2.equal(data[0], 1, "record version");
  const authority = keystring(data.subarray(1, 33));
  assert2.equal(record, recordAddress(authority), "seeded address");
  assert2.equal(data.subarray(33, 41).toString(), MAGIC, "format");
  const length = data.readUInt16LE(41), end = 43 + length;
  assert2.ok(length > 0 && end + 64 <= data.length, "signed body length; unsigned listings unsupported");
  assert2.ok(data.subarray(end + 64).every((b) => b === 0), "padding");
  const bytes = data.subarray(43, end), sig = data.subarray(end, end + 64);
  assert2.ok(verifyAttestation(authority, attestationMessage(record, expectedGenesis, bytes), sig), "invalid operator attestation");
  const body = JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(bytes));
  assert2.ok(body.v === 6 || body.v === 5, "signed schema; v5 or v6 required");
  const expectedKeys = body.v === 6 ? ["genesis", "mint", "operator", "oracle", "payment", "price", "url", "v"] : ["anchor_blockhash", "anchor_slot", "genesis", "mint", "operator", "oracle", "payment", "price", "url", "v"];
  assert2.deepEqual(Object.keys(body).sort(), expectedKeys, "signed fields");
  if (body.v === 5) {
    assert2.ok(Number.isSafeInteger(body.anchor_slot) && body.anchor_slot >= 0, "anchor_slot integer");
    keybytes(body.anchor_blockhash);
  }
  assert2.equal(body.operator, authority, "operator authority");
  assert2.equal(body.mint, MINT, "mint");
  assert2.equal(body.genesis, expectedGenesis, "network");
  validatePrice(body.price);
  keybytes(body.payment);
  keybytes(expectedGenesis);
  const url = new URL(body.url);
  assert2.ok((url.protocol === "https:" || body.url === "http://127.0.0.1:18080/") && !url.username && !url.password && !url.search && !url.hash, "public URL");
  assert2.equal(url.href, body.url, "normalized URL");
  return body;
}
__name(readRecord, "readRecord");

// relay-v2.mjs
function nodeRoute(path, origin) {
  const match = /^\/(connect\/)?n\/([1-9A-HJ-NP-Za-km-z]{32,44})$/.exec(path);
  if (!match) return null;
  const node = match[2];
  try {
    if (keystring(keybytes(node)) !== node) return null;
  } catch {
    return null;
  }
  return { node, connect: !!match[1], origin, publicUrl: origin + "/n/" + node, sessionKey: "n:" + node };
}
__name(nodeRoute, "nodeRoute");
function nodeAuth(frame, target, nonce) {
  if (!frame || frame.type !== "auth" || frame.node !== target.node || frame.payer === target.node) return false;
  try {
    if (keystring(keybytes(frame.payer)) !== frame.payer) return false;
    const message = Buffer3.concat([Buffer3.from([255]), Buffer3.from(["NPN-Relay/2", target.origin, target.node, frame.payer, nonce].join("\n"))]);
    return [[frame.node, frame.nodeSignature], [frame.payer, frame.walletSignature]].every(([key, signature]) => {
      if (typeof signature !== "string" || signature.length !== 88) return false;
      const bytes = Buffer3.from(signature, "base64");
      return bytes.length === 64 && bytes.toString("base64") === signature && verifyAttestation(key, message, bytes);
    });
  } catch {
    return false;
  }
}
__name(nodeAuth, "nodeAuth");

// cloudflare/worker.mjs
import { DurableObject } from "cloudflare:workers";
var GENESIS = "5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d";
var DEFAULT_LISTING_CACHE_MS = 6e4;
var STALE_GRACE_MS = 12e4;
var GENESIS_CACHE_MS = 36e5;
var MAX_RPC_BYTES = 65536;
var enc = new TextEncoder();
var dec = new TextDecoder();
var bootstrap = /* @__PURE__ */ new Set(["npnOperatorProof", "getPayerSigner", "getConfig", "getVersion"]);
var methods = /* @__PURE__ */ new Set([...bootstrap, "signTransaction", "signAndSendTransaction", "getBlockhash", "getSupportedTokens", "estimateTransactionFee", "liveness"]);
var SEC_HEADERS = {
  "cache-control": "no-store",
  "access-control-allow-origin": "*",
  "x-content-type-options": "nosniff",
  "strict-transport-security": "max-age=31536000; includeSubDomains"
};
var json = /* @__PURE__ */ __name((body, status = 200) => Response.json(body, { status, headers: SEC_HEADERS }), "json");
var genesisCache = /* @__PURE__ */ new Map();
var genesisInFlight = /* @__PURE__ */ new Map();
var listingCache = /* @__PURE__ */ new Map();
var listingInFlight = /* @__PURE__ */ new Map();
function invalidateListing(payer) {
  const prefix = payer + "\0";
  for (const key of listingCache.keys()) if (key.startsWith(prefix)) listingCache.delete(key);
}
__name(invalidateListing, "invalidateListing");
function parseCacheMs(raw, fallback = DEFAULT_LISTING_CACHE_MS) {
  if (raw === void 0 || raw === null || raw === "") return fallback;
  const n = Number(raw);
  return Number.isSafeInteger(n) && n >= 0 && n <= 3e5 ? n : fallback;
}
__name(parseCacheMs, "parseCacheMs");
function parseRpcEndpoints(raw) {
  const list = String(raw || "").split(",").map((s) => s.trim()).filter(Boolean);
  const valid = [];
  for (const entry of list) {
    try {
      const u = new URL(entry);
      if (u.protocol === "https:") valid.push(u.href);
    } catch {
    }
  }
  if (!valid.length) throw Error("Configure HTTPS REGISTRY_RPC");
  return valid;
}
__name(parseRpcEndpoints, "parseRpcEndpoints");
async function readBoundedBytes(stream, limit) {
  if (!stream) throw Error("Missing body");
  const reader = stream.getReader();
  const chunks = [];
  let size = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.byteLength;
      if (size > limit) {
        await reader.cancel();
        throw Object.assign(Error("Request too large"), { status: 413 });
      }
      chunks.push(value);
    }
  } finally {
    reader.releaseLock();
  }
  if (chunks.length === 1) return chunks[0];
  const out = new Uint8Array(size);
  let offset = 0;
  for (const c of chunks) {
    out.set(c, offset);
    offset += c.byteLength;
  }
  return out;
}
__name(readBoundedBytes, "readBoundedBytes");
async function rpcCall(endpoint, method, params, fetcher) {
  const res = await fetcher(endpoint, {
    method: "POST",
    redirect: "manual",
    keepalive: true,
    headers: { "content-type": "application/json", "cache-control": "no-store" },
    body: JSON.stringify({ jsonrpc: "2.0", id: 1, method, params }),
    signal: AbortSignal.timeout(6e3)
  });
  if (!res.ok) throw Error("Registry HTTP " + res.status);
  const text = dec.decode(await readBoundedBytes(res.body, MAX_RPC_BYTES));
  const reply2 = JSON.parse(text);
  if (reply2.error || reply2.id !== 1 || !Object.hasOwn(reply2, "result")) throw Error("Incomplete registry response");
  return reply2.result;
}
__name(rpcCall, "rpcCall");
async function ensureGenesis(endpoint, fetcher) {
  const until = genesisCache.get(endpoint) || 0;
  if (Date.now() < until) return;
  let pending = genesisInFlight.get(endpoint);
  if (!pending) {
    pending = (async () => {
      if (await rpcCall(endpoint, "getGenesisHash", [], fetcher) !== GENESIS) throw Error("Expected Solana mainnet");
      genesisCache.set(endpoint, Date.now() + GENESIS_CACHE_MS);
    })().finally(() => {
      genesisInFlight.delete(endpoint);
    });
    genesisInFlight.set(endpoint, pending);
  }
  return pending;
}
__name(ensureGenesis, "ensureGenesis");
async function isListed(env, payer, publicUrl, fetcher = fetch, session = "") {
  const cacheMs = parseCacheMs(env.LISTING_CACHE_MS, DEFAULT_LISTING_CACHE_MS);
  const key = payer + "\0" + publicUrl + (session ? "\0" + session : "");
  const now = Date.now();
  const cached = cacheMs > 0 ? listingCache.get(key) : void 0;
  if (cached && cached.until > now) return true;
  const existing = listingInFlight.get(key);
  if (existing) return existing;
  const storePositive = /* @__PURE__ */ __name(() => {
    if (cacheMs <= 0) return;
    if (listingCache.size >= 16384) {
      const ts2 = Date.now();
      for (const [k, v] of listingCache) if (v.staleUntil <= ts2) listingCache.delete(k);
      if (listingCache.size >= 16384) listingCache.delete(listingCache.keys().next().value);
    }
    const ts = Date.now();
    listingCache.set(key, { until: ts + cacheMs, staleUntil: ts + cacheMs + STALE_GRACE_MS });
  }, "storePositive");
  const job = (async () => {
    let lastError;
    if (env.REGISTRY?.publicListed) {
      try {
        const ok = await env.REGISTRY.publicListed(payer, publicUrl) === true;
        if (ok) storePositive();
        else listingCache.delete(key);
        return ok;
      } catch (err) {
        lastError = err;
      }
    }
    const endpoints = parseRpcEndpoints(env.TRITON_MAINNET_RPC || env.REGISTRY_RPC);
    const address = recordAddress(payer);
    for (const endpoint of endpoints) {
      try {
        await ensureGenesis(endpoint, fetcher);
        const result = await rpcCall(endpoint, "getAccountInfo", [address, { commitment: "finalized", encoding: "base64" }], fetcher);
        if (!Number.isSafeInteger(result?.context?.slot) || !Object.hasOwn(result, "value")) throw Error("Incomplete registry response");
        const account = result.value;
        if (!account || !Number.isSafeInteger(account.lamports) || account.lamports <= 0) {
          listingCache.delete(key);
          return false;
        }
        let ok = false;
        try {
          const listing = readRecord(address, account, GENESIS);
          ok = listing.operator === payer && listing.payment === payer && listing.url === publicUrl;
        } catch {
          ok = false;
        }
        if (ok) storePositive();
        else listingCache.delete(key);
        return ok;
      } catch (err) {
        lastError = err;
      }
    }
    if (cached && cached.staleUntil > Date.now()) {
      console.warn("Registry RPC transient failure; serving positive listing within grace window");
      return true;
    }
    listingCache.delete(key);
    throw lastError || Error("Registry unavailable");
  })().finally(() => {
    listingInFlight.delete(key);
  });
  listingInFlight.set(key, job);
  return job;
}
__name(isListed, "isListed");
function personalHostname(url) {
  if (url.protocol !== "https:" || url.username || url.password || url.port || url.search || url.hash) return null;
  const host = url.hostname;
  const labels = host.split(".");
  if (host.length > 253 || labels.length < 2 || !/^[a-z][a-z0-9-]*$/.test(labels.at(-1)) || !labels.every((l) => /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(l)) || /(^|\.)(localhost|local|internal|onion|invalid|test|example|arpa)$/.test(host)) return null;
  return host;
}
__name(personalHostname, "personalHostname");
function parseTarget(url, env) {
  const host = env.PERSONAL ? personalHostname(url) : env.PUBLIC_HOST || (/^[a-z0-9-]+\.[a-z0-9-]+\.workers\.dev$/.test(url.hostname) ? url.hostname : "");
  if (url.protocol !== "https:" || url.hostname !== host || url.search) return null;
  const node = nodeRoute(url.pathname, "https://" + host);
  if (node) return url.origin === node.origin && !url.search && !url.hash ? node : null;
  const connect = url.pathname.startsWith("/connect/");
  const match = connect ? /^\/connect\/([1-9A-HJ-NP-Za-km-z]{32,44})\/?$/.exec(url.pathname) : /^\/([1-9A-HJ-NP-Za-km-z]{32,44})\/?$/.exec(url.pathname);
  if (!match) return null;
  const payer = match[1];
  try {
    const key = keybytes(payer);
    const publicEnrollment = env.ADMISSION === "wallet";
    if (!publicEnrollment) {
      const allowed = new Set((env.OPERATORS || "").split(",").map((s) => s.trim()).filter(Boolean));
      if (!allowed.has(payer)) return null;
    }
    return { payer, key, connect, origin: "https://" + host, publicUrl: "https://" + host + "/" + payer };
  } catch {
    return null;
  }
}
__name(parseTarget, "parseTarget");
var worker_default = {
  async fetch(req, env) {
    const url = new URL(req.url);
    const target = parseTarget(url, env);
    if (!target) return json({ error: "Unknown operator" }, 404);
    if (!target.node && req.method === "GET" && !target.connect) {
      try {
        if (!env.PERSONAL) parseRpcEndpoints(env.REGISTRY_RPC || env.TRITON_MAINNET_RPC);
      } catch {
        return json({ error: "Configure the REGISTRY_RPC secret in Cloudflare" }, 503);
      }
      return json({ protocol: "npn-relay/1", operator: target.payer });
    }
    if (target.node && req.method === "GET" && !target.connect) return json({ protocol: "npn-relay/2", node: target.node });
    if (req.method === "OPTIONS" && !target.connect) {
      return new Response(null, { status: 204, headers: {
        "access-control-allow-origin": "*",
        "access-control-allow-methods": "POST, OPTIONS",
        "access-control-allow-headers": "content-type"
      } });
    }
    const isSocket = target.connect && req.method === "GET" && req.headers.get("Upgrade")?.toLowerCase() === "websocket";
    if (!isSocket && (target.connect || req.method !== "POST")) return json({ error: "Unknown route" }, 404);
    if (env.LIMIT) {
      const ip = req.headers.get("CF-Connecting-IP") || "unknown";
      if (!(await env.LIMIT.limit({ key: ip })).success) return json({ error: "Rate limited" }, 429);
    }
    return env.RELAY.get(env.RELAY.idFromName(target.sessionKey || target.payer)).fetch(req);
  }
};
var OperatorRelay = class extends DurableObject {
  static {
    __name(this, "OperatorRelay");
  }
  constructor(ctx, env) {
    super(ctx, env);
    this.pending = /* @__PURE__ */ new Map();
    this.activeWs = null;
    this.activeAttachment = null;
  }
  getActiveSession(publicUrl) {
    if (this.activeWs && this.activeWs.readyState === 1 && this.activeAttachment?.ready && this.activeAttachment.publicUrl === publicUrl) {
      return { ws: this.activeWs, attachment: this.activeAttachment };
    }
    this.activeWs = null;
    this.activeAttachment = null;
    for (const w of this.ctx.getWebSockets()) {
      const d = w.deserializeAttachment();
      if (w.readyState === 1 && d?.ready && d.publicUrl === publicUrl) {
        this.activeWs = w;
        this.activeAttachment = d;
        return { ws: w, attachment: d };
      }
    }
    return null;
  }
  async fetch(req) {
    const url = new URL(req.url);
    const target = parseTarget(url, this.env);
    if (!target) return json({ error: "Unknown operator" }, 404);
    if (target.connect && req.method === "GET" && req.headers.get("Upgrade")?.toLowerCase() === "websocket") {
      const now = Date.now();
      let openCount = 0;
      for (const w of this.ctx.getWebSockets()) {
        const d = w.deserializeAttachment();
        if (!d?.ready && now > (d?.until || 0)) {
          w.close(1008, "Expired");
          continue;
        }
        if (w.readyState === 1) openCount++;
      }
      if (openCount >= 12) return json({ error: "Busy" }, 429);
      const pair = new WebSocketPair();
      const ws2 = pair[1];
      this.ctx.acceptWebSocket(ws2);
      const nonce = btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(32)))).replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/, "");
      ws2.serializeAttachment({
        payer: target.payer,
        node: target.node,
        origin: target.origin,
        publicUrl: target.publicUrl,
        nonce,
        ready: false,
        until: now + 8e3
      });
      const nextAlarm = await this.ctx.storage.getAlarm();
      if (nextAlarm === null || nextAlarm > now + 8500) await this.ctx.storage.setAlarm(now + 8500);
      ws2.send(JSON.stringify({ type: "challenge", nonce }));
      return new Response(null, { status: 101, webSocket: pair[0] });
    }
    if (req.method !== "POST" || target.connect) return json({ error: "Use JSON-RPC POST" }, 405);
    if (Number(req.headers.get("content-length")) > 64e3) return json({ error: "Request too large" }, 413);
    let body;
    try {
      const raw = await readBoundedBytes(req.body, 64e3);
      body = JSON.parse(dec.decode(raw));
    } catch (err) {
      if (err?.status === 413) return json({ error: "Request too large" }, 413);
      return json({ error: "Invalid JSON" }, 400);
    }
    if (!body || body.jsonrpc !== "2.0" || !methods.has(body.method) || !(Number.isSafeInteger(body.id) || typeof body.id === "string")) {
      return json({ jsonrpc: "2.0", id: body?.id ?? null, error: { code: -32601, message: "Unsupported Kora method" } }, 400);
    }
    const active = this.getActiveSession(target.publicUrl);
    if (!active) return json({ error: "Operator offline" }, 503);
    const { ws, attachment } = active;
    if (target.node) target.payer = attachment.payer;
    if (body.method === "npnOperatorProof" && !attachment.operatorProof) {
      return json({ jsonrpc: "2.0", id: body.id, error: { code: -32601, message: "Operator proof method unavailable" } });
    }
    if (this.pending.size >= 12) return json({ error: "Operator busy" }, 429);
    if (!bootstrap.has(body.method)) {
      try {
        const listed = this.env.PERSONAL ? await this.personalListing(target, ws) : await isListed(this.env, target.payer, target.publicUrl, fetch, attachment.session);
        if (!listed) {
          return json({ error: "No active mainnet listing" }, 404);
        }
      } catch (err) {
        console.warn("Registry check failed", err?.message || err?.name);
        return json({ error: "Unable to verify mainnet listing" }, 503);
      }
    }
    if (ws.readyState !== 1 || target.node && this.getActiveSession(target.publicUrl)?.ws !== ws) return json({ error: "Operator disconnected" }, 503);
    if ((body.method === "signTransaction" || body.method === "signAndSendTransaction") && !attachment.payments) {
      return json({ jsonrpc: "2.0", id: body.id, error: { code: -32601, message: "Public sponsorship is disabled on this operator" } });
    }
    return this.forward(ws, body);
  }
  async personalListing(target, ws) {
    const cached = this.listingCheck;
    if (cached?.ws === ws && cached.publicUrl === target.publicUrl && cached.until > Date.now()) return cached.result;
    const result = (async () => {
      const reply2 = await this.forward(ws, { jsonrpc: "2.0", id: crypto.randomUUID(), method: "npnReadListing", params: {} }, 12e3);
      const body = await reply2.json();
      if (!reply2.ok || body.error || !Object.hasOwn(body, "result")) throw Error("Listing unavailable");
      if (body.result === null) return false;
      const acct = body.result;
      if (!Number.isSafeInteger(acct.lamports) || acct.lamports <= 0) return false;
      const listing = readRecord(recordAddress(target.payer), acct, GENESIS);
      return listing.operator === target.payer && listing.payment === target.payer && listing.url === target.publicUrl;
    })();
    const entry = { ws, publicUrl: target.publicUrl, until: Date.now() + 15e3, result };
    this.listingCheck = entry;
    try {
      const ok = await result;
      entry.until = Date.now() + (ok ? 3e4 : 3e3);
      return ok;
    } catch (e) {
      if (this.listingCheck === entry) this.listingCheck = null;
      throw e;
    }
  }
  forward(ws, body, timeout = 105e3) {
    const ticket = crypto.randomUUID();
    return new Promise((resolve) => {
      const done = /* @__PURE__ */ __name((reply2) => {
        clearTimeout(timer);
        this.pending.delete(ticket);
        resolve(reply2?.jsonrpc === "2.0" && reply2.id === body.id ? json(reply2) : json({ error: "Operator disconnected or timed out" }, 503));
      }, "done");
      const timer = setTimeout(() => done(null), timeout);
      this.pending.set(ticket, { done, ws });
      try {
        ws.send(JSON.stringify({ type: "request", ticket, body }));
      } catch {
        done(null);
      }
    });
  }
  async webSocketMessage(ws, data) {
    try {
      if (typeof data !== "string" || data.length > 262144) throw Error();
      const m = JSON.parse(data);
      if (ws === this.activeWs && this.activeAttachment?.ready) {
        if (m.type !== "reply") throw Error();
        const pending2 = this.pending.get(m.ticket);
        if (pending2?.ws === ws) pending2.done(m.body);
        return;
      }
      const d = ws.deserializeAttachment();
      if (!d) throw Error();
      if (!d.ready) {
        if (Date.now() > d.until || m.type !== "auth") throw Error();
        if (d.node) {
          if (!nodeAuth(m, d, d.nonce)) throw Error();
          const open = this.env.ADMISSION === "wallet";
          if (!open && !(this.env.OPERATORS || "").split(",").some((key) => key.trim() === m.payer)) throw Error();
          if (this.env.PERSONAL) {
            if (this.env.OWNER_NODE && this.env.OWNER_NODE !== d.node) throw Error();
            const owner = this.env.OWNER.get(this.env.OWNER.idFromName("owner"));
            const accepted = await owner.fetch("https://owner.internal/v2/auth", {
              method: "POST",
              body: JSON.stringify({ node: d.node, payer: m.payer })
            });
            if (!accepted.ok) throw Error();
          }
          d.payer = m.payer;
        } else {
          if (Date.now() > d.until || m.type !== "auth" || m.payer !== d.payer || typeof m.signature !== "string" || m.signature.length !== 88) throw Error();
          const raw = keybytes(d.payer);
          const key = await crypto.subtle.importKey("raw", raw, { name: "Ed25519" }, false, ["verify"]);
          const proof = enc.encode("\0NeiroPayRelay/1\n" + d.origin + "\n" + d.payer + "\n" + d.nonce);
          proof[0] = 255;
          const valid = await crypto.subtle.verify("Ed25519", key, Uint8Array.from(atob(m.signature), (c) => c.charCodeAt(0)), proof);
          if (!valid) throw Error();
        }
        if (Date.now() > d.until || ws.readyState !== 1) throw Error();
        let hasPendingHandshake = false;
        for (const other of this.ctx.getWebSockets()) {
          if (other === ws) continue;
          const od = other.deserializeAttachment();
          if (od?.ready) {
            other.serializeAttachment({ ready: false, until: 0, payer: d.payer });
            other.close(1e3, "Reconnected");
            if (d.node) {
              for (const p of this.pending.values()) if (p.ws === other) p.done(null);
            }
          } else if (other.readyState === 1) {
            hasPendingHandshake = true;
          }
        }
        invalidateListing(d.payer);
        const readyAttachment = {
          ready: true,
          payments: m.payments === true,
          operatorProof: m.operatorProof === true,
          payer: d.payer,
          node: d.node,
          session: d.node ? d.nonce : void 0,
          publicUrl: d.publicUrl
        };
        ws.serializeAttachment(readyAttachment);
        this.activeWs = ws;
        this.activeAttachment = readyAttachment;
        if (!hasPendingHandshake && this.ctx.storage?.deleteAlarm) await this.ctx.storage.deleteAlarm();
        ws.send(JSON.stringify({ type: "ready" }));
        return;
      }
      if (!d.publicUrl || m.type !== "reply") throw Error();
      this.activeWs = ws;
      this.activeAttachment = d;
      const pending = this.pending.get(m.ticket);
      if (pending?.ws === ws) pending.done(m.body);
    } catch {
      ws.close(1008, "Message rejected");
    }
  }
  // Only cleans up expired unauthenticated handshakes — ZERO Solana RPC calls while idle!
  async alarm() {
    const now = Date.now();
    let next = Infinity;
    for (const ws of this.ctx.getWebSockets()) {
      const d = ws.deserializeAttachment();
      if (d?.ready) continue;
      if (now > (d?.until || 0)) ws.close(1008, "Expired");
      else if (ws.readyState === 1) next = Math.min(next, d.until + 1);
    }
    if (Number.isFinite(next)) await this.ctx.storage.setAlarm(next);
  }
  webSocketClose(ws) {
    const payer = (ws === this.activeWs ? this.activeAttachment?.payer : null) || ws.deserializeAttachment?.()?.payer;
    if (ws === this.activeWs) {
      this.activeWs = null;
      this.activeAttachment = null;
    }
    if (payer) invalidateListing(payer);
    for (const p of this.pending.values()) if (p.ws === ws) p.done(null);
  }
  webSocketError(ws) {
    this.webSocketClose(ws);
  }
};

// cloudflare/personal.mjs
var OperatorRelay2 = class extends OperatorRelay {
  static {
    __name(this, "OperatorRelay");
  }
  constructor(ctx, env) {
    super(ctx, { ...env, PERSONAL: true, ADMISSION: "wallet" });
    ctx.blockConcurrencyWhile(async () => {
      this.walletRouteRetired = !!await ctx.storage.get("walletRouteRetired");
    });
  }
  async fetch(req) {
    if (this.walletRouteRetired) return reply({ error: "Unknown operator" }, 404);
    return super.fetch(req);
  }
  async webSocketMessage(ws, data) {
    if (this.walletRouteRetired) {
      ws.close(1008, "Wallet route retired");
      return;
    }
    return super.webSocketMessage(ws, data);
  }
  // Private Durable Object RPC. Only PersonalOwner calls this on the v1 wallet object.
  async retireWalletRoute() {
    this.walletRouteRetired = true;
    for (const ws of this.ctx.getWebSockets()) {
      ws.serializeAttachment({ ready: false, until: 0 });
      this.webSocketClose(ws);
      if (ws.readyState === 1) ws.close(1008, "Wallet route retired");
    }
    await this.ctx.storage.put("walletRouteRetired", true);
  }
};
var reply = /* @__PURE__ */ __name((value, status = 200) => Response.json(value, {
  status,
  headers: { "cache-control": "no-store", "referrer-policy": "no-referrer" }
}), "reply");
var PersonalOwner = class {
  static {
    __name(this, "PersonalOwner");
  }
  constructor(ctx, env = {}) {
    this.storage = ctx.storage;
    this.env = env;
  }
  async fetch(req) {
    const path = new URL(req.url).pathname;
    if (path === "/v2/status") {
      const pair = await this.storage.transaction(async (tx) => ({
        node: await tx.get("node") || null,
        wallet: await tx.get("owner") || this.env.OWNER_WALLET || null
      }));
      return reply({ node: pair.node || (pair.wallet ? null : this.env.OWNER_NODE) || null, wallet: pair.wallet });
    }
    if (path === "/v2/pair" || path === "/v2/auth") {
      const { node, payer: payer2 } = await req.json();
      try {
        keybytes(node);
        if (path === "/v2/auth") keybytes(payer2);
      } catch {
        return reply(null, 400);
      }
      const decision = await this.storage.transaction(async (tx) => {
        const current = await tx.get("node");
        const legacy = await tx.get("owner") || this.env.OWNER_WALLET;
        if (current) {
          if (current !== node) return null;
          return { retire: legacy && !await tx.get("retiredLegacyRoute") ? legacy : null };
        }
        if (this.env.OWNER_NODE && this.env.OWNER_NODE !== node) return false;
        if (legacy && (path !== "/v2/auth" || legacy !== payer2)) return false;
        if (!legacy && !this.env.OWNER_NODE && path !== "/v2/pair") return false;
        await tx.put("node", node);
        return { retire: legacy };
      });
      if (!decision) return reply(null, 409);
      if (decision.retire) {
        const walletObject = this.env.RELAY.get(this.env.RELAY.idFromName(decision.retire));
        await walletObject.retireWalletRoute();
        await this.storage.put("retiredLegacyRoute", true);
      }
      return reply(node);
    }
    if (path !== "/") return reply(null, 404);
    if (req.method === "GET") {
      const owner2 = await this.storage.transaction(async (tx) => await tx.get("node") ? null : await tx.get("owner") || this.env.OWNER_WALLET || null);
      return reply(owner2);
    }
    const payer = await req.text();
    const owner = await this.storage.transaction(async (tx) => {
      if (await tx.get("node")) return null;
      const current = await tx.get("owner");
      if (current) return current;
      if (this.env.OWNER_WALLET && this.env.OWNER_WALLET !== payer) return null;
      if (!this.env.OWNER_WALLET && this.env.OWNER_NODE) return null;
      await tx.put("owner", payer);
      return payer;
    });
    return reply(owner, owner === payer ? 200 : 409);
  }
};
var personal_default = {
  async fetch(req, env) {
    const url = new URL(req.url);
    if (!personalHostname(url)) return reply({ error: "Unknown route" }, 404);
    const setupHost = /^[a-z0-9-]+\.[a-z0-9-]+\.workers\.dev$/.test(url.hostname);
    if (setupHost && url.pathname === "/" && req.method === "GET") {
      return new Response(
        `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="referrer" content="no-referrer">
<title>Connect NPN Kora</title><style>body{font:1.1rem system-ui;max-width:31rem;margin:10vh auto;padding:1.5rem;color:#152924}a,button{display:inline-block;padding:.8rem 1rem;margin:.5rem .3rem .5rem 0;border-radius:1rem;background:#164f42;color:white;border:0;text-decoration:none;font:inherit} [hidden]{display:none}</style>
<h1>Connect NPN Kora</h1><p id="message">Open your private setup link from the Cloudflare deploy log.</p>
<a id="android" hidden>Open in NPN Kora</a><button id="copy" hidden>Copy setup link</button>
<script>const code=location.hash.slice(1);if(/^pair=[a-f0-9]{64}$/.test(code)){
const link=location.origin+'/#'+code;history.replaceState(null,'','/');
const text=document.getElementById('message');text.textContent='On a Seeker, open NPN Kora. Over SSH, paste this link into the terminal that runs your operator.';
const a=document.getElementById('android');a.hidden=!/Android/i.test(navigator.userAgent);a.href='intent://pair#Intent;scheme=npnkora;package=com.neiropay.seeker;S.link='+encodeURIComponent(link)+';end';
const b=document.getElementById('copy');b.hidden=false;b.onclick=async()=>{try{await navigator.clipboard.writeText(link);text.textContent='Setup link copied.'}catch{text.textContent='Copy the original setup link from your deploy log.'}};}<\/script></html>`,
        { headers: {
          "content-type": "text/html; charset=utf-8",
          "cache-control": "no-store",
          "referrer-policy": "no-referrer",
          "x-content-type-options": "nosniff",
          "content-security-policy": "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"
        } }
      );
    }
    const owner = env.OWNER.get(env.OWNER.idFromName("owner"));
    if (setupHost && url.pathname === "/pair" && req.method === "POST") {
      if (env.OWNER_NODE || env.OWNER_WALLET) return reply({ error: "This deployment is already paired" }, 409);
      if (!(await env.LIMIT.limit({ key: "pair:" + req.headers.get("CF-Connecting-IP") })).success)
        return reply({ error: "Try again shortly" }, 429);
      const node = req.headers.get("NPN-Node");
      const payer2 = req.headers.get("NPN-Operator") || "";
      try {
        keybytes(node ?? payer2);
      } catch {
        return reply({ error: "Invalid operator identity" }, 400);
      }
      const code = /^Bearer ([a-f0-9]{64})$/.exec(req.headers.get("Authorization") || "")?.[1];
      if (!code || !env.PAIR_UNTIL || Date.now() >= Number(env.PAIR_UNTIL))
        return reply({ error: "Setup link expired. Deploy again for a new link." }, 403);
      const hash = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(code)));
      const hex = Array.from(hash, (byte) => byte.toString(16).padStart(2, "0")).join("");
      if (hex !== env.PAIR_HASH) return reply({ error: "Invalid setup link" }, 403);
      if (node) return owner.fetch("https://owner.internal/v2/pair", { method: "POST", body: JSON.stringify({ node }) });
      return owner.fetch("https://owner.internal/", { method: "POST", body: payer2 });
    }
    const target = nodeRoute(url.pathname, url.origin);
    if (target) {
      if (!(await env.LIMIT.limit({ key: "edge:" + req.headers.get("CF-Connecting-IP") })).success)
        return reply({ error: "Try again shortly" }, 429);
      if (env.OWNER_NODE && env.OWNER_NODE !== target.node) return reply({ error: "Unknown node" }, 404);
      const binding2 = await owner.fetch("https://owner.internal/v2/status");
      if (!binding2.ok) return reply({ error: "Unable to verify owner" }, 503);
      const { node, wallet } = await binding2.json();
      if (node !== target.node) {
        if (node || !wallet) return reply({ error: "Unknown node" }, 404);
        const socket = target.connect && req.method === "GET" && req.headers.get("Upgrade")?.toLowerCase() === "websocket";
        if (!socket) return reply({ protocol: "npn-relay/2", node: target.node, requiresLegacyWallet: wallet }, 409);
      }
      return worker_default.fetch(req, { ...env, PERSONAL: true, ADMISSION: "wallet", LIMIT: void 0 });
    }
    const match = /^\/(?:connect\/)?([1-9A-HJ-NP-Za-km-z]{32,44})\/?$/.exec(url.pathname);
    if (!match) return reply({ error: "Unknown route" }, 404);
    if (!(await env.LIMIT.limit({ key: "edge:" + req.headers.get("CF-Connecting-IP") })).success)
      return reply({ error: "Try again shortly" }, 429);
    if (env.OWNER_WALLET && match[1] !== env.OWNER_WALLET) return reply({ error: "Unknown operator" }, 404);
    const binding = env.OWNER_WALLET ? await owner.fetch("https://owner.internal/", { method: "POST", body: env.OWNER_WALLET }) : await owner.fetch("https://owner.internal/");
    const payer = binding.ok ? await binding.json() : null;
    if (!payer || payer !== match[1]) return reply({ error: "Unknown operator" }, 404);
    return worker_default.fetch(req, { ...env, OPERATORS: payer, ADMISSION: "single", PERSONAL: true, LIMIT: void 0 });
  }
};
export {
  OperatorRelay2 as OperatorRelay,
  PersonalOwner,
  personal_default as default
};
