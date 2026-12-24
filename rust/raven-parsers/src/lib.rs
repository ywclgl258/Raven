//! Bounded parsers, domain rules, SQL and HTTP streams. No JVM references outlive a call.
mod asmr100;
mod books;
mod browse;
mod contract;
mod database;
#[cfg(feature = "device-metrics")]
mod device_metrics;
mod dictionary;
mod dom;
mod gallery;
mod hitomi;
mod http_body;
mod lan_http;
mod library;
mod linovelib;
mod media;
mod merge;
mod natural;
mod network;
mod progress;
mod reading;
mod recommend;
mod search;
mod sites;
mod video;
mod wire;

use jni::{
    objects::{JByteArray, JClass},
    sys::{jboolean, jbyteArray, jint, jlong},
    JNIEnv,
};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr::null_mut;

const MAX_BYTES: usize = 16 << 20;
const MAX_TEXT: usize = 2 << 20;

fn put_int(out: &mut Vec<u8>, n: i32) {
    out.extend_from_slice(&n.to_be_bytes());
}

fn put_text(out: &mut Vec<u8>, text: &str) {
    put_int(out, text.len() as i32);
    out.extend_from_slice(text.as_bytes());
}

/// Execute one operation by its historical number. The V1 and V2 entry points share this
/// table so an operation number keeps exactly one meaning.
pub(crate) fn run_operation(
    kind: jint,
    data: &mut [u8],
    argument: jlong,
    limit: jint,
    ascending: bool,
) -> Option<Vec<u8>> {
    let output = match kind {
        1 => hitomi::page(data, usize::try_from(argument).ok()?, limit, ascending),
        2 | 3 => asmr100::authors(data, if kind == 2 { "va:" } else { "circle:" }),
        4 if argument >= 0 => linovelib::catalog(data, argument),
        5 => natural::order(data),
        10..=12 | 18..=19 | 26..=29 | 90..=93 => search::run(kind, data),
        13..=15 | 47..=49 => sites::run(kind, data),
        16..=17 => browse::run(kind, data),
        20..=21 => library::run(kind, data),
        22..=25 | 94..=95 => recommend::run(kind, data),
        30 => asmr100::tags(data),
        31 => asmr100::tracks(data),
        32 => asmr100::feed::plan(data),
        33 => asmr100::works::page(data),
        34 => asmr100::next_origin(data),
        35..=39 => asmr100::catalog::run(kind, data),
        40..=43 => network::run(kind, data),
        44 => asmr100::works::detail(data),
        45 => asmr100::works::description(data),
        46 => asmr100::track_tree::parse(data),
        50..=52 => database::run(kind, data),
        53..=55 => progress::run(kind, data),
        60..=69 => merge::run(kind, data),
        70..=79 => dictionary::run(kind, data),
        80..=89 => reading::run(kind, data),
        100..=199 | 420..=429 => video::run(kind, data),
        200..=299 => gallery::run(kind, data),
        318 => hitomi::sorted_ids(data.to_vec()),
        319 => hitomi::node_lookup(data, argument as u32),
        300..=317 | 320..=399 => books::run(kind, data),
        400..=419 => merge::run(kind, data),
        500..=599 => database::run(kind, data),
        600..=699 => network::run(kind, data),
        700..=759 => media::run(kind, data),
        #[cfg(feature = "device-metrics")]
        900 => Some(device_metrics::snapshot()),
        _ => None,
    };
    output.filter(|bytes| bytes.len() <= MAX_BYTES)
}

// V1 returns a single big-endian frame. Unsupported content or resource pressure
// returns null, so the original parser can still report its precise domain errors.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_parseV1(
    mut env: JNIEnv,
    _: JClass,
    kind: jint,
    input: JByteArray,
    argument: jlong,
    limit: jint,
    ascending: jboolean,
) -> jbyteArray {
    let result = catch_unwind(AssertUnwindSafe(|| {
        if input.is_null() {
            let _ = env.throw_new("java/lang/IllegalArgumentException", "Missing parser input");
            return None;
        }
        let size = env.get_array_length(&input).ok()? as usize;
        if env.exception_check().ok()? {
            return None;
        }
        let max = if matches!(
            kind,
            1 | 5
                | 31
                | 33
                | 36
                | 63
                | 80
                | 82
                | 83
                | 110
                | 127
                | 318
                | 319
                | 323
                | 340
                | 341
                | 342
                | 343
                | 366
                | 367
                | 372
                | 395
                | 396
                | 512
                | 701
        ) {
            MAX_BYTES
        } else {
            MAX_TEXT
        };
        if !(1..=max).contains(&size) {
            let _ = env.throw_new(
                "java/lang/IllegalArgumentException",
                "Invalid parser input size",
            );
            return None;
        }
        let mut data = Vec::new();
        data.try_reserve_exact(size).ok()?;
        data.resize(size, 0u8);
        env.get_byte_array_region(&input, 0, bytemuck::cast_slice_mut(&mut data))
            .ok()?;
        if env.exception_check().ok()? {
            return None;
        }
        let output = run_operation(kind, &mut data, argument, limit, ascending != 0);
        let output = output?;
        let bytes = env.byte_array_from_slice(&output).ok()?;
        (!env.exception_check().ok()?).then(|| bytes.into_raw())
    }))
    .ok()
    .flatten()
    .unwrap_or(null_mut());
    #[cfg(feature = "device-metrics")]
    device_metrics::record(kind, !result.is_null());
    result
}
