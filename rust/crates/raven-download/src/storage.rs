use std::fs::{self, File};
use std::io::{self, Read, Write};
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::error::DownloadError;

/// Default gallery completion marker filename.
pub const GALLERY_COMPLETE_MARKER: &str = "complete";

/// Default gallery metadata filename.
pub const GALLERY_BOOK_META_NAME: &str = "book.json";

/// Schema version for portable disk sidecar records matching v1 `DiskSidecarRecord`.
pub const SIDECAR_SCHEMA_VERSION: u32 = 1;

const HASH_BUFFER_BYTES: usize = 64 * 1024;
static TEMP_COUNTER: AtomicU64 = AtomicU64::new(0);

fn next_temp_nonce() -> u64 {
    TEMP_COUNTER.fetch_add(1, Ordering::Relaxed)
}

/// Physical storage root classification matching v1 `StorageLocation`.
#[derive(Copy, Clone, Debug, Default, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum StorageLocation {
    #[default]
    Private,
    Shared,
}

impl StorageLocation {
    /// Returns the uppercase string persisted in SQLite `download_items.storage_location`.
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Private => "PRIVATE",
            Self::Shared => "SHARED",
        }
    }

    /// Parses a storage location string case-insensitively.
    pub fn parse(raw: &str) -> Option<Self> {
        match raw.trim().to_ascii_uppercase().as_str() {
            "PRIVATE" => Some(Self::Private),
            "SHARED" => Some(Self::Shared),
            _ => None,
        }
    }
}

/// Concrete filesystem layout for a [`StorageLocation`], matching v1 `StorageLayout.kt`.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct StorageLayout {
    pub location: StorageLocation,
    pub root: PathBuf,
}

impl StorageLayout {
    pub fn new(location: StorageLocation, root: impl Into<PathBuf>) -> Self {
        Self {
            location,
            root: root.into(),
        }
    }

    pub fn private(root: impl Into<PathBuf>) -> Self {
        Self::new(StorageLocation::Private, root)
    }

    pub fn shared(root: impl Into<PathBuf>) -> Self {
        Self::new(StorageLocation::Shared, root)
    }

    /// Base directory for video downloads (`Private`: `root`, `Shared`: `root/videos`).
    pub fn videos_dir(&self) -> PathBuf {
        match self.location {
            StorageLocation::Private => self.root.clone(),
            StorageLocation::Shared => self.root.join("videos"),
        }
    }

    /// Video cache spans directory (`Private`: `downloads/`, `Shared`: `videos/cache/`).
    pub fn video_cache_dir(&self) -> PathBuf {
        match self.location {
            StorageLocation::Private => self.root.join("downloads"),
            StorageLocation::Shared => self.root.join("videos").join("cache"),
        }
    }

    /// Video metadata sidecar directory (`Private`: `download-meta/`, `Shared`: `videos/meta/`).
    pub fn video_meta_dir(&self) -> PathBuf {
        match self.location {
            StorageLocation::Private => self.root.join("download-meta"),
            StorageLocation::Shared => self.root.join("videos").join("meta"),
        }
    }

    /// Comics/gallery directory (`Private`: `gallery-downloads/`, `Shared`: `comics/`).
    pub fn comics_dir(&self) -> PathBuf {
        match self.location {
            StorageLocation::Private => self.root.join("gallery-downloads"),
            StorageLocation::Shared => self.root.join("comics"),
        }
    }

    /// Audio offline directory (`Private`: `audio-downloads/`, `Shared`: `audio/`).
    pub fn audio_dir(&self) -> PathBuf {
        match self.location {
            StorageLocation::Private => self.root.join("audio-downloads"),
            StorageLocation::Shared => self.root.join("audio"),
        }
    }

    /// Novel offline directory (`Private`: `novel-downloads/`, `Shared`: `novels/`).
    pub fn novel_dir(&self) -> PathBuf {
        match self.location {
            StorageLocation::Private => self.root.join("novel-downloads"),
            StorageLocation::Shared => self.root.join("novels"),
        }
    }

