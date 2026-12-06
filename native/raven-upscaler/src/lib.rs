mod upscaler;

use jni::objects::{JClass, JIntArray};
use jni::sys::jint;
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

fn throw_illegal_arg(env: &mut JNIEnv, message: &str) {
    let _ = env.throw_new("java/lang/IllegalArgumentException", message);
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_media_reader_NativeImageUpscalerBridge_upscaleArgbNative<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    src_pixels: JIntArray<'local>,
    src_w: jint,
    src_h: jint,
    dst_w: jint,
    dst_h: jint,
    passes: jint,
) -> JIntArray<'local> {
    if src_pixels.is_null() {
        throw_illegal_arg(&mut env, "src_pixels must not be null");
        return JIntArray::default();
    }
    if src_w <= 0 || src_h <= 0 || dst_w <= 0 || dst_h <= 0 {
        throw_illegal_arg(&mut env, "Image dimensions must be positive");
        return JIntArray::default();
    }

    let array_len = match env.get_array_length(&src_pixels) {
        Ok(len) => len,
        Err(_) => {
            throw_illegal_arg(&mut env, "Failed to inspect source pixel array");
            return JIntArray::default();
        }
    };

    let sw = src_w as usize;
    let sh = src_h as usize;
    let dw = dst_w as usize;
    let dh = dst_h as usize;
    let expected_len = match sw.checked_mul(sh) {
        Some(v) if v <= i32::MAX as usize && (array_len as usize) == v => v,
        _ => {
            throw_illegal_arg(&mut env, "Source pixel array length does not match dimensions");
            return JIntArray::default();
        }
    };

    let mut input = vec![0i32; expected_len];
    if env.get_int_array_region(&src_pixels, 0, &mut input).is_err() {
        return JIntArray::default();
    }

    let pass_count = passes.clamp(1, 3) as u8;
    let upscaled = catch_unwind(AssertUnwindSafe(|| {
        upscaler::upscale_argb(&input, sw, sh, dw, dh, pass_count)
    }));

    let output = match upscaled {
        Ok(Ok(pixels)) => pixels,
        Ok(Err(msg)) => {
            throw_illegal_arg(&mut env, &msg);
            return JIntArray::default();
        }
        Err(_) => {
            throw_illegal_arg(&mut env, "Native upscaler panicked unexpectedly");
            return JIntArray::default();
        }
    };

    let out_len = match i32::try_from(output.len()) {
        Ok(v) => v,
        Err(_) => {
            throw_illegal_arg(&mut env, "Output pixel length overflow");
            return JIntArray::default();
        }
    };

    let result = match env.new_int_array(out_len) {
        Ok(arr) => arr,
        Err(_) => return JIntArray::default(),
    };
    if env.set_int_array_region(&result, 0, &output).is_err() {
        return JIntArray::default();
    }
    result
}
