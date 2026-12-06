import test from 'node:test';
import assert from 'node:assert/strict';
import {Buffer} from 'node:buffer';
import {Certificate,AttributeTypeAndValue,Extension,BasicConstraints} from 'pkijs';
import * as asn1js from 'asn1js';
import {allowed,normalizeRequest,providerReply,txFeePayer} from './policy.mjs';
import {attest,trustData,resetTrustCache} from './attest.mjs';
import {keybytes} from '../cloudflare/record.mjs';

const payer='5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d';
const systemProg='11111111111111111111111111111111';
const other='TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA';
const validSig='5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d';
const rpc=(method,params)=>({jsonrpc:'2.0',id:1,method,params});

function encodeCompactU16(n){
  const out=[];
  let v=n;
  do{
    let b=v&0x7f;
    v>>=7;
    if(v>0)b|=0x80;
    out.push(b);
  }while(v>0);
  return Buffer.from(out);
}

function buildTx({
  sigCount=1,
  version=null,
  numRequiredSignatures=sigCount,
  numReadonlySigned=0,
  numReadonlyUnsigned=0,
  accounts=[payer,other],
  tail=Buffer.alloc(34),
}={}){
  const parts=[encodeCompactU16(sigCount),Buffer.alloc(sigCount*64,7)];
  if(version!==null)parts.push(Buffer.from([0x80|version]));
  parts.push(Buffer.from([numRequiredSignatures,numReadonlySigned,numReadonlyUnsigned]));
  parts.push(encodeCompactU16(accounts.length));
  for(const acc of accounts)parts.push(keybytes(acc));
  if(tail.length)parts.push(tail);
  return Buffer.concat(parts).toString('base64');
}

function buildBootstrapTx(feePayer){
  // Minimal valid legacy 1-sig SystemProgram instruction accepted by bootstrapWire.
  const parts=[
    Buffer.from([1]),
    Buffer.alloc(64,1),
    Buffer.from([1,0,1]),
    Buffer.from([2]),
    keybytes(feePayer),
    keybytes(systemProg),
    Buffer.alloc(32,9), // recent blockhash
    Buffer.from([1]), // 1 instruction
    Buffer.from([1,1,0,4,1,2,3,4]), // progIdx=1, accounts=[0], data=4 bytes
  ];
  return Buffer.concat(parts).toString('base64');
}

const ATTEST_OID='1.3.6.1.4.1.11129.2.1.17';
const OFFICIAL_DIGEST='a'.repeat(64);
const COMMUNITY_DIGEST='b'.repeat(64);

function tagged(tagNumber,child){
  return new asn1js.Constructed({
    idBlock:{tagClass:3,tagNumber},
    value:[child],
  });
}

function toArrayBuffer(buf){
  return buf.buffer.slice(buf.byteOffset,buf.byteOffset+buf.byteLength);
}