    /// Local library directory (`local-library/`).
    pub fn local_library_dir(&self) -> PathBuf {
        self.root.join("local-library")
    }

    /// Library manifest file path (`library.json`).
    pub fn manifest_file(&self) -> PathBuf {
        self.root.join("library.json")
    }

    /// Per-site gallery directory under [`Self::comics_dir`].
    pub fn site_gallery_dir(&self, site_id: &str) -> PathBuf {
        self.comics_dir().join(sanitize_path_segment(site_id))
    }

    /// Per-item gallery directory using `sha256(media_id)` matching v1 `StorageRootManager`.
    pub fn gallery_item_dir(&self, site_id: &str, media_id: &str) -> PathBuf {
        self.site_gallery_dir(site_id).join(sha256_hex(media_id))
    }

    /// Per-item audio directory under [`Self::audio_dir`].
    pub fn audio_item_dir(&self, site_id: &str, media_id: &str) -> PathBuf {
        self.audio_dir()
            .join(sanitize_path_segment(site_id))
            .join(sha256_hex(media_id))
    }

    /// Per-item novel directory under [`Self::novel_dir`].
    pub fn novel_item_dir(&self, site_id: &str, media_id: &str) -> PathBuf {
        self.novel_dir()
            .join(sanitize_path_segment(site_id))
            .join(sha256_hex(media_id))
    }

    /// Completion marker path inside a gallery item directory.
    pub fn gallery_complete_marker(&self, item_dir: &Path) -> PathBuf {
        item_dir.join(GALLERY_COMPLETE_MARKER)
    }

    /// Metadata file path inside a gallery item directory.
    pub fn gallery_book_meta_path(&self, item_dir: &Path) -> PathBuf {
        item_dir.join(GALLERY_BOOK_META_NAME)
    }

    /// Sidecar JSON path for a video item inside [`Self::video_meta_dir`].
    pub fn video_sidecar_path(&self, site_id: &str, media_id: &str, quality: &str) -> PathBuf {
        let key = sha256_hex(&format!("{site_id}:{media_id}:{quality}"));
        self.video_meta_dir().join(format!("{key}.json"))
    }

    /// Sidecar JSON path for a gallery item inside [`Self::comics_dir`].
    pub fn gallery_sidecar_path(&self, site_id: &str, media_id: &str) -> PathBuf {
        let key = sha256_hex(&format!("{site_id}:{media_id}"));
        self.comics_dir().join(format!("{key}.json"))
    }

    /// Creates all layout subdirectories, and writes `.nomedia` markers for [`StorageLocation::Shared`].
    pub fn ensure_dirs(&self) -> Result<(), DownloadError> {
        for dir in [
            self.root.clone(),
            self.video_cache_dir(),
            self.video_meta_dir(),
            self.comics_dir(),
            self.audio_dir(),
            self.novel_dir(),
            self.local_library_dir(),
        ] {
            fs::create_dir_all(&dir)?;
        }
        if self.location == StorageLocation::Shared {
            self.ensure_nomedia()?;
        }
        Ok(())
    }

    /// Ensures `.nomedia` files exist inside the shared root and media directories so system
    /// galleries never index offline downloads.
    pub fn ensure_nomedia(&self) -> Result<(), DownloadError> {
        let dirs = [
            self.root.clone(),
            self.videos_dir(),
            self.comics_dir(),
            self.audio_dir(),
            self.novel_dir(),
        ];
        for dir in dirs {
            fs::create_dir_all(&dir)?;
            let nomedia = dir.join(".nomedia");
            if !nomedia.exists() {
                atomic_write_bytes(&nomedia, &[])?;
            }
        }
        Ok(())
    }
}

