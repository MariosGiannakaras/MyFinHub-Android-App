// Synthetic PKI generated per test; no real signer, key or personal data.
import { createPrivateKey, createPublicKey, generateKeyPairSync, sign, type KeyObject } from 'node:crypto';
const b=(hex:string)=>Buffer.from(hex,'hex');
function der(tag:Buffer|number,content:Buffer){
  const n=content.length;
  const length=n<128?Buffer.from([n]):n<256?Buffer.from([0x81,n]):Buffer.from([0x82,n>>8,n&255]);
  return Buffer.concat([typeof tag==='number'?Buffer.from([tag]):tag,length,content]);
}
const seq=(...values:Buffer[])=>der(0x30,Buffer.concat(values));
const set=(...values:Buffer[])=>der(0x31,Buffer.concat(values.sort(Buffer.compare)));
const octet=(value:Buffer)=>der(4,value);
const oid=(hex:string)=>der(6,b(hex));
const bool=(value:boolean)=>der(1,Buffer.from([value?255:0]));
function integer(value:number,tag=2){
  let hex=value.toString(16);if(hex.length%2)hex='0'+hex;
  let raw=b(hex);if(raw[0]&128)raw=Buffer.concat([Buffer.from([0]),raw]);return der(tag,raw);
}
function explicit(tag:number,value:Buffer){
  if(tag<31)return der(0xa0+tag,value);
  const bytes=[tag&127];for(let n=tag>>7;n>0;n>>=7)bytes.unshift((n&127)|128);
  return der(Buffer.from([0xbf,...bytes]),value);
}
const name=(value:string)=>seq(set(seq(oid('550403'),der(12,Buffer.from(value)))));
const alg=seq(oid('2a8648ce3d040302')); // ecdsaWithSHA256
function extension(id:string,value:Buffer,critical=false){return seq(oid(id),...(critical?[bool(true)]:[]),octet(value));}
function cert(subject:string,issuer:string,publicKey:KeyObject,issuerKey:KeyObject,serial:number,ext:Buffer[]){
  const tbs=seq(explicit(0,integer(2)),integer(serial),alg,name(issuer),
    seq(der(24,Buffer.from('20200101000000Z')),der(24,Buffer.from('20400101000000Z'))),
    name(subject),publicKey.export({type:'spki',format:'der'}),explicit(3,seq(...ext)));
  const signature=sign('sha256',tbs,issuerKey);
  return seq(tbs,alg,der(3,Buffer.concat([Buffer.from([0]),signature])));
}
import { readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
// Test-only ephemeral root and per-session keys. Never part of the Android APK or Web server.
const [command,dir,slot,nonce] = process.argv.slice(2);
const signerDigest='aa'.repeat(32);
const keyPath=(name:string)=>join(dir,name+'.pem');
const newKey=(name:string)=>{
  const key=generateKeyPairSync('ec',{namedCurve:'prime256v1'}).privateKey;
  writeFileSync(keyPath(name),key.export({type:'pkcs8',format:'pem'}),{mode:0o600,flag:'wx'});
  return key;
};
const privateKey=(name:string)=>createPrivateKey(readFileSync(keyPath(name)));
if(command==='init'){
  const root=newKey('root');
  const rootDer=cert('Synthetic attestation root','Synthetic attestation root',createPublicKey(root),root,1,[
    extension('551d13',seq(bool(true)),true),extension('551d0f',der(3,b('0204')),true),
  ]);
  writeFileSync(join(dir,'root.der'),rootDer,{mode:0o600,flag:'wx'});
  process.stdout.write(rootDer.toString('base64url'));
}else{
  if(!['enroll','unlock'].includes(command)||!['first','second'].includes(slot)||!(/^[A-Za-z0-9_-]{43}$/.test(nonce)))throw Error('Invalid synthetic fixture action');
  const leaf=command==='enroll'?newKey(slot):privateKey(slot);
  const proof=sign('sha256',Buffer.from('myfinhub-android-native-lock/v1\n'+command+'\n'+nonce,'ascii'),leaf).toString('base64url');
  if(command==='unlock'){
    process.stdout.write(JSON.stringify({signature:proof}));
  }else{
    const root=privateKey('root');
    const applicationId=seq(set(seq(octet(Buffer.from('app.myfinhub.android')),integer(1))),set(octet(b(signerDigest))));
    const software=seq(explicit(709,octet(applicationId)));
    const hardware=seq(explicit(1,set(integer(2))),explicit(2,integer(3)),explicit(3,integer(256)),
      explicit(5,set(integer(4))),explicit(10,integer(1)),explicit(503,der(5,Buffer.alloc(0))),
      explicit(702,integer(0)),explicit(704,seq(octet(Buffer.alloc(32,1)),bool(true),integer(0,10),octet(Buffer.alloc(32,2)))));
    const record=seq(integer(300),integer(1,10),integer(300),integer(1,10),
      octet(Buffer.from(nonce,'base64url')),octet(Buffer.alloc(0)),software,hardware);
    const leafDer=cert('Synthetic Android key','Synthetic attestation root',createPublicKey(leaf),root,slot==='first'?2:3,[
      extension('551d13',seq(),true),extension('2b06010401d679020111',record),
    ]);
    process.stdout.write(JSON.stringify({signature:proof,chain:[leafDer,readFileSync(join(dir,'root.der'))].map(x=>x.toString('base64url'))}));
  }
}
