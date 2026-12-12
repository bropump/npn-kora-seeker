// Constructs a single fixed SPL Record write for this operator. All signatures
// are applied locally following owner approval; there is no public RPC entry.
use anyhow::{anyhow,ensure,Result};
use jni::{objects::{JByteArray,JClass,JString},sys::{jboolean,jlong,jstring},JNIEnv};
use kora_lib::transaction::TransactionUtil;
use solana_sdk::{hash::Hash,instruction::{AccountMeta,Instruction},message::{Message,VersionedMessage},pubkey::Pubkey};
use std::str::FromStr;
use spl_associated_token_account_interface::{address::get_associated_token_address_with_program_id,instruction::create_associated_token_account_idempotent};
use crate::withdraw::NEIRO;
const PROGRAM:&str="recr1L3PCGKLbckBqMNcJhuuyU1zgo8nBhfLVsJNwr5";
pub(crate) const LEGACY_SEED: &str = "neiro-kora-fees";

pub(crate) fn validate_device_seed(seed: &str) -> Result<()> {
    ensure!(seed.len() == 32 && seed.bytes().all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b)),
        "Invalid installation listing seed");
    Ok(())
}

#[no_mangle]
pub extern "system" fn Java_com_neiropay_seeker_Engine_setupWire(mut env:JNIEnv,_:JClass,payer:JByteArray,hash:JString,body:JByteArray,signature:JByteArray,rent:jlong,write_record:jboolean,include_ata:jboolean,seed:JString)->jstring{
    let result=std::panic::catch_unwind(std::panic::AssertUnwindSafe(||->Result<String>{
        let payer=Pubkey::try_from(env.convert_byte_array(payer)?.as_slice())?;
        let program=Pubkey::from_str(PROGRAM)?;
        let seed = String::from(env.get_string(&seed)?);
        if seed != LEGACY_SEED { validate_device_seed(&seed)?; }
        let record=Pubkey::create_with_seed(&payer,&seed,&program)?;
        let hash=Hash::from_str(&String::from(env.get_string(&hash)?))?;
        let body=env.convert_byte_array(body)?;
        let signature=env.convert_byte_array(signature)?;
        let mut instructions=Vec::new();
        let mint=Pubkey::from_str(NEIRO)?;
        let token=spl_token_interface::id();
        if include_ata != 0 {
            ensure!(rent >= 0, "Leaving this device cannot close the wallet’s shared fee account");
            instructions.push(create_associated_token_account_idempotent(&payer,&payer,&mint,&token));
        }
        if rent == -1 {
            ensure!(body.is_empty() && signature.is_empty(),"Unexpected close payload");
            instructions.push(Instruction::new_with_bytes(program,&[3],vec![AccountMeta::new(record,false),AccountMeta::new_readonly(payer,true),AccountMeta::new(payer,false)]));
        }else if write_record!=0 {
        ensure!(body.len()+74<=700 && signature.len()==64 && (0..=7_000_000).contains(&rent),"Invalid listing size or rent");
        if rent>0{
            instructions.push(solana_system_interface::instruction::create_account_with_seed(&payer,&record,&payer,&seed,rent as u64,733,&program));
            instructions.push(Instruction::new_with_bytes(program,&[0],vec![AccountMeta::new(record,false),AccountMeta::new_readonly(payer,false)]));
        }
        let mut data=vec![0u8;713];
        data[0]=1;data[9..13].copy_from_slice(&700u32.to_le_bytes());
        data[13..21].copy_from_slice(b"NEIRO069");data[21..23].copy_from_slice(&(body.len() as u16).to_le_bytes());
        data[23..23+body.len()].copy_from_slice(&body);
        data[23+body.len()..87+body.len()].copy_from_slice(&signature);
        instructions.push(Instruction::new_with_bytes(program,&data,vec![AccountMeta::new(record,false),AccountMeta::new_readonly(payer,true)]));
        }
        ensure!(!instructions.is_empty(),"Nothing to update");
        let msg=VersionedMessage::Legacy(Message::new_with_blockhash(&instructions,Some(&payer),&hash));
        ensure!(msg.header().num_required_signatures==1,"Unexpected signing requirement");
        Ok(TransactionUtil::encode_versioned_transaction(&TransactionUtil::new_unsigned_versioned_transaction(msg))?)
    })).unwrap_or_else(|_|Err(anyhow!("Listing construction failed")));
    match result {Ok(v)=>env.new_string(v).map(|s|s.into_raw()).unwrap_or(std::ptr::null_mut()),
        Err(e)=>{let _=env.throw_new("java/lang/IllegalStateException",e.to_string());std::ptr::null_mut()}}
}

#[no_mangle]
pub extern "system" fn Java_com_neiropay_seeker_Engine_feeAddress(mut env:JNIEnv,_:JClass,key:JByteArray)->jstring {
    let derived=(||->Result<String>{
        let owner=Pubkey::try_from(env.convert_byte_array(key)?.as_slice())?;
        Ok(get_associated_token_address_with_program_id(&owner,&Pubkey::from_str(NEIRO)?,&spl_token_interface::id()).to_string())
    })();
    match derived {
        Ok(address)=>env.new_string(address).map(|s|s.into_raw()).unwrap_or(std::ptr::null_mut()),
        Err(e)=>{let _=env.throw_new("java/lang/IllegalArgumentException",e.to_string());std::ptr::null_mut()}
    }
}
