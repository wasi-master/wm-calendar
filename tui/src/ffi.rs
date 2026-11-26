//! The calendar's core, linked from `libwmcalcore.a` (see build.rs and native/API.md).
//!
//! Four C calls cross the boundary; everything else is JSON. [`Core`] wraps them: it passes
//! the arguments as JSON text, reads the answer's envelope, and gives every returned string
//! back to the core to free.

use std::ffi::{CStr, CString};
use std::fmt;
use std::os::raw::c_char;

use anyhow::{anyhow, Result};
use serde_json::Value;

extern "C" {
    fn wmcal_open(data_dir: *const c_char) -> *mut c_char;
    fn wmcal_call(method: *const c_char, args_json: *const c_char) -> *mut c_char;
    fn wmcal_free(ptr: *mut c_char);
    fn wmcal_close();
}

/// A failure the core answered: its code (`not_found`, `sync_auth`, ...) and its words.
#[derive(Debug, Clone)]
pub struct CoreError {
    pub code: String,
    pub message: String,
}

impl fmt::Display for CoreError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        if self.message.is_empty() {
            write!(f, "{}", self.code)
        } else {
            write!(f, "{}", self.message)
        }
    }
}

impl std::error::Error for CoreError {}

/// The open store. One per process: the core keeps a single store and guards it with a lock,
/// so a `Core` may be shared between threads (a sync runs on its own).
pub struct Core {
    _open: (),
}

impl Core {
    /// Opens the store in `dir`, making it if it is new. Answers the core's `status`.
    pub fn open(dir: &str) -> Result<(Core, Value)> {
        let c = CString::new(dir).map_err(|_| anyhow!("The data folder's name holds a NUL byte"))?;
        // SAFETY: the pointer is a valid NUL-terminated string for the length of the call.
        let raw = unsafe { wmcal_open(c.as_ptr()) };
        let status = take(raw)?;
        Ok((Core { _open: () }, status))
    }

    /// Runs `method` with `args` (a JSON object, or null for none) and answers its body.
    pub fn call(&self, method: &str, args: &Value) -> Result<Value> {
        let m = CString::new(method).map_err(|_| anyhow!("A method name holds a NUL byte"))?;
        let text = if args.is_null() { String::new() } else { args.to_string() };
        // serde_json escapes control characters, so the text never holds a NUL byte.
        let a = CString::new(text).map_err(|_| anyhow!("The arguments hold a NUL byte"))?;
        // SAFETY: both pointers are valid NUL-terminated strings for the length of the call.
        let raw = unsafe { wmcal_call(m.as_ptr(), a.as_ptr()) };
        take(raw)
    }
}

impl Drop for Core {
    fn drop(&mut self) {
        // SAFETY: takes no arguments; closing twice or with nothing open does nothing.
        unsafe { wmcal_close() };
    }
}

// SAFETY: the core serialises calls with its own lock, and `Core` holds no Rust state.
unsafe impl Send for Core {}
unsafe impl Sync for Core {}

/// Reads an answer the core returned, frees it, and unwraps its envelope.
fn take(raw: *mut c_char) -> Result<Value> {
    if raw.is_null() {
        return Err(anyhow!("The calendar core answered nothing (out of memory?)"));
    }
    // SAFETY: the core returns a NUL-terminated UTF-8 string it allocated; it is copied here
    // and then given back to the core exactly once.
    let text = unsafe { CStr::from_ptr(raw) }.to_string_lossy().into_owned();
    unsafe { wmcal_free(raw) };
    let v: Value = serde_json::from_str(&text).map_err(|e| anyhow!("The calendar core's answer is not JSON: {e}"))?;
    match v.get("state").and_then(Value::as_str) {
        Some("ok") => Ok(v.get("json").cloned().unwrap_or(Value::Null)),
        _ => Err(CoreError {
            code: v.get("error").and_then(Value::as_str).unwrap_or("failed").to_string(),
            message: v.get("message").and_then(Value::as_str).unwrap_or("").to_string(),
        }
        .into()),
    }
}