/// Computes lowercase hex SHA-256 of a UTF-8 string.
pub fn sha256_hex(input: &str) -> String {
    let mut hasher = Sha256::new();
    hasher.update(input.as_bytes());
    hex::encode(hasher.finalize())
}

/// Computes lowercase hex SHA-256 of raw bytes.
pub fn sha256_bytes_hex(bytes: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(bytes);
    hex::encode(hasher.finalize())
}

/// Streams a file and returns its `(length, sha256_hex)`.
pub fn sha256_file(path: &Path) -> Result<(u64, String), DownloadError> {
    let mut file = File::open(path)?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; HASH_BUFFER_BYTES];
    let mut total = 0u64;
    loop {
        let read = file.read(&mut buf)?;
        if read == 0 {
            break;
        }
        hasher.update(&buf[..read]);
        total = total.saturating_add(read as u64);
    }
    Ok((total, hex::encode(hasher.finalize())))
}

/// Validates that `name` is a single normal path segment (no separators, `.`, or `..`).
pub fn safe_child_path(dir: &Path, name: &str) -> Result<PathBuf, DownloadError> {
    let trimmed = name.trim();
    if trimmed.is_empty() || trimmed.contains('/') || trimmed.contains('\\') {
        return Err(DownloadError::PathEscape(format!(
            "Invalid child filename: {name}"
        )));
    }
    let mut components = Path::new(trimmed).components();
    match (components.next(), components.next()) {
        (Some(Component::Normal(seg)), None) => Ok(dir.join(seg)),
        _ => Err(DownloadError::PathEscape(format!(
            "Invalid child filename: {name}"
        ))),
    }
}

/// Ensures `candidate` resides inside `root`, rejecting symlinks or `..` segments that escape.
pub fn ensure_confined(root: &Path, candidate: &Path) -> Result<(), DownloadError> {
    let canonical_root = fs::canonicalize(root).map_err(|e| {
        DownloadError::Storage(format!(
            "Unable to canonicalize root {}: {e}",
            root.display()
        ))
    })?;
    let resolved = resolve_path_for_confinement(candidate)?;
    if resolved == canonical_root || resolved.starts_with(&canonical_root) {
        Ok(())
    } else {
        Err(DownloadError::PathEscape(format!(
            "{} escapes {}",
            candidate.display(),
            root.display()
        )))
    }
}

fn resolve_path_for_confinement(path: &Path) -> Result<PathBuf, DownloadError> {
    if path.exists() {
        return fs::canonicalize(path).map_err(DownloadError::from);
    }
    let mut suffix = Vec::new();
    let mut cursor = path;
    while !cursor.exists() {
        let Some(name) = cursor.file_name() else {
            return Err(DownloadError::PathEscape(format!(
                "Cannot resolve path: {}",
                path.display()
            )));
        };
        if name == ".." || name == "." {
            return Err(DownloadError::PathEscape(format!(
                "Disallowed traversal component in {}",
                path.display()
            )));
        }
        suffix.push(name.to_owned());
        match cursor.parent() {
            Some(parent) if !parent.as_os_str().is_empty() => cursor = parent,
            _ => {
                return Err(DownloadError::PathEscape(format!(
                    "Cannot resolve parent of {}",
                    path.display()
                )));
            }
        }
    }
    let mut base = fs::canonicalize(cursor)?;
    for part in suffix.into_iter().rev() {
        base.push(part);
    }
    Ok(base)
}

fn sanitize_path_segment(segment: &str) -> String {
    let cleaned: String = segment
        .trim()
        .chars()
        .map(|ch| {
            if ch.is_ascii_alphanumeric() || ch == '-' || ch == '_' || ch == '.' {
                ch
            } else {
                '_'
            }
        })
        .collect();
    if cleaned.is_empty() || cleaned == "." || cleaned == ".." {
        sha256_hex(segment)
    } else {
        cleaned
    }
}

