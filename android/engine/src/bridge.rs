use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::OnceLock;

use jni::objects::{GlobalRef, JByteArray, JClass, JObject, JString, JValue};
use jni::sys::{jint, jlong, jstring};
use jni::{JNIEnv, JavaVM};
use serde_json::{Value, json};

static HOST: OnceLock<(JavaVM, GlobalRef)> = OnceLock::new();

// Asks the app to run the lyrics check page; blocks until it has a token.
pub fn turnstile() -> anyhow::Result<String> {
    let (vm, host) = HOST.get().ok_or_else(|| anyhow::anyhow!("the app isn't ready"))?;
    let mut env = vm.attach_current_thread()?;
    let token = env.call_method(host, "turnstile", "()Ljava/lang/String;", &[]).and_then(|v| v.l());
    if env.exception_check()? {
        env.exception_clear()?;
        anyhow::bail!("the lyrics check failed");
    }
    let token = token?;
    anyhow::ensure!(!token.is_null(), "the lyrics check gave no token");
    Ok(env.get_string(&JString::from(token))?.into())
}

// The phone's keystore holds the key, so only the app can use it.
pub fn seal(secret: &[u8]) -> anyhow::Result<Vec<u8>> {
    crypt("seal", secret)
}

pub fn unseal(sealed: &[u8]) -> anyhow::Result<Vec<u8>> {
    crypt("unseal", sealed)
}

fn crypt(method: &str, bytes: &[u8]) -> anyhow::Result<Vec<u8>> {
    let (vm, host) = HOST.get().ok_or_else(|| anyhow::anyhow!("the app isn't ready"))?;
    let mut env = vm.attach_current_thread()?;
    let given = env.byte_array_from_slice(bytes)?;
    let made = env.call_method(host, method, "([B)[B", &[JValue::Object(&given)]).and_then(|v| v.l());
    if env.exception_check()? {
        env.exception_clear()?;
        anyhow::bail!("the phone's keystore refused to {method}");
    }
    let made = made?;
    anyhow::ensure!(!made.is_null(), "the phone's keystore couldn't {method}");
    Ok(env.convert_byte_array(JByteArray::from(made))?)
}

fn text(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(Into::into).unwrap_or_default()
}

fn answer(env: &mut JNIEnv, v: Value) -> jstring {
    env.new_string(v.to_string()).map_or(std::ptr::null_mut(), |s| s.into_raw())
}

// A panic in a parser fails its own request, not the app.
fn guarded(f: impl FnOnce() -> anyhow::Result<Value>) -> Value {
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(Ok(v)) => json!({ "ok": v }),
        Ok(Err(e)) => {
            log::warn!("{e:#}");
            json!({ "error": crate::api::told(&e), "kind": crate::api::kind(&e) })
        }
        Err(_) => json!({ "error": "Something went wrong reading YouTube Music's answer", "kind": "panic" }),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_tunr_engine_Native_start<'a>(mut env: JNIEnv<'a>, _: JClass<'a>, host: JObject<'a>, args: JString<'a>) -> jstring {
    #[cfg(target_os = "android")]
    android_logger::init_once(android_logger::Config::default().with_max_level(log::LevelFilter::Info).with_tag("TunrEngine"));
    if let (Ok(vm), Ok(host)) = (env.get_java_vm(), env.new_global_ref(host)) {
        let _ = HOST.set((vm, host));
    }
    let args = text(&mut env, &args);
    let v = guarded(|| crate::api::start(&serde_json::from_str(&args)?));
    answer(&mut env, v)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_tunr_engine_Native_call<'a>(mut env: JNIEnv<'a>, _: JClass<'a>, method: JString<'a>, args: JString<'a>) -> jstring {
    let (method, args) = (text(&mut env, &method), text(&mut env, &args));
    let v = guarded(|| crate::api::call(&method, &serde_json::from_str(&args)?));
    answer(&mut env, v)
}

// The sound for the TV: how much of it was taken.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_tunr_engine_Native_castWrite<'a>(env: JNIEnv<'a>, _: JClass<'a>, pcm: JByteArray<'a>, size: jint) -> jint {
    let mut bytes = vec![0i8; size.max(0) as usize];
    if env.get_byte_array_region(&pcm, 0, &mut bytes).is_err() {
        return 0;
    }
    let bytes: Vec<u8> = bytes.into_iter().map(|b| b as u8).collect();
    crate::cast::write(&bytes) as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_tunr_engine_Native_castHeard<'a>(_: JNIEnv<'a>, _: JClass<'a>) -> jlong {
    crate::cast::heard() as jlong
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_tunr_engine_Native_castDo<'a>(_: JNIEnv<'a>, _: JClass<'a>, what: jint) {
    match what {
        0 => crate::cast::play(false),
        1 => crate::cast::play(true),
        2 => crate::cast::flush(),
        _ => crate::cast::end(),
    }
}
