//! Pure Rust core shared by Android, iOS, Desktop and CLI hosts. No JNI, no
//! platform services: every entry point takes wire frames and returns wire frames.
pub mod asmr100;
pub mod books;
pub mod browse;
pub mod contract;
pub mod database;
#[cfg(feature = "device-metrics")]
pub mod device_metrics;
pub mod dictionary;
pub mod dom;
pub mod facade;
pub mod gallery;
pub mod hitomi;
#[cfg(not(target_arch = "wasm32"))]
mod home;
pub mod http_body;
pub mod lan_http;
pub mod lansync;
pub mod library;
pub mod linovelib;
pub mod media;
pub mod merge;
pub mod natural;
pub mod network;
pub mod orchestration;
pub mod progress;
pub mod reading;
pub mod recommend;
pub mod search;
pub mod security;
mod site_ops;
pub mod sites;
mod sitespi;
pub mod text;
pub mod video;
pub mod wire;

mod site_frames;
pub use site_frames::*;

/// Reinterpret a mutable byte slice as the signed byte slice JNI regions require.
pub fn as_i8_mut(bytes: &mut [u8]) -> &mut [i8] {
    bytemuck::cast_slice_mut(bytes)
}

/// Execute one operation by its historical number. The V1 and V2 entry points share this
/// table so an operation number keeps exactly one meaning.
pub fn run_operation(
    kind: i32,
    data: &mut [u8],
    argument: i64,
    limit: i32,
    ascending: bool,
) -> Option<Vec<u8>> {
    let output = match kind {
        5 => natural::order(data),
        10..=12 | 18..=19 | 26..=29 | 90..=93 => search::run(kind, data),
        13..=15 | 47..=49 => sites::run(kind, data),
        16..=17 => browse::run(kind, data),
        20..=21 | 96 => library::run(kind, data),
        22..=25 | 94..=95 => recommend::run(kind, data),
        40..=43 => network::run(kind, data),
        50..=52 => database::run(kind, data),
        53..=55 => progress::run(kind, data),
        60..=69 => merge::run(kind, data),
        70..=79 => dictionary::run(kind, data),
        80..=89 => reading::run(kind, data),
        400..=419 => merge::run(kind, data),
        500..=599 => database::run(kind, data),
        636 => {
            let result = network::run(kind, data);
            security::zeroize_bytes(data);
            result
        }
        600..=699 => network::run(kind, data),
        700..=759 => media::run(kind, data),
        760..=799 => security::run(kind, data),
        800..=809 => lansync::run(kind, data),
        810..=812 => {
            let result = lansync::run(kind, data);
            security::zeroize_bytes(data);
            result
        }
        814..=817 => {
            let result = lansync::run(kind, data);
            security::zeroize_bytes(data);
            result
        }
        813 => lansync::pairing::exchange(data),
        820..=831 | 850..=859 => media::run(kind, data),
        840..=846 => text::run(kind, data),
        867..=869 => {
            let result = orchestration::run(kind, data);
            security::zeroize_bytes(data);
            result
        }
        860..=866 | 870..=873 => orchestration::run(kind, data),
        #[cfg(not(target_arch = "wasm32"))]
        874 => sites::public_route::run(data),
        #[cfg(not(target_arch = "wasm32"))]
        875 => sites::public_call::run(data),
        #[cfg(not(target_arch = "wasm32"))]
        876 => sites::startup(data),
        #[cfg(not(target_arch = "wasm32"))]
        877 => home::run(data),
        #[cfg(not(target_arch = "wasm32"))]
        878 => search::sort_policy(data),
        #[cfg(feature = "device-metrics")]
        900 => Some(device_metrics::snapshot()),
        _ => site_ops::run(kind, data, argument, limit, ascending),
    };
    let limit = if matches!(kind, 805 | 815) {
        MAX_CRYPTO_FRAME + 12
    } else if matches!(kind, 761 | 762 | 766..=769 | 776..=778) {
        MAX_CRYPTO_FRAME
    } else {
        MAX_BYTES
    };
    output.filter(|bytes| bytes.len() <= limit)
}
