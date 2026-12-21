//! A `trvl://` stream protocol for libmpv whose callbacks call `com.trvl.app.player.MpvStream`, so mpv reads the video
//! through the app's own Media3 DataSource (parallel ranges, size caps, expired-link recovery) instead of FFmpeg's HTTP.
//!
//! `mpv_stream_cb_add_ro` is looked up at runtime (dlopen/dlsym) in the libmpv.so the libmpv-android AAR already
//! loaded, so this crate builds without that library on the build machine and doesn't couple to its link layout.
//!
//! Threads: mpv calls open/read/seek/size/close on its own demuxer threads, and cancel from any thread. A native thread
//! is attached to the JVM on first use and detached when it exits (thread-local guard): ART aborts on a native thread
//! that exits while still attached.

use jni_sys::{
    JNI_OK, JNI_VERSION_1_6, JNIEnv, JavaVM, jclass, jint, jlong, jmethodID, jobject, jvalue,
};
use std::cell::Cell;
use std::ffi::{c_char, c_int, c_void};
use std::ptr;
use std::sync::OnceLock;

// mpv/client.h and mpv/stream_cb.h (client API 2.x, mpv 0.42).
const MPV_ERROR_LOADING_FAILED: c_int = -13;
const MPV_ERROR_UNSUPPORTED: c_int = -18;
const MPV_ERROR_GENERIC: c_int = -20;

#[repr(C)]
struct StreamCbInfo {
    cookie: *mut c_void,
    read_fn: Option<unsafe extern "C" fn(*mut c_void, *mut c_char, u64) -> i64>,
    seek_fn: Option<unsafe extern "C" fn(*mut c_void, i64) -> i64>,
    size_fn: Option<unsafe extern "C" fn(*mut c_void) -> i64>,
    close_fn: Option<unsafe extern "C" fn(*mut c_void)>,
    cancel_fn: Option<unsafe extern "C" fn(*mut c_void)>,
}

type OpenFn = unsafe extern "C" fn(*mut c_void, *mut c_char, *mut StreamCbInfo) -> c_int;
type AddRoFn = unsafe extern "C" fn(*mut c_void, *const c_char, *mut c_void, OpenFn) -> c_int;

unsafe extern "C" {
    fn dlopen(filename: *const c_char, flag: c_int) -> *mut c_void;
    fn dlsym(handle: *mut c_void, symbol: *const c_char) -> *mut c_void;
}
const RTLD_NOW: c_int = 2;

struct Jvm {
    vm: *mut JavaVM,
    class: jclass,
    open: jmethodID,
    read: jmethodID,
    seek: jmethodID,
    size: jmethodID,
    close: jmethodID,
    cancel: jmethodID,
}
// SAFETY: a JavaVM pointer, a global class reference and method ids are valid on every thread.
unsafe impl Send for Jvm {}
unsafe impl Sync for Jvm {}

static JVM: OnceLock<Jvm> = OnceLock::new();

/// Detaches the thread from the JVM when it exits, if this crate attached it.
struct Attached(*mut JavaVM);
impl Drop for Attached {
    fn drop(&mut self) {
        // SAFETY: the VM outlives every thread of the process.
        unsafe { ((**self.0).v1_4.DetachCurrentThread)(self.0) };
    }
}
thread_local! {
    static ATTACHED: Cell<Option<Attached>> = const { Cell::new(None) };
}

/// This thread's JNIEnv, attaching it (as a daemon) the first time.
unsafe fn env(jvm: &Jvm) -> Option<*mut JNIEnv> {
    unsafe {
        let mut env: *mut c_void = ptr::null_mut();
        if ((**jvm.vm).v1_4.GetEnv)(jvm.vm, &mut env, JNI_VERSION_1_6) == JNI_OK {
            return Some(env as *mut JNIEnv);
        }
        if ((**jvm.vm).v1_4.AttachCurrentThreadAsDaemon)(jvm.vm, &mut env, ptr::null_mut()) != JNI_OK {
            return None;
        }
        ATTACHED.with(|a| a.set(Some(Attached(jvm.vm))));
        Some(env as *mut JNIEnv)
    }
}

