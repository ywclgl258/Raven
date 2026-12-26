//! Zero-dependency shared parsing engines for Raven v2 WASM site plugins (WP-2.2).
//!
//! All HTML/CSS, linear regex, Base62 unpacking, JSON, and MD5 operations are injected via
//! [`KitOps`] so guest `.wasm` components stay well below the 150 KB budget.

pub mod comic;
pub mod kit_ops;
pub mod video;
pub mod wordpress;

pub use comic::{
    compute_jm_strip_count, dedup_chapters_in_order, merge_dual_language_cards,
    parse_numbered_next_page, plan_jm_strip_slices, JM_DEFAULT_SCRAMBLE_ID,
    JM_LEGACY_FIXED_TEN_THRESHOLD, JM_MAX_STRIPS, JM_MIN_STRIPS, JM_MOD_EIGHT_THRESHOLD,
};
pub use kit_ops::{
    KitOps, ParsedCard, ParsedChapter, ParsedGalleryPages, ParsedPage, ParsedStream,
    ParsedStripSlice, ParsedSubtitle,
};
pub use video::{
    extract_stream_urls_from_html_or_packed, looks_like_png_wrapped_media, parse_duration_seconds,
    parse_quality_height,
};
pub use wordpress::{parse_wp_feed, parse_wp_gallery_pages, parse_wp_tags, WordPressSiteConfig};