async function makeAttestationFixture(overrides={}){
  const cfg={
    challenge:Buffer.from('seeker-attestation-challenge-123').toString('base64'),
    level:2,
    keyLevel:2,
    deviceLocked:true,
    verifiedBootState:0,
    verifiedBootKey:Buffer.alloc(32,0x42),
    origin:0,
    manufacturer:'Solana Mobile Inc.',
    model:'Seeker',
    packageName:'com.neiropay.seeker',
    versionCode:25,
    signerDigestHex:OFFICIAL_DIGEST,
    allApplications:false,
    revoked:false,
    expired:false,
    ...overrides,
  };

  const rootKeys=await crypto.subtle.generateKey({name:'ECDSA',namedCurve:'P-256'},true,['sign','verify']);
  const leafKeys=await crypto.subtle.generateKey({name:'ECDSA',namedCurve:'P-256'},true,['sign','verify']);

  const now=Date.now();
  const rootCert=new Certificate();
  rootCert.version=2;
  rootCert.serialNumber=new asn1js.Integer({value:1001});
  rootCert.issuer.typesAndValues.push(new AttributeTypeAndValue({type:'2.5.4.3',value:new asn1js.Utf8String({value:'Test Attestation Root'})}));
  rootCert.subject.typesAndValues.push(new AttributeTypeAndValue({type:'2.5.4.3',value:new asn1js.Utf8String({value:'Test Attestation Root'})}));
  rootCert.notBefore.value=new Date(now-60_000);
  rootCert.notAfter.value=new Date(now+7*86_400_000);
  rootCert.extensions=[
    new Extension({
      extnID:'2.5.29.19',
      critical:true,
      extnValue:new BasicConstraints({cA:true}).toSchema().toBER(false),
    }),
  ];
  await rootCert.subjectPublicKeyInfo.importKey(rootKeys.publicKey);
  await rootCert.sign(rootKeys.privateKey,'SHA-256');

  const appIdDer=new asn1js.Sequence({
    value:[
      new asn1js.Set({
        value:[
          new asn1js.Sequence({
            value:[
              new asn1js.OctetString({valueHex:toArrayBuffer(Buffer.from(cfg.packageName,'utf8'))}),
              new asn1js.Integer({value:cfg.versionCode}),
            ],
          }),
        ],
      }),
      new asn1js.Set({
        value:[
          new asn1js.OctetString({valueHex:toArrayBuffer(Buffer.from(cfg.signerDigestHex,'hex'))}),
        ],
      }),
    ],
  }).toBER(false);

  const swFields=[tagged(709,new asn1js.OctetString({valueHex:appIdDer}))];
  const hwFields=[
    tagged(1,new asn1js.Set({value:[new asn1js.Integer({value:2})]})),
    tagged(2,new asn1js.Integer({value:3})),
    tagged(10,new asn1js.Integer({value:1})),
    tagged(702,new asn1js.Integer({value:cfg.origin})),
    tagged(704,new asn1js.Sequence({
      value:[
        new asn1js.OctetString({valueHex:toArrayBuffer(cfg.verifiedBootKey)}),
        new asn1js.Boolean({value:cfg.deviceLocked}),
        new asn1js.Enumerated({value:cfg.verifiedBootState}),
      ],
    })),
    tagged(716,new asn1js.OctetString({valueHex:toArrayBuffer(Buffer.from(cfg.manufacturer,'utf8'))})),
    tagged(717,new asn1js.OctetString({valueHex:toArrayBuffer(Buffer.from(cfg.model,'utf8'))})),
  ];
  if(cfg.allApplications)hwFields.push(tagged(600,new asn1js.Null()));

  const keyDescDer=new asn1js.Sequence({
    value:[
      new asn1js.Integer({value:300}),
      new asn1js.Enumerated({value:cfg.level}),
      new asn1js.Integer({value:300}),
      new asn1js.Enumerated({value:cfg.keyLevel}),
      new asn1js.OctetString({valueHex:toArrayBuffer(Buffer.from(cfg.challenge,'base64'))}),
      new asn1js.OctetString({valueHex:new ArrayBuffer(0)}),
      new asn1js.Sequence({value:swFields}),
      new asn1js.Sequence({value:hwFields}),
    ],
  }).toBER(false);

  const leafCert=new Certificate();
  leafCert.version=2;
  leafCert.serialNumber=new asn1js.Integer({value:2002});
  leafCert.issuer.typesAndValues.push(new AttributeTypeAndValue({type:'2.5.4.3',value:new asn1js.Utf8String({value:'Test Attestation Root'})}));
  leafCert.subject.typesAndValues.push(new AttributeTypeAndValue({type:'2.5.4.3',value:new asn1js.Utf8String({value:'Android Keystore Key'})}));
  leafCert.notBefore.value=new Date(now-120_000);
  leafCert.notAfter.value=new Date(cfg.expired?now-1000:now+86_400_000);
  leafCert.extensions=[
    new Extension({
      extnID:ATTEST_OID,
      critical:false,
      extnValue:keyDescDer,
    }),
  ];
  await leafCert.subjectPublicKeyInfo.importKey(leafKeys.publicKey);
  await leafCert.sign(rootKeys.privateKey,'SHA-256');

  const leafB64=Buffer.from(leafCert.toSchema().toBER(false)).toString('base64');
  const rootB64=Buffer.from(rootCert.toSchema().toBER(false)).toString('base64');
  const revoked=cfg.revoked?{[BigInt(2002).toString(16)]:{status:'REVOKED'}}:{};
  return {
    chain:[leafB64,rootB64],
    challenge:cfg.challenge,
    trustSet:{roots:[rootCert],revoked},
  };
}

test('native SDK parameterless calls work before and after listing',()=>{
  const query=normalizeRequest({id:1,jsonrpc:'2.0',method:'getGenesisHash',params:null});
  for(const listed of [true,false])assert.equal(allowed(query,payer,listed),true);
  assert.deepEqual(query.params,[]);
});

