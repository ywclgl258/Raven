//! Raven v2 networking layer (WP-1.3).

pub mod client;
pub mod cookie_jar;
pub mod dns;
pub mod error;
pub mod pacer;
pub mod redirect_cache;
pub mod webdav;

pub use client::{
    execute_with_redirect_guard, execute_with_redirect_policy, image_referer_for_target, is_credential_header,
    is_credential_stripped_profile, same_origin, sanitize_headers_for_profile,
    strip_credential_headers, strip_sensitive_headers_on_cross_host_redirect,
    strip_sensitive_headers_with_allowed_hosts, ClientProfile, RavenHttpPool, CREDENTIAL_HEADERS,
    DEFAULT_MAX_REDIRECTS, ISRG_ROOT_X1_PEM,
};
pub use cookie_jar::{
    current_time_ms, decode_cookie, decode_cookie_at, encode_cookie, looks_encoded,
    parse_set_cookie, AuthEpochToken, AuthEpochTracker, SiteCookie, SiteCookieJar,
    SiteCookiePolicy, CHALLENGE_COOKIE_NAME, JAR_SECRET_KEY, MAX_COOKIE_EXPIRES_AT_MS,
};
pub use dns::{is_public_media_ip, sort_ipv4_first, Ipv4FirstResolver};
pub use error::NetError;
pub use pacer::{parse_retry_after, HostPacer, SitePacingPolicy};
pub use redirect_cache::{
    fetch_with_redirect_fallback, should_invalidate_and_retry, MediaRedirectCache,
    DEFAULT_REDIRECT_CACHE_CAPACITY, DEFAULT_REDIRECT_CACHE_TTL, INVALIDATION_STATUS_CODES,
};
pub use webdav::{
    join_dav_url, parse_propfind_xml, WebDavClient, WebDavConfig, WebDavObject, WebDavResource,
};
