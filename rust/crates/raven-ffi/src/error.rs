use raven_crypto::CryptoError;
use raven_download::DownloadError;
use raven_media_proxy::ProxyError;
use raven_media_utils::MediaUtilsError;
use raven_model::CoreError;
use raven_net::NetError;

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum CoreFfiError {
    #[error("Database error: {detail}")]
    Database { detail: String },
    #[error("Plugin error: {detail}")]
    Plugin { detail: String },
    #[error("Plugin not found: {site_id}")]
    PluginNotFound { site_id: String },
    #[error("Crypto error: {detail}")]
    Crypto { detail: String },
    #[error("Network error: {detail}")]
    Network { detail: String },
    #[error("Media error: {detail}")]
    Media { detail: String },
    #[error("Download error: {detail}")]
    Download { detail: String },
    #[error("Proxy error: {detail}")]
    Proxy { detail: String },
    #[error("Invalid input: {detail}")]
    InvalidInput { detail: String },
    #[error("Internal error: {detail}")]
    Internal { detail: String },
}

impl From<CoreError> for CoreFfiError {
    fn from(err: CoreError) -> Self {
        match err {
            CoreError::Database(detail) => Self::Database { detail },
            CoreError::Plugin(detail) => Self::Plugin { detail },
            CoreError::PluginNotFound(site_id) => Self::PluginNotFound { site_id },
            CoreError::Internal(detail) => Self::Internal { detail },
        }
    }
}

impl From<CryptoError> for CoreFfiError {
    fn from(err: CryptoError) -> Self {
        Self::Crypto {
            detail: err.to_string(),
        }
    }
}

impl From<NetError> for CoreFfiError {
    fn from(err: NetError) -> Self {
        Self::Network {
            detail: err.to_string(),
        }
    }
}

impl From<MediaUtilsError> for CoreFfiError {
    fn from(err: MediaUtilsError) -> Self {
        Self::Media {
            detail: err.to_string(),
        }
    }
}

impl From<DownloadError> for CoreFfiError {
    fn from(err: DownloadError) -> Self {
        Self::Download {
            detail: err.to_string(),
        }
    }
}

impl From<ProxyError> for CoreFfiError {
    fn from(err: ProxyError) -> Self {
        Self::Proxy {
            detail: err.to_string(),
        }
    }
}

impl From<uniffi::UnexpectedUniFFICallbackError> for CoreFfiError {
    fn from(err: uniffi::UnexpectedUniFFICallbackError) -> Self {
        Self::Internal {
            detail: format!("Callback error: {}", err.reason),
        }
    }
}
