use std::time::Duration;
use thiserror::Error;

/// Unified error type for `raven-net`.
#[derive(Debug, Error)]
pub enum NetError {
    #[error("TLS configuration failed: {0}")]
    Tls(String),

    #[error("HTTP client build failed: {0}")]
    ClientBuild(String),

    #[error("Invalid URL: {0}")]
    InvalidUrl(#[from] url::ParseError),

    #[error("Invalid HTTP header: {0}")]
    InvalidHeader(String),

    #[error("Invalid network configuration: {0}")]
    InvalidConfig(String),

    #[error("HTTP transport error: {0}")]
    Http(#[from] reqwest::Error),

    #[error("HTTP {status} from {url}: {message}")]
    HttpStatus {
        status: u16,
        url: String,
        message: String,
    },

    #[error("Redirect limit ({max_redirects}) exceeded at {last_url}")]
    RedirectLimitExceeded {
        max_redirects: usize,
        last_url: String,
    },

    #[error("Redirect HTTP {status} from {url} missing Location header")]
    RedirectMissingLocation { status: u16, url: String },

    #[error("Credential guard violation: {0}")]
    CredentialViolation(String),

    #[error("Host {host} rate limited (retry_after={retry_after:?})")]
    RateLimited {
        host: String,
        retry_after: Option<Duration>,
    },

    #[error("Cookie error: {0}")]
    Cookie(String),

    #[error("Crypto error: {0}")]
    Crypto(#[from] raven_crypto::CryptoError),

    #[error("XML parse error: {0}")]
    XmlParse(String),

    #[error("WebDAV conflict (HTTP {status}): {message}")]
    Conflict {
        status: u16,
        remote_etag: Option<String>,
        message: String,
    },

    #[error("IO error: {0}")]
    Io(#[from] std::io::Error),
}