fn make_temp_path(target: &Path, suffix: &str) -> Result<PathBuf, DownloadError> {
    let parent = target.parent().ok_or_else(|| {
        DownloadError::Storage(format!("Target path has no parent: {}", target.display()))
    })?;
    let file_name = target
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("file");
    let pid = std::process::id();
    let nonce = next_temp_nonce();
    Ok(parent.join(format!("{file_name}.{pid}.{nonce}.{suffix}")))
}

/// Atomically writes `bytes` to `target` via temp file -> `sync_all()` -> rename.
/// On Windows or filesystems refusing direct overwrite rename, falls back to backup-and-restore
/// matching v1 `AtomicFiles.kt`.
pub fn atomic_write_bytes(target: &Path, bytes: &[u8]) -> Result<(), DownloadError> {
    let parent = target.parent().ok_or_else(|| {
        DownloadError::Storage(format!("Target path has no parent: {}", target.display()))
    })?;
    fs::create_dir_all(parent)?;
    let temp = make_temp_path(target, "part")?;

    let write_result = (|| -> Result<(), DownloadError> {
        let mut file = File::create(&temp)?;
        file.write_all(bytes)?;
        file.sync_all()?;
        Ok(())
    })();
    if let Err(err) = write_result {
        let _ = fs::remove_file(&temp);
        return Err(err);
    }

    let publish_result = publish_staged_file(&temp, target);
    if publish_result.is_err() {
        let _ = fs::remove_file(&temp);
    }
    publish_result
}

/// Atomically serializes `value` as pretty UTF-8 JSON to `target`.
pub fn atomic_write_json<T: Serialize>(target: &Path, value: &T) -> Result<(), DownloadError> {
    let bytes = serde_json::to_vec_pretty(value)?;
    atomic_write_bytes(target, &bytes)
}

/// Async counterpart of [`atomic_write_bytes`] using `tokio::fs`.
pub async fn atomic_write_bytes_async(target: &Path, bytes: &[u8]) -> Result<(), DownloadError> {
    let parent = target.parent().ok_or_else(|| {
        DownloadError::Storage(format!("Target path has no parent: {}", target.display()))
    })?;
    tokio::fs::create_dir_all(parent).await?;
    let temp = make_temp_path(target, "part")?;

    let write_result: Result<(), DownloadError> = async {
        use tokio::io::AsyncWriteExt;
        let mut file = tokio::fs::File::create(&temp).await?;
        file.write_all(bytes).await?;
        file.flush().await?;
        file.sync_all().await?;
        Ok(())
    }
    .await;
    if let Err(err) = write_result {
        let _ = tokio::fs::remove_file(&temp).await;
        return Err(err);
    }

    let publish_result = publish_staged_file_async(&temp, target).await;
    if publish_result.is_err() {
        let _ = tokio::fs::remove_file(&temp).await;
    }
    publish_result
}

/// Async counterpart of [`atomic_write_json`] using `tokio::fs`.
pub async fn atomic_write_json_async<T: Serialize>(
    target: &Path,
    value: &T,
) -> Result<(), DownloadError> {
    let bytes = serde_json::to_vec_pretty(value)?;
    atomic_write_bytes_async(target, &bytes).await
}

/// Atomically replaces `target` with `staged`, restoring the previous target if replacement fails.
pub fn publish_staged_file(staged: &Path, target: &Path) -> Result<(), DownloadError> {
    if !staged.is_file() {
        return Err(DownloadError::Storage(format!(
            "Staged file missing: {}",
            staged.display()
        )));
    }
    if let Some(parent) = target.parent() {
        fs::create_dir_all(parent)?;
    }
    if fs::rename(staged, target).is_ok() {
        return Ok(());
    }

    let backup = make_temp_path(target, "bak")?;
    let mut moved_original = false;
    if target.exists() {
        fs::rename(target, &backup).map_err(|e| {
            DownloadError::Storage(format!(
                "Unable to stage backup for {}: {e}",
                target.display()
            ))
        })?;
        moved_original = true;
    }

    match fs::rename(staged, target) {
        Ok(()) => {
            if moved_original {
                let _ = fs::remove_file(&backup);
            }
            Ok(())
        }
        Err(err) => {
            if moved_original {
                let _ = fs::remove_file(target);
                if let Err(restore_err) = fs::rename(&backup, target) {
                    return Err(DownloadError::Storage(format!(
                        "Failed to replace {} ({err}) AND failed to restore backup {} ({restore_err})",
                        target.display(),
                        backup.display()
                    )));
                }
            }
            Err(DownloadError::Storage(format!(
                "Failed to publish {}: {err}",
                target.display()
            )))
        }
    }
}

