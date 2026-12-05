use crate::wallet::Wallet;
use anyhow::{anyhow, ensure, Result};
use jni::{objects::{JByteArray, JClass, JObject, JString}, sys::{jboolean, jlong, jstring}, JNIEnv};
use kora_lib::transaction::TransactionUtil;
use solana_sdk::{hash::Hash, message::{Message, VersionedMessage}, pubkey::Pubkey};
use spl_associated_token_account_interface::{address::get_associated_token_address_with_program_id, instruction::create_associated_token_account_idempotent};
use std::str::FromStr;

pub(crate) const NEIRO: &str = "CTg3ZgYx79zrE1MteDVkmkcGniiFrK1hJ6yiabropump";

fn transfer_message(from:Pubkey,to:Pubkey,hash:Hash,amount:jlong,token:jboolean)->Result<VersionedMessage>{
        ensure!(amount>0,"Amount must be positive");
        ensure!(to!=from,"Choose a different destination");
        let ix=if token!=0 {
            let mint=Pubkey::from_str(NEIRO)?;
            let program=spl_token_interface::id();
            let from_ata=get_associated_token_address_with_program_id(&from,&mint,&program);
            let dest_ata=get_associated_token_address_with_program_id(&to,&mint,&program);
            vec![create_associated_token_account_idempotent(&from,&to,&mint,&program),
                spl_token_interface::instruction::transfer_checked(&program,&from_ata,&mint,&dest_ata,&from,&[],amount as u64,6)?]
        }else{vec![solana_system_interface::instruction::transfer(&from,&to,amount as u64)]};
        let msg=VersionedMessage::Legacy(Message::new_with_blockhash(&ix,Some(&from),&hash));
        Ok(msg)
}

// Only called from the private owner screen after Android confirms user presence.
// No Kora network method can reach this function.
#[no_mangle]
pub extern "system" fn Java_com_neiropay_seeker_Engine_ownerTransfer(mut env: JNIEnv, _: JClass, handle: JObject, key: JByteArray, recipient: JString, recent: JString, amount: jlong, token: jboolean) -> jstring {
    let result=std::panic::catch_unwind(std::panic::AssertUnwindSafe(||->Result<String>{
        ensure!(amount>0,"Amount must be positive");
        let bytes=env.convert_byte_array(key)?;
        let wallet=Wallet::new(&mut env,handle,&bytes)?;
        let to=Pubkey::from_str(&String::from(env.get_string(&recipient)?))?;
        let hash=Hash::from_str(&String::from(env.get_string(&recent)?))?;
        let msg=transfer_message(wallet.address,to,hash,amount,token)?;
        let sig=wallet.sign(&msg.serialize())?;
        let mut tx=TransactionUtil::new_unsigned_versioned_transaction(msg);
        tx.signatures[0]=sig;
        Ok(format!("{} {}",sig,TransactionUtil::encode_versioned_transaction(&tx)?))
    })).unwrap_or_else(|_|Err(anyhow!("Transfer assembly failed")));
    match result {
        Ok(v)=>env.new_string(v).map(|s|s.into_raw()).unwrap_or(std::ptr::null_mut()),
        Err(e)=>{let _=env.throw_new("java/lang/IllegalStateException",e.to_string());std::ptr::null_mut()}
    }
}

#[no_mangle]
pub extern "system" fn Java_com_neiropay_seeker_Engine_transferDraft(mut env:JNIEnv,_:JClass,source:JString,dest:JString,recent:JString,amount:jlong,token:jboolean)->jstring{
    let result=std::panic::catch_unwind(std::panic::AssertUnwindSafe(||->Result<String>{
        let from=Pubkey::from_str(&String::from(env.get_string(&source)?))?;
        let to=Pubkey::from_str(&String::from(env.get_string(&dest)?))?;
        let hash=Hash::from_str(&String::from(env.get_string(&recent)?))?;
        let msg=transfer_message(from,to,hash,amount,token)?;
        let wire=TransactionUtil::encode_versioned_transaction(&TransactionUtil::new_unsigned_versioned_transaction(msg))?;
        let mint=Pubkey::from_str(NEIRO)?;
        let ata=|wallet:&Pubkey|get_associated_token_address_with_program_id(wallet,&mint,&spl_token_interface::id());
        Ok(format!("{} {} {}",wire,ata(&from),ata(&to)))
    })).unwrap_or_else(|_|Err(anyhow!("Cannot build transfer draft")));
    match result {Ok(v)=>env.new_string(v).map(|s|s.into_raw()).unwrap_or(std::ptr::null_mut()),Err(e)=>{let _=env.throw_new("java/lang/IllegalStateException",e.to_string());std::ptr::null_mut()}}
}
