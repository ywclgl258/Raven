use thiserror::Error;

/// Unified error type for `raven-media-proxy`.
#[derive(Debug, Error)]
pub enum ProxyError {
    #[error("Unauthorized proxy request: {0}")]
    Unauthorized(String),

    #[error("Resource not found: {0}")]
    NotFound(String),

    #[error("Invalid or unsatisfiable byte range: {0}")]
    InvalidRange(String),

    #[error("Wrapped payload exceeds maximum size of {limit} bytes")]
    PayloadTooLarge { limit: usize },

    #[error("Upstream transport error: {0}")]
    Upstream(String),

    #[error("Cache error: {0}")]
    Cache(String),

    #[error("Media unwrap error: {0}")]
    Unwrap(String),

    #[error("Stream URL refresh failed: {0}")]
    RefreshFailed(String),

    #[error("IO error: {0}")]
    Io(#[from] std::io::Error),

    #[error("Invalid configuration: {0}")]
    InvalidConfig(String),

    #[error("Proxy server error: {0}")]
    Server(String),
}

impl From<raven_net::NetError> for ProxyError {
    fn from(err: raven_net::NetError) -> Self {
        Self::Upstream(err.to_string())
    }
}

impl From<reqwest::Error> for ProxyError {
    fn from(err: reqwest::Error) -> Self {
        Self::Upstream(err.to_string())
    }
}

impl From<url::ParseError> for ProxyError {
    fn from(err: url::ParseError) -> Self {
        Self::InvalidConfig(err.to_string())
    }
}
