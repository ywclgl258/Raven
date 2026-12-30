use std::error::Error as StdError;
use std::time::{Duration, SystemTime};

use serde::{Deserialize, Serialize};
use thiserror::Error;

/// Unified error type for `raven-download`.
#[derive(Debug, Error)]
pub enum DownloadError {
    #[error("Network error: {0}")]
    Network(String),
    #[error("Rate limited: {message}")]
    RateLimited {
        message: String,
        retry_after: Option<Duration>,
    },
    #[error("TLS verification error: {0}")]
    Tls(String),
    #[error("HTTP {status}: {message}")]
    HttpStatus {
        status: u16,
        message: String,
        retry_after: Option<Duration>,
    },
    #[error("Storage error: {0}")]
    Storage(String),
    #[error("I/O error: {0}")]
    Io(#[from] std::io::Error),
    #[error("Integrity error: {0}")]
    Integrity(String),
    #[error("Serialization error: {0}")]
    Serialization(#[from] serde_json::Error),
    #[error("Database error: {0}")]
    Database(String),
    #[error("Invalid input: {0}")]
    InvalidInput(String),
    #[error("Download cancelled: {0}")]
    Cancelled(String),
    #[error("Download not found: {0}")]
    NotFound(String),
    #[error("Migration conflict: {0}")]
    MigrationConflict(String),
    #[error("SHA-256 checksum mismatch for {path}")]
    ChecksumMismatch { path: String },
    #[error("Path escapes storage root: {0}")]
    PathEscape(String),
    #[error("Unknown download error: {0}")]
    Unknown(String),
}

impl From<raven_net::NetError> for DownloadError {
    fn from(err: raven_net::NetError) -> Self {
        match err {
            raven_net::NetError::CredentialViolation(_) => Self::Integrity("Download destination denied".into()),
            raven_net::NetError::Tls(msg) => Self::Tls(msg),
            raven_net::NetError::Http(reqwest_err) => Self::from_reqwest_error(&reqwest_err),
            raven_net::NetError::RateLimited { host, retry_after } => Self::RateLimited {
                message: format!("Host {host} rate limited"),
                retry_after,
            },
            raven_net::NetError::HttpStatus {
                status,
                url,
                message,
            } => Self::HttpStatus {
                status,
                message: format!("{url}: {message}"),
                retry_after: None,
            },
            other => Self::Network(other.to_string()),
        }
    }
}

impl From<raven_media_utils::MediaUtilsError> for DownloadError {
    fn from(err: raven_media_utils::MediaUtilsError) -> Self {
        Self::Integrity(err.to_string())
    }
}

impl From<raven_model::CoreError> for DownloadError {
    fn from(err: raven_model::CoreError) -> Self {
        Self::Database(err.to_string())
    }
}

impl From<url::ParseError> for DownloadError {
    fn from(err: url::ParseError) -> Self {
        Self::InvalidInput(format!("Invalid URL: {err}"))
    }
}

impl DownloadError {
    /// Converts a `reqwest::Error` into a typed [`DownloadError`], separating TLS
    /// certificate/hostname errors from transient network interruptions.
    pub fn from_reqwest_error(err: &reqwest::Error) -> Self {
        let chain_msg = collect_error_chain(err);
        if DownloadErrorClassifier::is_tls_certificate_failure(&chain_msg) {
            return Self::Tls(format!(
                "TLS certificate or hostname verification failed (verification is never disabled): {chain_msg}"
            ));
        }
        if let Some(status) = err.status() {
            return Self::HttpStatus {
                status: status.as_u16(),
                message: err.to_string(),
                retry_after: None,
            };
        }
        Self::Network(chain_msg)
    }
}

/// Failure category persisted with download tasks and surfaced to the UI.
#[derive(Copy, Clone, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum DownloadFailureCategory {
    Network,
    RateLimited,
    Tls,
    HttpFatal,
    Storage,
    Integrity,
    Cancelled,
    Unknown,
}

impl DownloadFailureCategory {
    /// Returns the uppercase string stored in SQLite `download_items.error_category`.
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Network => "NETWORK",
            Self::RateLimited => "RATE_LIMITED",
            Self::Tls => "TLS",
            Self::HttpFatal => "HTTP_FATAL",
            Self::Storage => "STORAGE",
            Self::Integrity => "INTEGRITY",
            Self::Cancelled => "CANCELLED",
            Self::Unknown => "UNKNOWN",
        }
    }
}

/// Action returned by [`DownloadErrorClassifier`] after inspecting a download failure.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum RetryDecision {
    /// Retry inline inside the active worker after waiting this duration.
    RetryInPlace(Duration),
    /// Transition the task to `RETRY_WAIT` until this delay elapses.
    RetryWait(Duration),
    /// Terminal failure for the current attempt cycle.
    Fail(DownloadFailureCategory),
}

const TRANSIENT_TLS_MARKERS: &[&str] = &[
    "readhandshakerecord",
    "connection reset",
    "software caused connection abort",
    "connection timed out",
    "timed out",
    "socket closed",
    "broken pipe",
    "unexpected eof",
    "early eof",
    "connection aborted",
];