/// Async counterpart of [`publish_staged_file`].
pub async fn publish_staged_file_async(staged: &Path, target: &Path) -> Result<(), DownloadError> {
    if !matches!(tokio::fs::try_exists(staged).await, Ok(true)) {
        return Err(DownloadError::Storage(format!(
            "Staged file missing: {}",
            staged.display()
        )));
    }
    if let Some(parent) = target.parent() {
        tokio::fs::create_dir_all(parent).await?;
    }
    if tokio::fs::rename(staged, target).await.is_ok() {
        return Ok(());
    }

    let backup = make_temp_path(target, "bak")?;
    let mut moved_original = false;
    if tokio::fs::try_exists(target).await.unwrap_or(false) {
        tokio::fs::rename(target, &backup).await.map_err(|e| {
            DownloadError::Storage(format!(
                "Unable to stage backup for {}: {e}",
                target.display()
            ))
        })?;
        moved_original = true;
    }

    match tokio::fs::rename(staged, target).await {
        Ok(()) => {
            if moved_original {
                let _ = tokio::fs::remove_file(&backup).await;
            }
            Ok(())
        }
        Err(err) => {
            if moved_original {
                let _ = tokio::fs::remove_file(target).await;
                if let Err(restore_err) = tokio::fs::rename(&backup, target).await {
                    return Err(DownloadError::Storage(format!(
                        "Failed to replace {} ({err}) AND failed to restore backup {} ({restore_err})",
                        target.display(),
                        backup.display()
                    )));
                }
            }
            Err(DownloadError::Storage(format!(
                "Failed to publish {}: {err}",
                target.display()
            )))
        }
    }
}

/// Portable disk sidecar surviving uninstall/reinstall so downloads recover without the DB.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct DiskSidecarRecord {
    #[serde(default = "default_schema_version")]
    pub schema: u32,
    #[serde(default)]
    pub download_id: String,
    pub site_id: String,
    pub media_id: String,
    #[serde(default)]
    pub quality: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub cover_url: String,
    pub kind: String,
    #[serde(default)]
    pub source_root: StorageLocation,
    #[serde(default)]
    pub total_pages: usize,
    #[serde(default)]
    pub completed_pages: usize,
    #[serde(default)]
    pub bytes: u64,
    #[serde(default)]
    pub tags: Vec<String>,
    #[serde(default)]
    pub authors: Vec<String>,
    #[serde(default)]
    pub description: String,
    #[serde(default = "default_completed_status")]
    pub status: String,
    #[serde(default)]
    pub completed_at_ms: i64,
    #[serde(default)]
    pub updated_at_ms: i64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub is_site_download: Option<bool>,
}

fn default_schema_version() -> u32 {
    SIDECAR_SCHEMA_VERSION
}

fn default_completed_status() -> String {
    "COMPLETED".to_owned()
}

/// Reads and deserializes a [`DiskSidecarRecord`] from `path`.
/// Returns `Ok(None)` when the file does not exist.
pub fn read_sidecar(path: &Path) -> Result<Option<DiskSidecarRecord>, DownloadError> {
    match fs::read(path) {
        Ok(bytes) => {
            let record: DiskSidecarRecord = serde_json::from_slice(&bytes)?;
            Ok(Some(record))
        }
        Err(err) if err.kind() == io::ErrorKind::NotFound => Ok(None),
        Err(err) => Err(DownloadError::Io(err)),
    }
}