/// Clears a pending Java exception; true if there was one (the Kotlin side catches its own, so this is a backstop).
unsafe fn failed(env: *mut JNIEnv) -> bool {
    unsafe {
        let f = &**env;
        if (f.v1_2.ExceptionCheck)(env) {
            (f.v1_2.ExceptionClear)(env);
            true
        } else {
            false
        }
    }
}

unsafe fn call_long(env: *mut JNIEnv, jvm: &Jvm, m: jmethodID, args: &[jvalue]) -> Option<jlong> {
    unsafe {
        let r = ((**env).v1_2.CallStaticLongMethodA)(env, jvm.class, m, args.as_ptr());
        if failed(env) { None } else { Some(r) }
    }
}

unsafe fn call_void(env: *mut JNIEnv, jvm: &Jvm, m: jmethodID, args: &[jvalue]) {
    unsafe {
        ((**env).v1_2.CallStaticVoidMethodA)(env, jvm.class, m, args.as_ptr());
        failed(env);
    }
}

/// The cookie mpv hands back to every callback is the Kotlin session id itself, not a pointer: nothing native is
/// allocated per stream, so a late cancel can never touch freed memory.
fn id(cookie: *mut c_void) -> jlong {
    cookie as usize as jlong
}

#[unsafe(no_mangle)]
pub unsafe extern "system" fn JNI_OnLoad(vm: *mut JavaVM, _reserved: *mut c_void) -> jint {
    // SAFETY: called once by the JVM on the loading thread, which has the app's class loader (FindClass from an mpv
    // thread would only see system classes, hence the lookups here).
    unsafe {
        let mut e: *mut c_void = ptr::null_mut();
        if ((**vm).v1_4.GetEnv)(vm, &mut e, JNI_VERSION_1_6) != JNI_OK {
            return -1;
        }
        let env = e as *mut JNIEnv;
        let f = &**env;
        let local = (f.v1_2.FindClass)(env, c"com/trvl/app/player/MpvStream".as_ptr());
        if local.is_null() || failed(env) {
            return -1;
        }
        let class = (f.v1_2.NewGlobalRef)(env, local) as jclass;
        (f.v1_2.DeleteLocalRef)(env, local);
        let method = |name: &std::ffi::CStr, sig: &std::ffi::CStr| (f.v1_2.GetStaticMethodID)(env, class, name.as_ptr(), sig.as_ptr());
        let jvm = Jvm {
            vm,
            class,
            open: method(c"cbOpen", c"(Ljava/lang/String;)J"),
            read: method(c"cbRead", c"(JLjava/nio/ByteBuffer;)J"),
            seek: method(c"cbSeek", c"(JJ)J"),
            size: method(c"cbSize", c"(J)J"),
            close: method(c"cbClose", c"(J)V"),
            cancel: method(c"cbCancel", c"(J)V"),
        };
        if failed(env) || [jvm.open, jvm.read, jvm.seek, jvm.size, jvm.close, jvm.cancel].iter().any(|m| m.is_null()) {
            return -1;
        }
        let _ = JVM.set(jvm);
        JNI_VERSION_1_6
    }
}

/// `MpvStream.nativeRegister(instance)`: registers `trvl://` on the mpv core behind an `MPVLib.nativeInstance`, whose
/// first word is the `mpv_handle*` (libmpv-android 1.1.0's `libplayer.so` passes exactly that to `mpv_initialize`;
/// checked by disassembly on every ABI, see MpvStream.kt). Returns mpv's result: >= 0 on success.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_com_trvl_app_player_MpvStream_nativeRegister(
    _env: *mut JNIEnv,
    _class: jclass,
    instance: jlong,
) -> jint {
    unsafe {
        if instance == 0 || JVM.get().is_none() {
            return MPV_ERROR_GENERIC;
        }
        let handle = *(instance as usize as *const *mut c_void);
        if handle.is_null() {
            return MPV_ERROR_GENERIC;
        }
        let lib = dlopen(c"libmpv.so".as_ptr(), RTLD_NOW);
        if lib.is_null() {
            return MPV_ERROR_GENERIC;
        }
        let sym = dlsym(lib, c"mpv_stream_cb_add_ro".as_ptr());
        if sym.is_null() {
            return MPV_ERROR_UNSUPPORTED;
        }
        let add_ro: AddRoFn = std::mem::transmute(sym);
        add_ro(handle, c"trvl".as_ptr(), ptr::null_mut(), open_fn)
    }
}

