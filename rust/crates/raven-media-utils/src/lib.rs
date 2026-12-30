//! Raven v2 media structure validation, unscrambling, CBZ, and duplicate scanner (WP-1.4).

pub mod cbz;
pub mod duplicate_scanner;
pub mod error;
pub mod local_book;
pub mod image_validator;
pub mod unscrambler;

pub use cbz::{
    export_cbz, extract_cbz, extract_cbz_with_limits, inspect_cbz, inspect_cbz_with_limits,
    natural_cmp, should_include_image_entry, validate_archive_entry_path, CbzExportPage,
    CbzExtractResult, CbzLimits, CbzMetadata, CbzPageInfo, MAX_ARCHIVE_ENTRIES, MAX_BOOK_BYTES,
    MAX_PAGES, MAX_SINGLE_IMAGE_BYTES,
};
pub use duplicate_scanner::{
    scan_duplicate_directories, scan_duplicates, BookCandidate, DuplicateCopy, DuplicateGroup,
    DuplicateReport,
};
pub use error::MediaUtilsError;
pub use image_validator::{
    compute_in_sample_size, compute_thumbnail_edge, compute_thumbnail_sample_size, detect_format,
    is_supported_image_name, validate_image_bytes, validate_image_bytes_with_limit,
    validate_image_file, validate_image_file_with_limit, ImageFormat, DEFAULT_MAX_DECODE_PIXELS,
    MAX_VALIDATED_IMAGE_BYTES, SUPPORTED_IMAGE_EXTENSIONS,
};
pub use unscrambler::{
    compute_strip_count, compute_strip_count_with_scramble_id, plan_strip_slices,
    read_dimensions_checked, scramble_rgba, unscramble_image, unscramble_image_with_scramble_id,
    unscramble_image_with_strips, unscramble_rgba, OutputImageFormat, StripSlice,
    DEFAULT_JPEG_QUALITY, DEFAULT_SCRAMBLE_ID, LEGACY_FIXED_TEN_THRESHOLD, MAX_STRIPS,
    MAX_UNSCRAMBLE_PIXELS, MIN_STRIPS,
};
