//! `com.trvl.app.player.Dovi.toProfile81(byte[]): byte[]?`: one HEVC UNSPEC62 NAL unit (2-byte header included,
//! emulation prevention bytes in place, no start code) rewritten from Dolby Vision profile 7 to 8.1. Null when the
//! RPU can't be parsed or converted; the caller then drops it.

use dolby_vision::rpu::{ConversionMode, dovi_rpu::DoviRpu};
use jni_sys::{JNIEnv, jbyte, jbyteArray, jclass, jsize};
use std::ptr;

/// Bigger than any real RPU (a few hundred bytes); anything above is refused before it is copied.
const MAX_RPU: jsize = 64 * 1024;

fn convert(nal: &[u8]) -> Option<Vec<u8>> {
    let mut rpu = DoviRpu::parse_unspec62_nalu(nal).ok()?;
    if rpu.dovi_profile != 7 {
        return None;
    }
    rpu.convert_with_mode(ConversionMode::To81).ok()?;
    rpu.write_hevc_unspec62_nalu().ok()
}

#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_com_trvl_app_player_Dovi_toProfile81(
    env: *mut JNIEnv,
    _class: jclass,
    input: jbyteArray,
) -> jbyteArray {
    // SAFETY: env and input come from the JVM for this call; every JNI function used is part of JNI 1.2.
    unsafe {
        let f = &**env;
        if input.is_null() {
            return ptr::null_mut();
        }
        let len = (f.v1_2.GetArrayLength)(env, input);
        if !(0..=MAX_RPU).contains(&len) {
            return ptr::null_mut();
        }
        let mut buf = vec![0u8; len as usize];
        (f.v1_2.GetByteArrayRegion)(env, input, 0, len, buf.as_mut_ptr() as *mut jbyte);
        let Ok(out) = std::panic::catch_unwind(|| convert(&buf)) else {
            return ptr::null_mut();
        };
        let Some(out) = out else { return ptr::null_mut() };
        let result = (f.v1_2.NewByteArray)(env, out.len() as jsize);
        if result.is_null() {
            return ptr::null_mut();
        }
        (f.v1_2.SetByteArrayRegion)(env, result, 0, out.len() as jsize, out.as_ptr() as *const jbyte);
        result
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn rejects_garbage() {
        assert!(super::convert(&[0x7C, 0x01, 1, 2, 3]).is_none());
        assert!(super::convert(&[0u8; 40]).is_none());
    }

    /// Samples from dovi_tool's own test assets (tag libdovi-3.4.0, MIT): start code + RPU without NAL header.
    fn nal(asset: &[u8]) -> Vec<u8> {
        [&[0x7C, 0x01][..], &asset[4..]].concat()
    }

    #[test]
    fn converts_mel_to_81_like_dovi_tool() {
        let out = super::convert(&nal(include_bytes!("../tests/assets/mel_orig.bin"))).expect("converts");
        assert_eq!(out, nal(include_bytes!("../tests/assets/mel_to_81.bin")));
    }

    #[test]
    fn converts_fel_to_a_valid_profile_8_rpu() {
        let out = super::convert(&nal(include_bytes!("../tests/assets/fel_orig.bin"))).expect("converts");
        let rpu = super::DoviRpu::parse_unspec62_nalu(&out).expect("parses");
        assert_eq!(rpu.dovi_profile, 8);
    }

    #[test]
    fn leaves_profile_8_alone() {
        let p8 = super::convert(&nal(include_bytes!("../tests/assets/mel_to_81.bin")));
        assert!(p8.is_none());
    }
}
