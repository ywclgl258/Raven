//! Platform-agnostic host facade over the pure Rust core.
//!
//! iOS (Swift), desktop (macOS/Linux/Windows) and C/C++ hosts bind through this
//! module (directly or via `raven-ffi-c`) instead of reaching into internal
//! modules. Every function only forwards to the existing implementation, so the
//! wire contract stays identical to the Android JNI entry points.

pub use crate::lansync::discovery::{
    discover as lansync_discover, start as lansync_discovery_start, stop as lansync_discovery_stop,
};
pub use crate::lansync::{
    authenticated as lansync_authenticated, connect as lansync_connect,
    poll_event as lansync_poll_event, receive as lansync_receive, send as lansync_send,
    start as lansync_start, stop as lansync_stop,
};
use crate::network::https::Failure;
use crate::network::transport_v2;

/// Platform-independent host scheduling. C and JNI bind the same queues and windows.
pub mod scheduling {
    #[cfg(feature = "sqlite")]
    pub use crate::media::file_execution::{
        close_file, probe_file, save_file, start_file, Window, MAX_NAME_BYTES, MAX_UNITS,
    };
    pub use crate::media::file_slots::{
        acquire_file, file_ready, release_file, reserve_file, return_file,
    };
    pub use crate::orchestration::{
        accept_page, begin_scoped, close, enter, leave, subscription, Epochs, PageOutcome,
        PageResponse,
    };
}

/// ABI version exported to foreign hosts.
pub const ABI_VERSION: u32 = 1;

/// Current ABI version.
pub fn abi_version() -> u32 {
    ABI_VERSION
}

/// Run one numbered operation with the historical V1 argument tuple.
pub fn execute_op(
    kind: i32,
    input: &mut [u8],
    argument: i64,
    limit: i32,
    ascending: bool,
) -> Option<Vec<u8>> {
    crate::run_operation(kind, input, argument, limit, ascending)
}

/// Run one V2 request frame against the process dispatcher.
pub fn dispatch_v2(frame: &[u8]) -> Vec<u8> {
    crate::contract::dispatch_global(frame)
}

/// Cancel one in-flight V2 request and return its encoded result frame.
pub fn cancel_v2(request_id: i64) -> Option<Vec<u8>> {
    crate::contract::cancel_frame(request_id)
}

/// Open one streaming V2 HTTP/HTTPS transport.
pub fn http_open_v2(packet: &[u8], roots_der: &[u8], body: Vec<u8>) -> Result<u64, Failure> {
    transport_v2::open_transport(packet, roots_der, body)
}

/// Pull the next encoded event from one V2 stream.
pub fn http_next_v2(handle: u64, wait_ms: i32) -> Option<Vec<u8>> {
    transport_v2::next_frame(handle, wait_ms)
}

/// Release one V2 stream handle.
pub fn http_close_v2(handle: u64) {
    transport_v2::close_transport(handle)
}

/// Advance transport generations and evict clients from older generations.
pub fn http_evict_v2() {
    transport_v2::evict()
}