/// Atomically writes a [`DiskSidecarRecord`] to `path`.
pub fn write_sidecar(path: &Path, record: &DiskSidecarRecord) -> Result<(), DownloadError> {
    atomic_write_json(path, record)
}

/// Summary returned by [`migrate_private_to_shared`].
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct MigrationReport {
    pub copied_files: usize,
    pub skipped_files: usize,
    pub total_bytes: u64,
    pub verified_sha256: bool,
    pub gallery_dirs_completed: usize,
}

/// Copies a single file into `dst` via a staging temp file, verifying byte length and SHA-256
/// after copy before atomically publishing. Returns `(bytes, was_copied)`.
pub fn copy_file_verified_sha256(src: &Path, dst: &Path) -> Result<(u64, bool), DownloadError> {
    let src_meta = fs::metadata(src)?;
    let src_len = src_meta.len();
    let (_, src_hash) = sha256_file(src)?;

    if dst.is_file() {
        let dst_len = fs::metadata(dst)?.len();
        if dst_len == src_len {
            let (_, dst_hash) = sha256_file(dst)?;
            if dst_hash == src_hash {
                return Ok((src_len, false));
            }
        }
    }

    let parent = dst.parent().ok_or_else(|| {
        DownloadError::Storage(format!(
            "Migration target has no parent: {}",
            dst.display()
        ))
    })?;
    fs::create_dir_all(parent)?;
    let temp = make_temp_path(dst, "importing")?;

    let copy_result = (|| -> Result<String, DownloadError> {
        let mut reader = File::open(src)?;
        let mut writer = File::create(&temp)?;
        let mut hasher = Sha256::new();
        let mut buf = [0u8; HASH_BUFFER_BYTES];
        loop {
            let read = reader.read(&mut buf)?;
            if read == 0 {
                break;
            }
            writer.write_all(&buf[..read])?;
            hasher.update(&buf[..read]);
        }
        writer.sync_all()?;
        Ok(hex::encode(hasher.finalize()))
    })();

    let written_hash = match copy_result {
        Ok(h) => h,
        Err(err) => {
            let _ = fs::remove_file(&temp);
            return Err(err);
        }
    };

    let (verified_len, verified_hash) = match sha256_file(&temp) {
        Ok(pair) => pair,
        Err(err) => {
            let _ = fs::remove_file(&temp);
            return Err(err);
        }
    };

    if verified_len != src_len || written_hash != src_hash || verified_hash != src_hash {
        let _ = fs::remove_file(&temp);
        return Err(DownloadError::ChecksumMismatch {
            path: src.display().to_string(),
        });
    }

    if let Err(err) = publish_staged_file(&temp, dst) {
        let _ = fs::remove_file(&temp);
        return Err(err);
    }

    Ok((src_len, true))
}