const FATAL_TLS_CERT_MARKERS: &[&str] = &[
    "invalid peer certificate",
    "unknownissuer",
    "unknown issuer",
    "badcertificate",
    "bad certificate",
    "certificate expired",
    "certificate verify failed",
    "not valid for name",
    "notvalidforname",
    "hostname mismatch",
    "self-signed",
    "self signed",
    "untrusted",
    "peer unverified",
    "invalid certificate",
    "certificatedoesnotexist",
    "expired",
    "notyetvalid",
    "revoked",
    "unknownca",
    "unknown ca",
    "webpki",
];

/// Classifies download errors into retry decisions matching v1 `DownloadErrorClassifier`.
pub struct DownloadErrorClassifier;

impl DownloadErrorClassifier {
    /// Maximum automatic retry attempts per operation cycle.
    pub const MAX_ATTEMPTS: u32 = 3;

    /// Maximum inline wait duration before transitioning to `RETRY_WAIT`.
    pub const MAX_AUTO_WAIT: Duration = Duration::from_secs(30);

    /// Upper clamp for server-provided `Retry-After` deadlines (7 days).
    pub const MAX_RETRY_AFTER: Duration = Duration::from_secs(7 * 24 * 60 * 60);

    /// Exponential backoff matching v1: attempt 1 -> 1s, attempt 2 -> 2s, attempt 3+ -> 4s.
    pub fn backoff_delay(attempt: u32) -> Duration {
        match attempt.max(1) {
            1 => Duration::from_secs(1),
            2 => Duration::from_secs(2),
            _ => Duration::from_secs(4),
        }
    }

    /// Parses a `Retry-After` header via [`raven_net::parse_retry_after`] and clamps it to
    /// [`Self::MAX_RETRY_AFTER`].
    pub fn parse_retry_after_clamped(raw: &str, now: SystemTime) -> Option<Duration> {
        raven_net::parse_retry_after(raw, now).map(|d| d.min(Self::MAX_RETRY_AFTER))
    }

    /// Returns `true` when `message` indicates a transient TLS socket interruption rather than
    /// a certificate or hostname verification failure.
    pub fn is_tls_connection_interruption(message: &str) -> bool {
        let lower = message.to_ascii_lowercase();
        if FATAL_TLS_CERT_MARKERS.iter().any(|m| lower.contains(m)) {
            return false;
        }
        TRANSIENT_TLS_MARKERS.iter().any(|m| lower.contains(m))
    }

    /// Returns `true` when `message` indicates a genuine TLS certificate or hostname failure.
    pub fn is_tls_certificate_failure(message: &str) -> bool {
        let lower = message.to_ascii_lowercase();
        if FATAL_TLS_CERT_MARKERS.iter().any(|m| lower.contains(m)) {
            return true;
        }
        // Only treat generic TLS/SSL strings as fatal if not a known transient interruption.
        let mentions_tls = lower.contains("tls")
            || lower.contains("ssl")
            || lower.contains("handshake")
            || lower.contains("certificate");
        mentions_tls && !TRANSIENT_TLS_MARKERS.iter().any(|m| lower.contains(m))
    }

    /// Classifies an HTTP status code and optional `Retry-After` header value.
    pub fn classify_http_status(
        status: u16,
        retry_after_header: Option<&str>,
        now: SystemTime,
        attempt: u32,
    ) -> RetryDecision {
        let parsed = retry_after_header.and_then(|v| Self::parse_retry_after_clamped(v, now));
        Self::classify_http_status_with_delay(status, parsed, attempt)
    }

    /// Classifies an HTTP status code with an already-parsed optional `Retry-After` delay.
    pub fn classify_http_status_with_delay(
        status: u16,
        retry_after: Option<Duration>,
        attempt: u32,
    ) -> RetryDecision {
        match status {
            429 | 503 => {
                if let Some(delay) = retry_after {
                    let clamped = delay.min(Self::MAX_RETRY_AFTER);
                    if clamped > Self::MAX_AUTO_WAIT {
                        RetryDecision::RetryWait(clamped)
                    } else if attempt < Self::MAX_ATTEMPTS {
                        RetryDecision::RetryInPlace(clamped)
                    } else {
                        RetryDecision::Fail(DownloadFailureCategory::RateLimited)
                    }
                } else if attempt < Self::MAX_ATTEMPTS {
                    RetryDecision::RetryInPlace(Self::backoff_delay(attempt))
                } else {
                    RetryDecision::Fail(DownloadFailureCategory::RateLimited)
                }
            }
            408 | 500 | 502 | 504 => {
                if attempt < Self::MAX_ATTEMPTS {
                    RetryDecision::RetryInPlace(Self::backoff_delay(attempt))
                } else {
                    RetryDecision::Fail(DownloadFailureCategory::Network)
                }
            }
            400..=499 => RetryDecision::Fail(DownloadFailureCategory::HttpFatal),
            500..=599 => RetryDecision::Fail(DownloadFailureCategory::HttpFatal),
            _ => RetryDecision::Fail(DownloadFailureCategory::Unknown),
        }
    }

