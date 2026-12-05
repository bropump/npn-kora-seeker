import {Certificate,CertificateChainValidationEngine} from 'pkijs';
import {fromBER} from 'asn1js';
import {Buffer} from 'node:buffer';

const oid='1.3.6.1.4.1.11129.2.1.17';
const google='https://android.googleapis.com/attestation/';
let trust;
function check(ok){if(!ok)throw Error('Untrusted device attestation');}
export async function trustData(){
  if(trust && trust.until>Date.now())return trust;
  async function get(name){
    const r=await fetch(google+name,{redirect:'manual',signal:AbortSignal.timeout(6000)});
    if(!r.ok)throw Error('Attestation service unavailable');
    return r.json();
  }
  const [roots,status]=await Promise.all([get('root'),get('status')]);
  check(Array.isArray(roots)&&roots.length && status.entries && typeof status.entries==='object');
  trust={roots:roots.map(p=>Certificate.fromBER(Buffer.from(p.replace(/-----[^-]+-----|\s/g,''),'base64'))),revoked:status.entries,until:Date.now()+3600000};
  return trust;
}
const bytes=node=>Buffer.from(node.valueBlock.valueHexView);
const children=node=>node.valueBlock.value;
const field=(list,n)=>{const a=children(list).filter(x=>x.idBlock.tagClass===3 && x.idBlock.tagNumber===n);check(a.length===1);return children(a[0])[0];};
function parse(buf){const obj=fromBER(buf);check(obj.offset===buf.length);return obj.result;}
export async function attest(chain,challenge,certDigest,trust){
  check(Array.isArray(chain)&&chain.length>=2&&chain.length<=8 && /^[a-f0-9]{64}$/.test(certDigest));
  const certs=chain.map(x=>{check(typeof x==='string'&&x.length<12000);return Certificate.fromBER(Buffer.from(x,'base64'));});
  const validation=await new CertificateChainValidationEngine({trustedCerts:trust.roots,certs:certs.toReversed()}).verify();
  check(validation.result);
  const path=validation.certificatePath;
  const serials=path.map(c=>BigInt('0x'+bytes(c.serialNumber).toString('hex')).toString(16));
  check(serials.every(s=>!Object.hasOwn(trust.revoked,s)));
  const leaf=certs[0], ext=c=>c.extensions?.filter(e=>e.extnID===oid)??[];
  check(Buffer.from(path[0].toSchema().toBER()).equals(Buffer.from(leaf.toSchema().toBER())) &&
    ext(leaf).length===1 && path.slice(1).every(c=>ext(c).length===0));
  const [ , level, , keyLevel, nonce, , sw, hw]=children(parse(bytes(ext(leaf)[0].extnValue)));
  check([1,2].includes(level.valueBlock.valueDec)&&[1,2].includes(keyLevel.valueBlock.valueDec)&&bytes(nonce).equals(Buffer.from(challenge,'base64')));
  const boot=children(field(hw,704));
  check(boot[1].valueBlock.value===true && boot[2].valueBlock.valueDec===0 &&
    field(hw,702).valueBlock.valueDec===0 && bytes(field(hw,716)).toString()==='Solana Mobile Inc.' && bytes(field(hw,717)).toString()==='Seeker');
  const [packages,digests]=children(parse(bytes(field(sw,709))));
  check(children(packages).length===1 && bytes(children(children(packages)[0])[0]).toString()==='com.neiropay.seeker' &&
    children(digests).length===1 && bytes(children(digests)[0]).toString('hex')===certDigest);
  const spki=Buffer.from(leaf.subjectPublicKeyInfo.toSchema().toBER());
  await crypto.subtle.importKey('spki',spki,{name:'ECDSA',namedCurve:'P-256'},false,['verify']);
  return {spki:spki.toString('base64'),serials,until:Math.min(Date.now()+86400000,...path.map(c=>c.notAfter.value.getTime()))};
}