test('unknown methods, batches and unrestricted unlisted transactions are denied',()=>{
  for(const b of [
    [],
    rpc('getProgramAccounts',[]),
    rpc('sendTransaction',['invalid',{encoding:'base64'}]),
    rpc('getBalance',[other]),
    rpc('getMultipleAccounts',[Array(101).fill(payer)]),
    rpc('getMultipleAccounts',[[]]),
    rpc('getAccountInfo',['not-a-pubkey']),
    rpc('getSignatureStatuses',[['bad-sig']]),
    rpc('getMinimumBalanceForRentExemption',[-1]),
    rpc('getMinimumBalanceForRentExemption',[99_000_000]),
    rpc('getGenesisHash',['extra']),
  ])assert.equal(allowed(b,payer,false),false);
});

test('txFeePayer extracts accountKeys[0] for Legacy, Versioned v0, and multi-sig transactions',()=>{
  assert.equal(txFeePayer(buildTx({accounts:[payer,other]})),payer);
  assert.equal(txFeePayer(buildTx({version:0,accounts:[payer,other]})),payer);
  assert.equal(txFeePayer(buildTx({sigCount:2,numRequiredSignatures:2,accounts:[payer,other,systemProg]})),payer);
  assert.equal(txFeePayer(buildTx({sigCount:3,version:0,numRequiredSignatures:2,accounts:[other,payer,systemProg]})),other);
  assert.equal(txFeePayer(buildBootstrapTx(payer)),payer);
});

test('txFeePayer rejects truncated, malformed, oversized, and unsupported version transactions',()=>{
  // Unsupported version bytes (v1, v2, v127)
  assert.equal(txFeePayer(buildTx({version:1,accounts:[payer]})),null);
  assert.equal(txFeePayer(buildTx({version:2,accounts:[payer]})),null);
  assert.equal(txFeePayer(buildTx({version:127,accounts:[payer]})),null);

  // Invalid inputs & size bounds
  assert.equal(txFeePayer(null),null);
  assert.equal(txFeePayer(123),null);
  assert.equal(txFeePayer(''),null);
  assert.equal(txFeePayer('A'.repeat(1645)),null);
  assert.equal(txFeePayer(Buffer.alloc(1233,1).toString('base64')),null);

  // Invalid signature counts (0 or >19)
  assert.equal(txFeePayer(Buffer.from([0,1,0,0,1,...keybytes(payer)]).toString('base64')),null);
  assert.equal(txFeePayer(Buffer.concat([Buffer.from([20]),Buffer.alloc(20*64)]).toString('base64')),null);

  // numRequiredSignatures = 0 or > sigCount
  assert.equal(txFeePayer(buildTx({sigCount:1,numRequiredSignatures:0,accounts:[payer]})),null);
  assert.equal(txFeePayer(buildTx({sigCount:1,numRequiredSignatures:2,accounts:[payer,other]})),null);

  // keyCount = 0 or > 64
  assert.equal(txFeePayer(Buffer.concat([Buffer.from([1]),Buffer.alloc(64),Buffer.from([1,0,0,0])]).toString('base64')),null);
  assert.equal(txFeePayer(Buffer.concat([Buffer.from([1]),Buffer.alloc(64),Buffer.from([1,0,0,65]),keybytes(payer)]).toString('base64')),null);

  // Truncated before full first pubkey
  assert.equal(txFeePayer(Buffer.concat([Buffer.from([1]),Buffer.alloc(64),Buffer.from([1,0,0,1]),Buffer.alloc(31)]).toString('base64')),null);
  assert.equal(txFeePayer(Buffer.concat([Buffer.from([1]),Buffer.alloc(64),Buffer.from([0x80,1,0])]).toString('base64')),null);
  assert.equal(txFeePayer(Buffer.concat([Buffer.from([1]),Buffer.alloc(32)]).toString('base64')),null);

  // Non-canonical overlong compact-u16 for sigCount ([0x81, 0x00] = 1)
  assert.equal(txFeePayer(Buffer.concat([Buffer.from([0x81,0x00]),Buffer.alloc(64),Buffer.from([1,0,0,1]),keybytes(payer)]).toString('base64')),null);
});

