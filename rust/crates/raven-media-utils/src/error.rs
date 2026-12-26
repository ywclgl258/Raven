use thiserror::Error;

/// Error type returned by `raven-media-utils` operations.
#[derive(Debug, Error)]
pub enum MediaUtilsError {
    #[error("input is empty")]
    EmptyInput,

    #[error("size limit exceeded: {actual} bytes (limit: {limit} bytes)")]
    SizeLimitExceeded { actual: u64, limit: u64 },

    #[error("unsupported or unrecognized image format")]
    UnsupportedImageFormat,

    #[error("invalid {format} container structure: {reason}")]
    InvalidImageStructure {
        format: &'static str,
        reason: &'static str,
    },

    #[error("image decode failed: {0}")]
    ImageDecode(String),

    #[error("image encode failed: {0}")]
    ImageEncode(String),

    #[error("image pixel budget exceeded: {width}x{height} = {pixels} pixels (limit: {limit})")]
    PixelBudgetExceeded {
        width: u32,
        height: u32,
        pixels: u64,
        limit: u64,
    },

    #[error("invalid strip count {strip_count} for image height {height}")]
    InvalidStripCount { strip_count: u32, height: u32 },

    #[error("invalid archive entry path '{path}': {reason}")]
    InvalidArchivePath { path: String, reason: &'static str },

    #[error("archive limit exceeded: {reason}")]
    ArchiveLimitExceeded { reason: String },

    #[error("archive error: {0}")]
    ArchiveError(String),

    #[error("archive contains no supported image pages")]
    EmptyArchive,

    #[error("I/O error: {0}")]
    Io(#[from] std::io::Error),

    #[error("invalid input: {0}")]
    InvalidInput(String),
}

impl From<zip::result::ZipError> for MediaUtilsError {
    fn from(error: zip::result::ZipError) -> Self {
        Self::ArchiveError(error.to_string())
    }
}
