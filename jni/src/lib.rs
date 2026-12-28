//! JNI bridge for `app.fuckchanger.audio.Engine`.
//!
//! A handle is a boxed `Mutex<Engine>`. Kotlin owns it and must not use it
//! after `destroy`; the mutex lets the UI change settings while audio runs.

use engine::{
    match_voice, param_names, render_while, resample, spectrogram, Engine, Params, Print, PARAM_COUNT, PRESETS, PRINT_LEN,
};
use jni::objects::{JClass, JFloatArray, JObject, JShortArray};
use jni::sys::{jboolean, jfloat, jfloatArray, jint, jlong, jshortArray, jstring};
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

fn rate(v: jint) -> u32 {
    v.clamp(8000, 192_000) as u32
}

fn read_pcm(env: &JNIEnv, a: &JShortArray) -> jni::errors::Result<Vec<f32>> {
    let mut raw = vec![0i16; env.get_array_length(a)? as usize];
    env.get_short_array_region(a, 0, &mut raw)?;
    Ok(raw.iter().map(|&v| v as f32 / 32768.0).collect())
}

fn new_pcm(env: &JNIEnv, x: &[f32]) -> jni::errors::Result<jshortArray> {
    let pcm: Vec<i16> = x.iter().map(|&v| to_i16(v)).collect();
    let out = env.new_short_array(pcm.len() as jint)?;
    env.set_short_array_region(&out, 0, &pcm)?;
    Ok(out.into_raw())
}

fn new_floats(env: &JNIEnv, x: &[f32]) -> jni::errors::Result<jfloatArray> {
    let out = env.new_float_array(x.len() as jint)?;
    env.set_float_array_region(&out, 0, x)?;
    Ok(out.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_create(
    mut env: JNIEnv,
    _: JClass,
    sample_rate: jint,
    params: JFloatArray,
) -> jlong {
    let p = read_params(&mut env, &params);
    let engine = Engine::new(rate(sample_rate), p);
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

/// Tells the engine the speaker's usual pitch; `lock` stops further learning.
#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_assumeSpeaker(
    _: JNIEnv,
    _: JClass,
    h: jlong,
    hz: jfloat,
    lock: jboolean,
) {
    if let Some(mut s) = session(h) {
        s.engine.assume_speaker(hz, lock != 0);
    }
}

#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_render(
    mut env: JNIEnv,
    _: JClass,
    sample_rate: jint,
    params: JFloatArray,
    pcm: JShortArray,
    wanted: JObject,
) -> jshortArray {
    let p = read_params(&mut env, &params);
    let Ok(x) = read_pcm(&env, &pcm) else { return null_mut() };
    let keep_on = || {
        let answer = env.call_method(&wanted, "getAsBoolean", "()Z", &[]);
        answer.and_then(|v| v.z()).unwrap_or(false)
    };
    match render_while(rate(sample_rate), p, &x, keep_on) {
        Some(y) => new_pcm(&env, &y).unwrap_or(null_mut()),
        None => null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_resample(
    env: JNIEnv,
    _: JClass,
    pcm: JShortArray,
    from: jint,
    to: jint,
) -> jshortArray {
    read_pcm(&env, &pcm)
        .and_then(|x| new_pcm(&env, &resample(&x, rate(from), rate(to))))
        .unwrap_or(null_mut())
}

/// Rows of 513 magnitudes for the AI voice model, from 22.05 kHz audio.
#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_spectrogram(
    env: JNIEnv,
    _: JClass,
    pcm: JShortArray,
) -> jfloatArray {
    read_pcm(&env, &pcm)
        .and_then(|x| new_floats(&env, &spectrogram(&x)))
        .unwrap_or(null_mut())
}

/// Voice summary for `matchVoice`, or null without enough speech. The first
/// value is the usual pitch in Hz.
#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_voicePrint(
    env: JNIEnv,
    _: JClass,
    sample_rate: jint,
    pcm: JShortArray,
) -> jfloatArray {
    let Ok(x) = read_pcm(&env, &pcm) else { return null_mut() };
    Print::of(rate(sample_rate), &x)
        .and_then(|p| new_floats(&env, &p.to_vec()).ok())
        .unwrap_or(null_mut())
}

/// Settings that move the first voice towards the second, or null.
#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_matchVoice(
    env: JNIEnv,
    _: JClass,
    from: JFloatArray,
    to: JFloatArray,
) -> jfloatArray {
    let read = |a: &JFloatArray| {
        let mut v = [0.0f32; PRINT_LEN];
        if env.get_array_length(a).ok()? as usize != PRINT_LEN {
            return None;
        }
        env.get_float_array_region(a, 0, &mut v).ok()?;
        Print::from_slice(&v)
    };
    let (Some(from), Some(to)) = (read(&from), read(&to)) else { return null_mut() };
    new_floats(&env, &match_voice(&from, &to).to_array()).unwrap_or(null_mut())
}

/// Parameter names, one per line, in array order.
#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_paramNames(
    env: JNIEnv,
    _: JClass,
) -> jstring {
    env.new_string(param_names().join("\n")).map_or(null_mut(), |s| s.into_raw())
}

/// Presets as `id|group|name|hint` lines, in the same order as `presetParams`.
#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_presetNames(
    env: JNIEnv,
    _: JClass,
) -> jstring {
    let s: Vec<String> = PRESETS
        .iter()
        .map(|p| [p.id, p.group, p.name, p.hint].join("|"))
        .collect();
    env.new_string(s.join("\n")).map_or(null_mut(), |s| s.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_app_fuckchanger_audio_Engine_presetParams(
    env: JNIEnv,
    _: JClass,
    index: jint,
) -> jfloatArray {
    let p = PRESETS.get(index as usize).map_or(Params::NEUTRAL, |p| p.params);
    new_floats(&env, &p.to_array()).unwrap_or(null_mut())
}