test('allowed enforces feePayer === payer on sendTransaction and simulateTransaction even when listed',()=>{
  const ownLegacy=buildTx({accounts:[payer,other]});
  const ownV0=buildTx({version:0,accounts:[payer,other]});
  const ownMultiSigV0=buildTx({sigCount:2,version:0,numRequiredSignatures:2,accounts:[payer,other,systemProg]});
  const foreignLegacy=buildTx({accounts:[other,payer]});
  const foreignV0=buildTx({version:0,accounts:[other,payer]});
  const ownV1=buildTx({version:1,accounts:[payer,other]});

  for(const method of ['sendTransaction','simulateTransaction']){
    assert.equal(allowed(rpc(method,[ownLegacy,{encoding:'base64'}]),payer,true),true);
    assert.equal(allowed(rpc(method,[ownV0,{encoding:'base64'}]),payer,true),true);
    assert.equal(allowed(rpc(method,[ownMultiSigV0,{encoding:'base64'}]),payer,true),true);

    // Foreign fee payer MUST be denied even when listed === true
    assert.equal(allowed(rpc(method,[foreignLegacy,{encoding:'base64'}]),payer,true),false);
    assert.equal(allowed(rpc(method,[foreignV0,{encoding:'base64'}]),payer,true),false);
    // Malformed / unsupported version MUST be denied even when listed === true
    assert.equal(allowed(rpc(method,['AAAA',{encoding:'base64'}]),payer,true),false);
    assert.equal(allowed(rpc(method,[ownV1,{encoding:'base64'}]),payer,true),false);
  }

  // Unlisted devices still require bootstrapWire (v0 / arbitrary tx denied, valid bootstrap accepted)
  assert.equal(allowed(rpc('sendTransaction',[ownV0,{encoding:'base64'}]),payer,false),false);
  assert.equal(allowed(rpc('sendTransaction',[buildBootstrapTx(payer),{encoding:'base64'}]),payer,false),true);
  assert.equal(allowed(rpc('sendTransaction',[buildBootstrapTx(other),{encoding:'base64'}]),payer,false),false);
});

test('simulateTransaction caps account reads and rejects unlisted replaceRecentBlockhash',()=>{
  const ownTx=buildTx({accounts:[payer,other]});
  const tooManyListed=rpc('simulateTransaction',[ownTx,{encoding:'base64',accounts:{addresses:Array(17).fill(payer)}}]);
  assert.equal(allowed(tooManyListed,payer,true),false);
  const okListed=rpc('simulateTransaction',[ownTx,{encoding:'base64',accounts:{addresses:[payer,other]}}]);
  assert.equal(allowed(okListed,payer,true),true);
  const badPubkey=rpc('simulateTransaction',[ownTx,{encoding:'base64',accounts:{addresses:['invalid']}}]);
  assert.equal(allowed(badPubkey,payer,true),false);
  const extraParam=rpc('simulateTransaction',[ownTx,{encoding:'base64'},'extra']);
  assert.equal(allowed(extraParam,payer,true),false);
  const unlistedReplace=rpc('simulateTransaction',[buildBootstrapTx(payer),{encoding:'base64',replaceRecentBlockhash:true}]);
  assert.equal(allowed(unlistedReplace,payer,false),false);
});

test('validates signature formats on signature queries',()=>{
  assert.equal(allowed(rpc('getSignatureStatuses',[[validSig]]),payer,false),true);
  assert.equal(allowed(rpc('getSignaturesForAddress',[payer,{limit:50,before:validSig}]),payer,false),true);
  assert.equal(allowed(rpc('getSignaturesForAddress',[payer,{limit:50,before:'invalid'}]),payer,false),false);
  assert.equal(allowed(rpc('getTransaction',[validSig]),payer,true),true);
  assert.equal(allowed(rpc('getTransaction',[validSig]),payer,false),false);
});

test('provider replies preserve u64 account data, set nosniff, and hide provider errors',async()=>{
  const wire='{"jsonrpc":"2.0","id":1,"result":{"value":{"rentEpoch":18446744073709551615}}}';
  const okRes=providerReply({text:wire,decoded:JSON.parse(wire)},1);
  assert.equal(okRes.headers.get('X-Content-Type-Options'),'nosniff');
  assert.equal(await okRes.text(),wire);
  const error={jsonrpc:'2.0',id:1,error:{code:-32002,message:'private provider details'}};
  assert.doesNotMatch(await providerReply({text:JSON.stringify(error),decoded:error},1).text(),/private provider/);
});

test('trustData coalesces concurrent fetches and fails closed when never loaded',async()=>{
  resetTrustCache();
  let calls=0;
  const failingFetch=async()=>{calls++;return new Response(null,{status:503});};
  await assert.rejects(Promise.all([trustData(failingFetch),trustData(failingFetch)]),{message:/Attestation service unavailable/});
  assert.equal(calls,2); // 1 root + 1 status, coalesced across both callers
  resetTrustCache();
});

