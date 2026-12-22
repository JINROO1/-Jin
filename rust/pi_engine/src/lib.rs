pub mod engine;
pub mod json_mini;
pub mod launcher;
pub mod pty;
pub mod session;
pub mod workspace_tools;

use std::ffi::{c_char, c_void, CStr, CString};

// Tipos y offsets exactos de JNINativeInterface verificados contra Android NDK r27c jni.h:
//   167: NewStringUTF
//   169: GetStringUTFChars
//   170: ReleaseStringUTFChars
type JObject = *mut c_void;
type JClass = JObject;
type JString = JObject;
type JBoolean = u8;
type JInt = i32;
type JniEnv = *mut *const *const c_void;

const IDX_NEW_STRING_UTF: usize = 167;
const IDX_GET_STRING_UTF_CHARS: usize = 169;
const IDX_RELEASE_STRING_UTF_CHARS: usize = 170;

type NewStringUtfFn = unsafe extern "C" fn(JniEnv, *const c_char) -> JString;
type GetStringUtfCharsFn = unsafe extern "C" fn(JniEnv, JString, *mut JBoolean) -> *const c_char;
type ReleaseStringUtfCharsFn = unsafe extern "C" fn(JniEnv, JString, *const c_char);

unsafe fn env_fn<F: Copy>(env: JniEnv, index: usize) -> Option<F> {
    if env.is_null() {
        return None;
    }
    let table = *env;
    if table.is_null() {
        return None;
    }
    let ptr = *table.add(index);
    if ptr.is_null() {
        return None;
    }
    Some(std::mem::transmute_copy::<*const c_void, F>(&ptr))
}

unsafe fn new_jstring(env: JniEnv, text: &str) -> JString {
    let Some(new_str) = env_fn::<NewStringUtfFn>(env, IDX_NEW_STRING_UTF) else {
        return std::ptr::null_mut();
    };
    let sanitized = if text.as_bytes().contains(&0) {
        text.replace('\0', "")
    } else {
        text.to_string()
    };
    match CString::new(sanitized) {
        Ok(cstr) => new_str(env, cstr.as_ptr()),
        Err(_) => std::ptr::null_mut(),
    }
}

unsafe fn read_jstring(env: JniEnv, js: JString) -> Option<String> {
    if js.is_null() {
        return None;
    }
    let get_chars = env_fn::<GetStringUtfCharsFn>(env, IDX_GET_STRING_UTF_CHARS)?;
    let release_chars = env_fn::<ReleaseStringUtfCharsFn>(env, IDX_RELEASE_STRING_UTF_CHARS)?;
    let ptr = get_chars(env, js, std::ptr::null_mut());
    if ptr.is_null() {
        return None;
    }
    let result = CStr::from_ptr(ptr).to_string_lossy().into_owned();
    release_chars(env, js, ptr);
    Some(result)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_example_engine_PiNativeBridge_nativeEngineVersion(
    env: JniEnv,
    _class: JClass,
) -> JString {
    let json = engine::metadata().to_json();
    new_jstring(env, &json)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_example_engine_PiNativeBridge_nativeBuildLaunchPlan(
    env: JniEnv,
    _class: JClass,
    config_json: JString,
) -> JString {
    let Some(input) = read_jstring(env, config_json) else {
        return new_jstring(env, r#"{"error":"invalid_input"}"#);
    };
    let output = match launcher::LaunchConfig::from_json(&input) {
        Ok(cfg) => launcher::build_launch_plan(&cfg).to_json(),
        Err(err) => format!(r#"{{"error":{}}}"#, json_mini::escape_json_str(&err)),
    };
    new_jstring(env, &output)
}

// ---------- PTY POSIX nativo ----------

#[no_mangle]
pub unsafe extern "system" fn Java_com_example_engine_PiNativeBridge_nativePtySpawn(
    env: JniEnv,
    _class: JClass,
    config_json: JString,
) -> JString {
    let Some(input) = read_jstring(env, config_json) else {
        return new_jstring(env, r#"{"ok":false,"error":"invalid_input"}"#);
    };
    new_jstring(env, &pty::spawn_from_json(&input))
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_example_engine_PiNativeBridge_nativePtyRead(
    env: JniEnv,
    _class: JClass,
    master_fd: JInt,
    max_bytes: JInt,
    timeout_ms: JInt,
) -> JString {
    new_jstring(
        env,
        &pty::read_chunk_json(master_fd, max_bytes.max(256) as usize, timeout_ms),
    )
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_example_engine_PiNativeBridge_nativePtyWrite(
    env: JniEnv,
    _class: JClass,
    master_fd: JInt,
    data: JString,
) -> JInt {
    let Some(input) = read_jstring(env, data) else {
        return -1;
    };
    pty::write_bytes(master_fd, &input)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_example_engine_PiNativeBridge_nativePtyResize(
    _env: JniEnv,
    _class: JClass,
    master_fd: JInt,
    rows: JInt,
    cols: JInt,
) -> JBoolean {
    if pty::resize_pty(master_fd, rows, cols) { 1 } else { 0 }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_example_engine_PiNativeBridge_nativePtyClose(
    _env: JniEnv,
    _class: JClass,
    master_fd: JInt,
    pid: JInt,
) -> JInt {
    pty::close_pty(master_fd, pid)
}

// ---------- Herramientas de workspace & compactación ----------

#[no_mangle]
pub unsafe extern "system" fn Java_com_example_engine_PiNativeBridge_nativeExecuteTool(
    env: JniEnv,
    _class: JClass,
    request_json: JString,
) -> JString {
    let Some(input) = read_jstring(env, request_json) else {
        return new_jstring(env, r#"{"ok":false,"error":"invalid_input"}"#);
    };
    new_jstring(env, &workspace_tools::execute_tool_json(&input))
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_example_engine_PiNativeBridge_nativeEstimateTokens(
    env: JniEnv,
    _class: JClass,
    text: JString,
) -> JInt {
    let Some(input) = read_jstring(env, text) else {
        return 0;
    };
    session::estimate_tokens(&input).min(i32::MAX as u64) as JInt
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_example_engine_PiNativeBridge_nativeCompactSession(
    env: JniEnv,
    _class: JClass,
    messages_json: JString,
) -> JString {
    let Some(input) = read_jstring(env, messages_json) else {
        return new_jstring(env, r#"{"ok":false,"error":"invalid_input"}"#);
    };
    new_jstring(env, &session::compact_messages_json(&input))
}
