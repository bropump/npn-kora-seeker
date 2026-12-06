// Display-only decoding. No network lookups, signing or changes to the message.
use jni::{
    objects::{JClass, JString},
    sys::jstring,
    JNIEnv,
};
use kora_lib::transaction::TransactionUtil;
use serde_json::{json, Value};
use solana_sdk::pubkey::Pubkey;
use spl_associated_token_account_interface::address::get_associated_token_address_with_program_id;
use std::str::FromStr;

const COMPUTE: &str = "ComputeBudget111111111111111111111111111111";
const RECORD: &str = "recr1L3PCGKLbckBqMNcJhuuyU1zgo8nBhfLVsJNwr5";
const MEMO: &str = "MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr";

fn units(raw: u64, decimals: usize) -> String {
    let n = 10u64.pow(decimals as u32);
    let s = format!("{}.{:0decimals$}", raw / n, raw % n);
    s.trim_end_matches('0').trim_end_matches('.').into()
}

fn short(key: &str) -> String {
    if key.len() > 14 {
        format!("{}…{}", &key[..6], &key[key.len() - 6..])
    } else {
        key.into()
    }
}

fn describe(wire: &str, recipient: &str) -> Option<Value> {
    if wire.len() > 1644 {
        return None;
    }
    let tx = TransactionUtil::decode_b64_transaction(wire).ok()?;
    let keys = tx.message.static_account_keys();
    let payer = keys.first()?;
    let token = spl_token_interface::id();
    let mint = Pubkey::from_str(crate::withdraw::NEIRO).ok()?;
    let fees = get_associated_token_address_with_program_id(
        &Pubkey::from_str(recipient).ok()?,
        &mint,
        &token,
    );
    let mut actions = Vec::new();
    let mut memo = String::new();
    let mut record = None;
    let mut setup = false;
    let mut fee_transfer = false;
    for ix in tx.message.instructions() {
        let program = keys
            .get(ix.program_id_index as usize)
            .map(ToString::to_string)
            .unwrap_or_default();
        let data = ix.data.as_slice();
        let key = |n: usize| ix.accounts.get(n).and_then(|&i| keys.get(i as usize));
        let target = |n| {
            key(n)
                .map(|k| short(&k.to_string()))
                .unwrap_or_else(|| "lookup account".into())
        };
        match program.as_str() {
            COMPUTE => continue,
            MEMO | "Memo1UhkJRfHyvLMcVucJwxXeuD728EqVDDwQDxFMNo" => {
                if let Ok(text) = std::str::from_utf8(data) {
                    memo = text
                        .chars()
                        .filter(|c| {
                            !c.is_control()
                                && !matches!(*c,'\u{202a}'..='\u{202e}'|'\u{2066}'..='\u{2069}')
                        })
                        .take(96)
                        .collect();
                }
                if memo.trim().is_empty() {
                    actions.push("Memo".into());
                }
            }
            RECORD => {
                let purpose = if data.first() == Some(&1) && data.get(13..21) == Some(b"NEIROID1") {
                    let name = std::str::from_utf8(data.get(21..45).unwrap_or_default())
                        .unwrap_or("")
                        .trim_end_matches('\0');
                    if name.is_empty()
                        || !name.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'_')
                    {
                        "Neiro ID registration".into()
                    } else {
                        format!("Register Neiro ID @{name}")
                    }
                } else if data.first() == Some(&1) && data.get(13..17) == Some(b"NLK2") {
                    "Update Neiro ID links".into()
                } else if data == [3] {
                    format!("Close record {}", target(0))
                } else {
                    format!("Update record {}", target(0))
                };
                record = Some(purpose);
            }
            "11111111111111111111111111111111" if data.len() == 12 && data[..4] == [2, 0, 0, 0] => {
                let amount = u64::from_le_bytes(data[4..12].try_into().ok()?);
                actions.push(format!("{} SOL to {}", units(amount, 9), target(1)));
            }
            "11111111111111111111111111111111"
                if data.starts_with(&[3, 0, 0, 0]) || data.starts_with(&[0, 0, 0, 0]) =>
            {
                setup = true
            }
            "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL" => setup = true,
            "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
                if data.len() == 10 && data[0] == 12 && data[9] == 6 && key(1) == Some(&mint) =>
            {
                if key(2) == Some(&fees) {
                    fee_transfer = true;
                } else {
                    let amount = u64::from_le_bytes(data[1..9].try_into().ok()?);
                    actions.push(format!("{} NEIRO to {}", units(amount, 6), target(2)));
                }
            }
            "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA" => actions.push("Token operation".into()),
            "" => actions.push("Solana program call (address lookup)".into()),
            _ => actions.push(format!("Program {}", short(&program))),
        }
    }
    if let Some(record) = record {
        actions.insert(0, record);
    }
    if actions.is_empty() && setup {
        actions.push("Account setup".into());
    }
    if actions.is_empty() && fee_transfer {
        actions.push("Operator fee transfer".into());
    }
    if !memo.trim().is_empty() {
        actions.push(format!("Memo: {memo}"));
    }
    Some(
        json!({"purpose":actions.join(" · "), "payer":payer.to_string(),
        "signature":tx.signatures.first().map(ToString::to_string)}),
    )
}

#[no_mangle]
pub extern "system" fn Java_com_neiropay_seeker_Engine_describeTransaction(
    mut env: JNIEnv,
    _: JClass,
    wire: JString,
    recipient: JString,
) -> jstring {
    let result = (|| {
        let wire: String = env.get_string(&wire).ok()?.into();
        let recipient: String = env.get_string(&recipient).ok()?.into();
        describe(&wire, &recipient)
    })();
    result
        .and_then(|v| env.new_string(v.to_string()).ok())
        .map(JString::into_raw)
        .unwrap_or(std::ptr::null_mut())
}