test('attest enforces official vs community tiers while always requiring genuine locked Seeker hardware',async()=>{
  // Official build passes with allowCommunityBuilds false or true -> tier 'official'
  const official=await makeAttestationFixture();
  const resOfficial=await attest(official.chain,official.challenge,OFFICIAL_DIGEST,official.trustSet,{minVersionCode:20,allowCommunityBuilds:false});
  assert.equal(resOfficial.tier,'official');
  assert.equal(resOfficial.packageName,'com.neiropay.seeker');
  assert.equal(resOfficial.versionCode,25);

  const resOfficialOpen=await attest(official.chain,official.challenge,OFFICIAL_DIGEST,official.trustSet,{minVersionCode:20,allowCommunityBuilds:true});
  assert.equal(resOfficialOpen.tier,'official');
  assert.equal(resOfficialOpen.packageName,'com.neiropay.seeker');

  // Community build (custom package & signer) fails closed when allowCommunityBuilds is false
  const community=await makeAttestationFixture({
    packageName:'org.community.seeker_fork',
    signerDigestHex:COMMUNITY_DIGEST,
    versionCode:1,
  });
  await assert.rejects(
    attest(community.chain,community.challenge,OFFICIAL_DIGEST,community.trustSet,{allowCommunityBuilds:false}),
    {message:/Untrusted device attestation/},
  );

  // Community build succeeds when allowCommunityBuilds is true -> tier 'community'
  const resCommunity=await attest(community.chain,community.challenge,OFFICIAL_DIGEST,community.trustSet,{allowCommunityBuilds:true});
  assert.equal(resCommunity.tier,'community');
  assert.equal(resCommunity.packageName,'org.community.seeker_fork');
  assert.equal(resCommunity.versionCode,1);

  // Empty certDigest with allowCommunityBuilds: true classifies as community (not official)
  const resEmptyDigest=await attest(official.chain,official.challenge,'',official.trustSet,{allowCommunityBuilds:true});
  assert.equal(resEmptyDigest.tier,'community');
  assert.equal(resEmptyDigest.packageName,'com.neiropay.seeker');
  await assert.rejects(
    attest(official.chain,official.challenge,'',official.trustSet,{allowCommunityBuilds:false}),
    {message:/Untrusted device attestation/},
  );

  // Hardware & package invariants MUST still fail even when allowCommunityBuilds is true
  const hardwareFailures=[
    {name:'unlocked bootloader',overrides:{deviceLocked:false,packageName:'org.community.app',signerDigestHex:COMMUNITY_DIGEST}},
    {name:'orange verified boot state',overrides:{verifiedBootState:2,packageName:'org.community.app',signerDigestHex:COMMUNITY_DIGEST}},
    {name:'zero verifiedBootKey',overrides:{verifiedBootKey:Buffer.alloc(32,0),packageName:'org.community.app',signerDigestHex:COMMUNITY_DIGEST}},
    {name:'non-Seeker manufacturer',overrides:{manufacturer:'Google',packageName:'org.community.app',signerDigestHex:COMMUNITY_DIGEST}},
    {name:'non-Seeker model',overrides:{model:'Pixel 9',packageName:'org.community.app',signerDigestHex:COMMUNITY_DIGEST}},
    {name:'software attestation level',overrides:{level:0,packageName:'org.community.app',signerDigestHex:COMMUNITY_DIGEST}},
    {name:'allApplications tag 600',overrides:{allApplications:true,packageName:'org.community.app',signerDigestHex:COMMUNITY_DIGEST}},
    {name:'revoked leaf cert',overrides:{revoked:true,packageName:'org.community.app',signerDigestHex:COMMUNITY_DIGEST}},
    {name:'expired leaf cert',overrides:{expired:true,packageName:'org.community.app',signerDigestHex:COMMUNITY_DIGEST}},
    {name:'invalid single-segment package',overrides:{packageName:'invalidpkg',signerDigestHex:COMMUNITY_DIGEST}},
    {name:'package name over 128 chars',overrides:{packageName:'com.'+'a'.repeat(125),signerDigestHex:COMMUNITY_DIGEST}},
  ];
  for(const {name,overrides} of hardwareFailures){
    const fx=await makeAttestationFixture(overrides);
    await assert.rejects(
      attest(fx.chain,fx.challenge,OFFICIAL_DIGEST,fx.trustSet,{allowCommunityBuilds:true}),
      {message:/Untrusted device attestation/},
      `expected failure for ${name}`,
    );
  }
});
