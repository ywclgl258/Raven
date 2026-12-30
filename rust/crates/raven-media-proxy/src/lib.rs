//! Raven v2 authenticated loopback media proxy and 4-tier cache (WP-1.5).

pub mod auth;
pub mod cache;
pub mod error;
mod hls;
pub mod refresh;
pub mod server;
pub mod unwrap;

pub use auth::{extract_token_from_request, ProxyToken, TOKEN_BYTES, TOKEN_HEX_LEN};
pub use cache::{
    is_vod_hls_playlist, CacheConfig, CacheDiskDirs, CacheEntry, CacheTier, CacheWriteOptions,
    HlsSessionLease, MediaCacheManager, HLS_VOD_SEEK_MAX_BYTES, HLS_VOD_SEGMENT_MAX_BYTES,
    MP4_SEEK_MAX_BYTES, OPTIONAL_STREAM_MAX_BYTES,
};
pub use error::ProxyError;
pub use hls::{allowed as allowed_media_target, is_playlist as is_hls_playlist};
pub use refresh::{
    should_refresh_on_status, BoxFuture, RefreshCoordinator, RefreshedStreamTarget,
    StreamUrlRefresher,
};
pub use server::{LocalMediaProxyServer, StreamRegistration};
pub use unwrap::{
    check_buffer_limit, detect_media_content_type, parse_single_byte_range, slice_byte_range,
    ByteRange, MediaTransportUnwrapper, PassthroughUnwrapper, PngHeaderUnwrapper, UnwrapResult,
    DEFAULT_BUFFER_PROBE_MAX_BYTES, PNG_CHUNK_IEND, PNG_CHUNK_ROUD, PNG_SIGNATURE,
    ROUD_FLAG_DEFLATED, WRAPPED_RESPONSE_HARD_LIMIT_BYTES,
};
