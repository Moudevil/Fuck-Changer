//! JNI bridge for `app.fuckchanger.audio.Engine`.
//!
//! A handle is a boxed `Mutex<Engine>`. Kotlin owns it and must not use it
//! after `destroy`; the mutex lets the UI change settings while audio runs.

use engine::{render, Engine, Params, PARAM_COUNT, PRESETS};
use jni::objects::{JClass, JFloatArray, JShortArray};
use jni::sys::{jfloat, jfloatArray, jint, jlong, jshortArray, jstring};
use jni::JNIEnv;
use std::ptr::null_mut;
use std::sync::{Mutex, MutexGuard, PoisonError};

type Handle = Mutex<Session>;

struct Session {
    engine: Engine,
    pcm: Vec<i16>,
    float: Vec<f32>,
}

fn session<'a>(handle: jlong) -> Option<MutexGuard<'a, Session>> {
    // SAFETY: non-zero handles come from `create` and stay valid until `destroy`.
    let s = unsafe { (handle as *const Handle).as_ref()? };
    Some(s.lock().unwrap_or_else(PoisonError::into_inner))
}

fn read_params(env: &mut JNIEnv, a: &JFloatArray) -> Params {
    let mut v = [0.0f32; PARAM_COUNT];
    match env.get_float_array_region(a, 0, &mut v) {
        Ok(()) => Params::from_slice(&v),
        Err(_) => {
            let _ = env.exception_clear();
            Params::NEUTRAL
        }
    }
}

fn to_i16(v: f32) -> i16 {
    (v * 32767.0) as i16
}

#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_create(
    mut env: JNIEnv,
    _: JClass,
    sample_rate: jint,
    params: JFloatArray,
) -> jlong {
    let p = read_params(&mut env, &params);
    let engine = Engine::new(sample_rate.clamp(8000, 192_000) as u32, p);
    let s = Session { engine, pcm: Vec::new(), float: Vec::new() };
    Box::into_raw(Box::new(Mutex::new(s))) as jlong
}

#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_destroy(_: JNIEnv, _: JClass, h: jlong) {
    if h != 0 {
        // SAFETY: Kotlin calls this once per handle, after its audio thread has ended.
        drop(unsafe { Box::from_raw(h as *mut Handle) });
    }
}

#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_setParams(
    mut env: JNIEnv,
    _: JClass,
    h: jlong,
    params: JFloatArray,
) {
    let p = read_params(&mut env, &params);
    if let Some(mut s) = session(h) {
        s.engine.set_params(p);
    }
}

/// Processes the first `n` samples of `buf` in place.
#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_process(
    env: JNIEnv,
    _: JClass,
    h: jlong,
    buf: JShortArray,
    n: jint,
) {
    let Some(mut guard) = session(h) else { return };
    let s = &mut *guard;
    s.pcm.resize(n.max(0) as usize, 0);
    if env.get_short_array_region(&buf, 0, &mut s.pcm).is_err() {
        return;
    }
    s.float.clear();
    s.float.extend(s.pcm.iter().map(|&v| v as f32 / 32768.0));
    s.engine.process(&mut s.float);
    for (o, &v) in s.pcm.iter_mut().zip(&s.float) {
        *o = to_i16(v);
    }
    let _ = env.set_short_array_region(&buf, 0, &s.pcm);
}

/// Pitch of the speaker in Hz, 0 while not voicing.
#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_detectedHz(
    _: JNIEnv,
    _: JClass,
    h: jlong,
) -> jfloat {
    session(h).and_then(|s| s.engine.detected_hz()).unwrap_or(0.0)
}

#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_render(
    mut env: JNIEnv,
    _: JClass,
    sample_rate: jint,
    params: JFloatArray,
    pcm: JShortArray,
) -> jshortArray {
    let p = read_params(&mut env, &params);
    let run = || -> jni::errors::Result<jshortArray> {
        let mut raw = vec![0i16; env.get_array_length(&pcm)? as usize];
        env.get_short_array_region(&pcm, 0, &mut raw)?;
        let x: Vec<f32> = raw.iter().map(|&v| v as f32 / 32768.0).collect();
        let y: Vec<i16> = render(sample_rate.clamp(8000, 192_000) as u32, p, &x)
            .into_iter()
            .map(to_i16)
            .collect();
        let out = env.new_short_array(y.len() as jint)?;
        env.set_short_array_region(&out, 0, &y)?;
        Ok(out.into_raw())
    };
    run().unwrap_or(null_mut())
}

/// Presets as `id|name` lines, in the same order as `presetParams`.
#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_presetNames(
    env: JNIEnv,
    _: JClass,
) -> jstring {
    let s: Vec<String> = PRESETS.iter().map(|p| format!("{}|{}", p.id, p.name)).collect();
    env.new_string(s.join("\n")).map_or(null_mut(), |s| s.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_presetParams(
    env: JNIEnv,
    _: JClass,
    index: jint,
) -> jfloatArray {
    let p = PRESETS.get(index as usize).map_or(Params::NEUTRAL, |p| p.params);
    let run = || -> jni::errors::Result<jfloatArray> {
        let a = env.new_float_array(PARAM_COUNT as jint)?;
        env.set_float_array_region(&a, 0, &p.to_array())?;
        Ok(a.into_raw())
    };
    run().unwrap_or(null_mut())
}
