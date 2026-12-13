// Adapt encrypted sessions and custom policies in memory. Never serialize the
// per-start password into a user policy, backup, activity or relay response.
use anyhow::{ensure, Result};
use kora_lib::Config;

pub(super) fn configure(text: &str, endpoint: String) -> Result<Config> {
    ensure!(endpoint.starts_with("redis+unix:///") && endpoint.contains("?pass="),
        "The private operator cache is missing");
    let mut config: Config = toml::from_str(text)?;
    let cache = &mut config.kora.cache;
    cache.enabled = true;
    // The Android feed owns a per-provider, five-second maximum lifetime.
    // Both providers use Kora's Jupiter adapter, so a second persistent price
    // cache would survive a feed switch. Keep account and blockhash caching.
    cache.price_ttl = 0;
    cache.url = Some(endpoint);
    Ok(config)
}

// Keep the editable TOML and runtime in sync without rewriting unrelated
// fields or losing comments. Unparseable drafts must remain editable.
fn upgraded_policy(text: &str) -> Option<String> {
    use toml_edit::{value, DocumentMut, Item, Table};
    let mut doc = text.parse::<DocumentMut>().ok()?;
    let kora = doc.get_mut("kora")?.as_table_like_mut()?;
    let cache = kora.entry("cache").or_insert(Item::Table(Table::new())).as_table_like_mut()?;
    match cache.get_mut("enabled") {
        Some(flag) if flag.as_bool() == Some(false) => {
            let decor = flag.as_value()?.decor().clone();
            *flag = value(true);
            *flag.as_value_mut()?.decor_mut() = decor;
        }
        None => { cache.insert("enabled", value(true)); }
        _ => {}
    }
    cache.entry("default_ttl").or_insert(value(300));
    cache.entry("account_ttl").or_insert(value(60));
    cache.entry("price_ttl").or_insert(value(0));
    let out = doc.to_string();
    toml::from_str::<Config>(&out).ok()?;
    Some(out)
}

#[no_mangle]
pub extern "system" fn Java_com_neiropay_seeker_Engine_managedCachePolicy(
    mut env: jni::JNIEnv, _: jni::objects::JClass, policy: jni::objects::JString,
) -> jni::sys::jstring {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let text = String::from(env.get_string(&policy).ok()?);
        let upgraded = upgraded_policy(&text)?;
        if upgraded == text { return None; }
        Some(env.new_string(upgraded).ok()?.into_raw())
    }));
    result.ok().flatten().unwrap_or_else(|| policy.into_raw())
}
