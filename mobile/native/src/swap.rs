// Fixed Raydium AMM v4 pool, exact-input NEIRO -> wrapped SOL. The temporary
// token account is created, unwrapped and closed atomically in the signed form.
use anyhow::{ensure, Result};
use jni::{objects::{JClass,JString},sys::{jboolean,jlong,jstring},JNIEnv};
use kora_lib::transaction::TransactionUtil;
use solana_sdk::{hash::Hash,instruction::{AccountMeta,Instruction},message::{Message,VersionedMessage},pubkey::Pubkey};
use spl_associated_token_account_interface::address::get_associated_token_address_with_program_id;
use std::str::FromStr;

#[no_mangle]
pub extern "system" fn Java_com_neiropay_seeker_Engine_swapDraft(mut env:JNIEnv,_:JClass,owner:JString,block:JString,seed:JString,amount:jlong,min_out:jlong,rent:jlong,unwrap:jboolean)->jstring{
    let result=(||->Result<String>{
        let payer=Pubkey::from_str(&String::from(env.get_string(&owner)?))?;
        let hash=Hash::from_str(&String::from(env.get_string(&block)?))?;
        let seed=String::from(env.get_string(&seed)?);
        ensure!(seed.len()==32 && seed.bytes().all(|b|b.is_ascii_hexdigit()) && amount>0 && min_out>0 && (1..=4_000_000).contains(&rent),"Invalid swap terms");
        let token=spl_token_interface::id();
        let temp=Pubkey::create_with_seed(&payer,&seed,&token)?;
        let source=get_associated_token_address_with_program_id(&payer,&Pubkey::from_str(crate::withdraw::NEIRO)?,&token);
        let rw=|s:&str| Ok::<_,anyhow::Error>(AccountMeta::new(Pubkey::from_str(s)?,false));
        let accounts=vec![AccountMeta::new_readonly(token,false),
            rw("HvAqakZgurMR2br1eGWPU6EeFcxzmeW8n6Mn7ejEf3DV")?,
            AccountMeta::new_readonly(Pubkey::from_str("5Q544fKrFoe6tsEbD7S8EmxGTJYAKtTVhAW5Q5pge4j1")?,false),
            rw("Aooy1NjoezvhAxrsJGoV35KCfDTxgmQ6TsSb4tUAmjys")?,rw("Axv6REXfurAwU1uSN2To5FPW3ZMbFo1wxhebU7aDnkAm")?,
            AccountMeta::new(source,false),AccountMeta::new(temp,false),AccountMeta::new_readonly(payer,true)];
        let mut data=vec![16];data.extend_from_slice(&amount.to_le_bytes());data.extend_from_slice(&min_out.to_le_bytes());
        let wrapped=Pubkey::from_str("So11111111111111111111111111111111111111112")?;
        let mut ix=vec![solana_system_interface::instruction::create_account_with_seed(&payer,&temp,&payer,&seed,rent as u64,165,&token),
            spl_token_interface::instruction::initialize_account3(&token,&temp,&wrapped,&payer)?,
            Instruction::new_with_bytes(Pubkey::from_str("675kPX9MHTjS2zt1qfr1NYHuzeLXfQM9H24wFSUt1Mp8")?,&data,accounts)];
        if unwrap!=0{ix.push(spl_token_interface::instruction::close_account(&token,&temp,&payer,&payer,&[])?);}
        let msg=VersionedMessage::Legacy(Message::new_with_blockhash(&ix,Some(&payer),&hash));
        let tx=TransactionUtil::new_unsigned_versioned_transaction(msg);
        Ok(format!("{} {}",TransactionUtil::encode_versioned_transaction(&tx)?,temp))
    })();
    match result {Ok(v)=>env.new_string(v).map(|s|s.into_raw()).unwrap_or(std::ptr::null_mut()),Err(e)=>{let _=env.throw_new("java/lang/IllegalArgumentException",e.to_string());std::ptr::null_mut()}}
}