    /// Classifies a raw error message (e.g., from an HTTP client or TLS stack) into category and
    /// retry decision, separating transient network resets from genuine TLS verification failures.
    pub fn classify_message(message: &str, attempt: u32) -> (DownloadFailureCategory, RetryDecision) {
        if Self::is_tls_certificate_failure(message) {
            return (
                DownloadFailureCategory::Tls,
                RetryDecision::Fail(DownloadFailureCategory::Tls),
            );
        }
        let lower = message.to_ascii_lowercase();
        let is_transient = Self::is_tls_connection_interruption(message)
            || lower.contains("timeout")
            || lower.contains("dns")
            || lower.contains("network")
            || lower.contains("connect")
            || lower.contains("eof")
            || lower.contains("reset")
            || lower.contains("broken pipe");
        if is_transient {
            let decision = if attempt < Self::MAX_ATTEMPTS {
                RetryDecision::RetryInPlace(Self::backoff_delay(attempt))
            } else {
                RetryDecision::Fail(DownloadFailureCategory::Network)
            };
            return (DownloadFailureCategory::Network, decision);
        }
        (
            DownloadFailureCategory::Unknown,
            RetryDecision::Fail(DownloadFailureCategory::Unknown),
        )
    }

    /// Returns the failure category for a [`DownloadError`].
    pub fn category_of(err: &DownloadError) -> DownloadFailureCategory {
        match err {
            DownloadError::Network(_) => DownloadFailureCategory::Network,
            DownloadError::RateLimited { .. } => DownloadFailureCategory::RateLimited,
            DownloadError::Tls(_) => DownloadFailureCategory::Tls,
            DownloadError::HttpStatus { status, .. } => match status {
                429 | 503 => DownloadFailureCategory::RateLimited,
                408 | 500 | 502 | 504 => DownloadFailureCategory::Network,
                _ => DownloadFailureCategory::HttpFatal,
            },
            DownloadError::Storage(_)
            | DownloadError::Io(_)
            | DownloadError::MigrationConflict(_)
            | DownloadError::PathEscape(_) => DownloadFailureCategory::Storage,
            DownloadError::Integrity(_) | DownloadError::ChecksumMismatch { .. } => {
                DownloadFailureCategory::Integrity
            }
            DownloadError::Cancelled(_) => DownloadFailureCategory::Cancelled,
            DownloadError::Serialization(_)
            | DownloadError::Database(_)
            | DownloadError::InvalidInput(_)
            | DownloadError::NotFound(_)
            | DownloadError::Unknown(_) => DownloadFailureCategory::Unknown,
        }
    }

    /// Classifies a [`DownloadError`] at the given 1-based failed `attempt` count.
    pub fn classify(err: &DownloadError, attempt: u32) -> RetryDecision {
        match err {
            DownloadError::Network(msg) => {
                if Self::is_tls_certificate_failure(msg) {
                    RetryDecision::Fail(DownloadFailureCategory::Tls)
                } else if attempt < Self::MAX_ATTEMPTS {
                    RetryDecision::RetryInPlace(Self::backoff_delay(attempt))
                } else {
                    RetryDecision::Fail(DownloadFailureCategory::Network)
                }
            }
            DownloadError::RateLimited { retry_after, .. } => {
                Self::classify_http_status_with_delay(429, *retry_after, attempt)
            }
            DownloadError::HttpStatus {
                status,
                retry_after,
                ..
            } => Self::classify_http_status_with_delay(*status, *retry_after, attempt),
            DownloadError::Tls(_) => RetryDecision::Fail(DownloadFailureCategory::Tls),
            DownloadError::Storage(_)
            | DownloadError::Io(_)
            | DownloadError::MigrationConflict(_)
            | DownloadError::PathEscape(_) => RetryDecision::Fail(DownloadFailureCategory::Storage),
            DownloadError::Integrity(_) | DownloadError::ChecksumMismatch { .. } => {
                RetryDecision::Fail(DownloadFailureCategory::Integrity)
            }
            DownloadError::Cancelled(_) => RetryDecision::Fail(DownloadFailureCategory::Cancelled),
            DownloadError::Serialization(_)
            | DownloadError::Database(_)
            | DownloadError::InvalidInput(_)
            | DownloadError::NotFound(_)
            | DownloadError::Unknown(_) => RetryDecision::Fail(DownloadFailureCategory::Unknown),
        }
    }
}

fn collect_error_chain(err: &dyn StdError) -> String {
    let mut parts = vec![err.to_string()];
    let mut cursor = err.source();
    let mut depth = 0usize;
    while let Some(src) = cursor {
        if depth >= 12 {
            break;
        }
        parts.push(src.to_string());
        cursor = src.source();
        depth += 1;
    }
    parts.join(": ")
}
