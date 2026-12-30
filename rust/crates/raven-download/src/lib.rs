//! Raven v2 unified download engine, storage roots, and offline cleanup (WP-1.5).

pub mod cleanup;
pub mod error;
pub mod guard;
pub mod queue;
pub mod storage;

pub use cleanup::{
    execute_cleanup, plan_cleanup_candidates, remove_candidate_files, CleanupCandidate,
    CleanupReason, CleanupReport, OfflineCleanupPolicy, OfflineItemRecord, DAY_MS,
};
pub use error::{
    DownloadError, DownloadErrorClassifier, DownloadFailureCategory, RetryDecision,
};
pub use guard::{DeletionGenerationGuard, RemovalGuard};
pub use queue::{
    inspect_gallery_dir, read_manifest, write_manifest, DownloadCoordinator, DownloadMediaKind,
    DownloadNetworkPolicy, DownloadStatus, DownloadTaskSpec, DownloadTaskState,
    FileDownloadReport, FileUnitRequest, GalleryAuditReport, GalleryDownloadReport,
    GalleryPageRequest, ChapterLoader, ResolvedFileSource, OfflineFileManifest, OfflineFileUnit, MAX_OFFLINE_FILE_MANIFEST_BYTES,
    OFFLINE_FILE_MANIFEST_NAME,
};
pub use storage::{
    atomic_write_bytes, atomic_write_bytes_async, atomic_write_json, atomic_write_json_async,
    copy_file_verified_sha256, ensure_confined, migrate_private_to_shared, publish_staged_file,
    publish_staged_file_async, read_sidecar, safe_child_path, sha256_bytes_hex, sha256_file,
    sha256_hex, write_sidecar, DiskSidecarRecord, MigrationReport, StorageLayout,
    StorageLocation, GALLERY_BOOK_META_NAME, GALLERY_COMPLETE_MARKER, SIDECAR_SCHEMA_VERSION,
};
