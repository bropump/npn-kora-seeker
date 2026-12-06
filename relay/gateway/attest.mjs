import {Certificate,CertificateChainValidationEngine} from 'pkijs';
import {fromBER} from 'asn1js';
import {Buffer} from 'node:buffer';
import {timingSafeEqual} from 'node:crypto';

const oid='1.3.6.1.4.1.11129.2.1.17';
const google='https://android.googleapis.com/attestation/';
const TRUST_TTL_MS=3_600_000;
const STALE_GRACE_MS=900_000;
let trust;
let trustInFlight;

function check(ok){if(!ok)throw Error('Untrusted device attestation');}

export function resetTrustCache(){trust=undefined;trustInFlight=undefined;}

export async function trustData(fetchImpl=fetch){
  const now=Date.now();
  if(trust && trust.until>now)return trust;
  if(trustInFlight)return trustInFlight;
  const loader=(async()=>{
    async function get(name){
      const r=await fetchImpl(google+name,{redirect:'manual',signal:AbortSignal.timeout(6000)});
      if(!r.ok)throw Error('Attestation service unavailable');
      return r.json();
    }
    try{
      const [roots,status]=await Promise.all([get('root'),get('status')]);
      check(Array.isArray(roots)&&roots.length && status.entries && typeof status.entries==='object');
      const loadedAt=Date.now();
      trust={
        roots:roots.map(p=>Certificate.fromBER(Buffer.from(p.replace(/-----[^-]+-----|\s/g,''),'base64'))),
        revoked:status.entries,
        until:loadedAt+TRUST_TTL_MS,
        staleUntil:loadedAt+TRUST_TTL_MS+STALE_GRACE_MS,
      };
      return trust;
    }catch(err){
      if(trust && trust.staleUntil>Date.now()){
        console.warn('Attestation trust refresh failed; serving within grace window');
        return trust;
      }
      throw err;
    }finally{
      trustInFlight=undefined;
    }
  })();
  trustInFlight=loader;
  return loader;
}

const bytes=node=>Buffer.from(node.valueBlock.valueHexView);
const children=node=>node.valueBlock.value;
const fields=(list,n)=>children(list).filter(x=>x.idBlock.tagClass===3 && x.idBlock.tagNumber===n);
const field=(list,n)=>{const a=fields(list,n);check(a.length===1);return children(a[0])[0];};
const optionalField=(list,n)=>{const a=fields(list,n);check(a.length<=1);return a.length?children(a[0])[0]:null;};
function parse(buf){const obj=fromBER(buf);check(obj.offset===buf.length);return obj.result;}

const PKG_RE=/^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$/;

function parseAllowedDigests(certDigest,allowEmpty=false){
  const raw=Array.isArray(certDigest)?certDigest:String(certDigest||'').split(',').map(s=>s.trim()).filter(Boolean);
  if(raw.length===0 && allowEmpty)return [];
  check(raw.length>=1 && raw.length<=4);
  return raw.map(hex=>{
    check(/^[a-f0-9]{64}$/.test(hex));
    return Buffer.from(hex,'hex');
  });
}

function digestMatches(actual,allowed){
  if(actual.length!==32)return false;
  return allowed.some(expected=>timingSafeEqual(actual,expected));
}

export async function attest(chain,challenge,certDigest,trustSet,options={}){
  const allowCommunity=options.allowCommunityBuilds===true;
  const allowedDigests=parseAllowedDigests(certDigest,allowCommunity);
  const expectedPackage=options.packageName||'com.neiropay.seeker';
  const minVersionCode=Number.isSafeInteger(options.minVersionCode)&&options.minVersionCode>0?options.minVersionCode:0;
  check(Array.isArray(chain)&&chain.length>=2&&chain.length<=8);
  const certs=chain.map(x=>{check(typeof x==='string'&&x.length<12000);return Certificate.fromBER(Buffer.from(x,'base64'));});
  const validation=await new CertificateChainValidationEngine({trustedCerts:trustSet.roots,certs:certs.toReversed()}).verify();
  check(validation.result);
  const path=validation.certificatePath;
  const serials=path.map(c=>BigInt('0x'+bytes(c.serialNumber).toString('hex')).toString(16));
  check(serials.every(s=>!Object.hasOwn(trustSet.revoked,s)));
  const leaf=certs[0], ext=c=>c.extensions?.filter(e=>e.extnID===oid)??[];
  check(Buffer.from(path[0].toSchema().toBER()).equals(Buffer.from(leaf.toSchema().toBER())) &&
    ext(leaf).length===1 && path.slice(1).every(c=>ext(c).length===0));
  const [ , level, , keyLevel, nonce, , sw, hw]=children(parse(bytes(ext(leaf)[0].extnValue)));
  check([1,2].includes(level.valueBlock.valueDec)&&[1,2].includes(keyLevel.valueBlock.valueDec)&&bytes(nonce).equals(Buffer.from(challenge,'base64')));

  // Hardware key properties: must be EC P-256, hardware-generated, sign-only, and never shared across apps.
  check(fields(hw,600).length===0 && fields(sw,600).length===0);
  const purposes=children(field(hw,1)).map(x=>x.valueBlock.valueDec);
  check(purposes.length>=1 && purposes.includes(2) && purposes.every(p=>p===2 || p===3));
  check(field(hw,2).valueBlock.valueDec===3);
  const curve=optionalField(hw,10);
  if(curve)check(curve.valueBlock.valueDec===1);

  const boot=children(field(hw,704));
  const bootKey=bytes(boot[0]);
  check(boot.length>=3 && bootKey.length===32 && bootKey.some(b=>b!==0) &&
    boot[1].valueBlock.value===true && boot[2].valueBlock.valueDec===0 &&
    field(hw,702).valueBlock.valueDec===0 &&
    bytes(field(hw,716)).toString()==='Solana Mobile Inc.' &&
    bytes(field(hw,717)).toString()==='Seeker');

  const [packages,digests]=children(parse(bytes(field(sw,709))));
  check(children(packages).length===1 && children(digests).length===1);
  const actualDigest=bytes(children(digests)[0]);
  check(actualDigest.length===32);
  const pkgInfo=children(children(packages)[0]);
  check(pkgInfo.length>=1);
  const pkgName=bytes(pkgInfo[0]).toString();
  const versionCode=pkgInfo[1]?.valueBlock?.valueDec ?? 0;

  const isOfficial=pkgName===expectedPackage && versionCode>=minVersionCode && digestMatches(actualDigest,allowedDigests);
  let tier;
  if(isOfficial){
    tier='official';
  }else if(allowCommunity && PKG_RE.test(pkgName) && pkgName.length<=128){
    tier='community';
  }else{
    throw Error('Untrusted device attestation');
  }

  const spki=Buffer.from(leaf.subjectPublicKeyInfo.toSchema().toBER());
  await crypto.subtle.importKey('spki',spki,{name:'ECDSA',namedCurve:'P-256'},false,['verify']);
  const until=Math.min(Date.now()+86400000,...path.map(c=>c.notAfter.value.getTime()));
  check(until>Date.now());
  return {spki:spki.toString('base64'),serials,versionCode,until,tier,packageName:pkgName};
}