unsafe extern "C" fn open_fn(_user: *mut c_void, uri: *mut c_char, info: *mut StreamCbInfo) -> c_int {
    unsafe {
        let Some(jvm) = JVM.get() else { return MPV_ERROR_LOADING_FAILED };
        let Some(env) = env(jvm) else { return MPV_ERROR_LOADING_FAILED };
        let f = &**env;
        let juri = (f.v1_2.NewStringUTF)(env, uri);
        if juri.is_null() || failed(env) {
            return MPV_ERROR_LOADING_FAILED;
        }
        let id = call_long(env, jvm, jvm.open, &[jvalue { l: juri as jobject }]);
        (f.v1_2.DeleteLocalRef)(env, juri);
        let Some(id) = id.filter(|&id| id >= 0) else { return MPV_ERROR_LOADING_FAILED };
        *info = StreamCbInfo {
            cookie: id as usize as *mut c_void,
            read_fn: Some(read_fn),
            seek_fn: Some(seek_fn),
            size_fn: Some(size_fn),
            close_fn: Some(close_fn),
            cancel_fn: Some(cancel_fn),
        };
        0
    }
}

/// Bytes read, 0 at the end, -1 on error.
unsafe extern "C" fn read_fn(cookie: *mut c_void, buf: *mut c_char, nbytes: u64) -> i64 {
    unsafe {
        let Some(jvm) = JVM.get() else { return -1 };
        let Some(env) = env(jvm) else { return -1 };
        let f = &**env;
        // mpv's own buffer as a direct ByteBuffer: Kotlin writes into it, no second copy here.
        let out = (f.v1_4.NewDirectByteBuffer)(env, buf as *mut c_void, nbytes.min(i32::MAX as u64) as jlong);
        if out.is_null() || failed(env) {
            return -1;
        }
        let n = call_long(env, jvm, jvm.read, &[jvalue { j: id(cookie) }, jvalue { l: out }]);
        (f.v1_2.DeleteLocalRef)(env, out);
        match n {
            Some(n) if n >= 0 && n as u64 <= nbytes => n,
            _ => -1,
        }
    }
}

unsafe extern "C" fn seek_fn(cookie: *mut c_void, offset: i64) -> i64 {
    unsafe {
        let Some(jvm) = JVM.get() else { return MPV_ERROR_GENERIC as i64 };
        let Some(env) = env(jvm) else { return MPV_ERROR_GENERIC as i64 };
        match call_long(env, jvm, jvm.seek, &[jvalue { j: id(cookie) }, jvalue { j: offset }]) {
            Some(p) if p >= 0 => p,
            _ => MPV_ERROR_GENERIC as i64,
        }
    }
}

unsafe extern "C" fn size_fn(cookie: *mut c_void) -> i64 {
    unsafe {
        let Some(jvm) = JVM.get() else { return MPV_ERROR_UNSUPPORTED as i64 };
        let Some(env) = env(jvm) else { return MPV_ERROR_UNSUPPORTED as i64 };
        match call_long(env, jvm, jvm.size, &[jvalue { j: id(cookie) }]) {
            Some(s) if s >= 0 => s,
            _ => MPV_ERROR_UNSUPPORTED as i64,
        }
    }
}

/// Called once per stream.
unsafe extern "C" fn close_fn(cookie: *mut c_void) {
    unsafe {
        let Some(jvm) = JVM.get() else { return };
        let Some(env) = env(jvm) else { return };
        call_void(env, jvm, jvm.close, &[jvalue { j: id(cookie) }]);
    }
}

/// From any thread: unblocks a read in progress (mpv is stopping or replacing the file).
unsafe extern "C" fn cancel_fn(cookie: *mut c_void) {
    unsafe {
        let Some(jvm) = JVM.get() else { return };
        let Some(env) = env(jvm) else { return };
        call_void(env, jvm, jvm.cancel, &[jvalue { j: id(cookie) }]);
    }
}