/// Copies offline video cache, video metadata, gallery, audio, and novel trees from `private` to
/// `shared` with per-file SHA-256 verification.
///
/// Guarantees:
/// - **NEVER deletes any source file** from `private`.
/// - Writes gallery `complete` markers **strictly last**, after all payload and metadata files are
///   copied and verified.
/// - Returns an error immediately if any file checksum mismatches.
pub fn migrate_private_to_shared(
    private: &StorageLayout,
    shared: &StorageLayout,
) -> Result<MigrationReport, DownloadError> {
    if !private.root.exists() {
        return Err(DownloadError::Storage(format!(
            "Private root does not exist: {}",
            private.root.display()
        )));
    }
    shared.ensure_dirs()?;

    let canonical_src = fs::canonicalize(&private.root)?;
    let canonical_dst = fs::canonicalize(&shared.root)?;
    if canonical_src == canonical_dst {
        return Err(DownloadError::InvalidInput(
            "Private and shared storage roots must be different directories".to_owned(),
        ));
    }

    let mappings = [
        (private.video_cache_dir(), shared.video_cache_dir()),
        (private.video_meta_dir(), shared.video_meta_dir()),
        (private.comics_dir(), shared.comics_dir()),
        (private.audio_dir(), shared.audio_dir()),
        (private.novel_dir(), shared.novel_dir()),
    ];

    let mut pairs: Vec<(PathBuf, PathBuf, bool)> = Vec::new();
    for (src_dir, dst_dir) in mappings {
        if !src_dir.exists() {
            continue;
        }
        ensure_confined(&private.root, &src_dir)?;
        let mut files = Vec::new();
        collect_files_recursive(&private.root, &src_dir, &mut files)?;
        for src_file in files {
            let rel = src_file.strip_prefix(&src_dir).map_err(|_| {
                DownloadError::PathEscape(format!("{} outside {}", src_file.display(), src_dir.display()))
            })?;
            let dst_file = dst_dir.join(rel);
            ensure_confined(&shared.root, &dst_file)?;
            let is_complete_marker = src_file
                .file_name()
                .and_then(|n| n.to_str())
                .is_some_and(|n| n == GALLERY_COMPLETE_MARKER);
            pairs.push((src_file, dst_file, is_complete_marker));
        }
    }

    // Copy and verify ALL payload/metadata files first; write `complete` markers strictly last.
    pairs.sort_by_key(|(src, _, is_marker)| (*is_marker, src.clone()));

    // Remove pre-existing destination `complete` markers only when their gallery actually needs a
    // rewrite, so an idempotent re-run skips already-verified markers cleanly.
    let mut dirty_gallery_dirs: std::collections::HashSet<PathBuf> = std::collections::HashSet::new();
    for (src, dst, is_marker) in &pairs {
        if *is_marker {
            continue;
        }
        let same = dst.is_file()
            && fs::metadata(dst).ok().map(|m| m.len()) == fs::metadata(src).ok().map(|m| m.len())
            && sha256_file(src)?.1 == sha256_file(dst)?.1;
        if !same {
            if let Some(parent) = dst.parent() {
                dirty_gallery_dirs.insert(parent.to_path_buf());
            }
        }
    }

    for (_, dst, is_marker) in &pairs {
        if *is_marker
            && dst.exists()
            && dst
                .parent()
                .is_some_and(|parent| dirty_gallery_dirs.contains(parent))
        {
            fs::remove_file(dst)?;
        }
    }

    let mut report = MigrationReport {
        verified_sha256: true,
        ..MigrationReport::default()
    };

    for (src, dst, is_marker) in &pairs {
        let (bytes, copied) = copy_file_verified_sha256(src, dst)?;
        report.total_bytes = report.total_bytes.saturating_add(bytes);
        if copied {
            report.copied_files = report.copied_files.saturating_add(1);
        } else {
            report.skipped_files = report.skipped_files.saturating_add(1);
        }
        if *is_marker {
            report.gallery_dirs_completed = report.gallery_dirs_completed.saturating_add(1);
        }
    }

    Ok(report)
}

fn collect_files_recursive(
    root: &Path,
    dir: &Path,
    out: &mut Vec<PathBuf>,
) -> Result<(), DownloadError> {
    ensure_confined(root, dir)?;
    for entry in fs::read_dir(dir)? {
        let entry = entry?;
        let path = entry.path();
        ensure_confined(root, &path)?;
        let file_type = entry.file_type()?;
        if file_type.is_symlink() {
            return Err(DownloadError::PathEscape(format!(
                "Refusing to traverse symlink during migration: {}",
                path.display()
            )));
        }
        if file_type.is_dir() {
            collect_files_recursive(root, &path, out)?;
        } else if file_type.is_file() {
            out.push(path);
        }
    }
    Ok(())
}
