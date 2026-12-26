use std::cmp::Ordering;
use std::fs::{self, File};
use std::io::{BufWriter, Read, Write};
use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

use crate::error::MediaUtilsError;
use crate::image_validator::is_supported_image_name;

/// Maximum ZIP entries scanned during CBZ inspection/extraction, matching v1 `LocalLibraryImporter`.
pub const MAX_ARCHIVE_ENTRIES: usize = 10_000;

/// Maximum image pages allowed in a single CBZ archive, matching v1 `LocalLibraryImporter`.
pub const MAX_PAGES: usize = 2_000;

/// Maximum decompressed size of any single archive entry (50 MiB), matching v1 `LocalLibraryImporter`.
pub const MAX_SINGLE_IMAGE_BYTES: u64 = 50 * 1024 * 1024;

/// Maximum cumulative decompressed bytes allowed for one CBZ book (1 GiB), matching v1 `LocalLibraryImporter`.
pub const MAX_BOOK_BYTES: u64 = 1024 * 1024 * 1024;

const COPY_BUF_SIZE: usize = 64 * 1024;

/// Configurable safety limits for CBZ inspection and extraction.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct CbzLimits {
    pub max_entries: usize,
    pub max_pages: usize,
    pub max_single_image_bytes: u64,
    pub max_book_bytes: u64,
}

impl Default for CbzLimits {
    fn default() -> Self {
        Self {
            max_entries: MAX_ARCHIVE_ENTRIES,
            max_pages: MAX_PAGES,
            max_single_image_bytes: MAX_SINGLE_IMAGE_BYTES,
            max_book_bytes: MAX_BOOK_BYTES,
        }
    }
}

/// Metadata for a single validated image page inside a CBZ archive.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CbzPageInfo {
    /// Sanitized forward-slash archive path.
    pub entry_path: String,
    /// Actual decompressed byte count verified by bounded streaming read.
    pub size_bytes: u64,
    /// Lowercase hex SHA-256 digest of this page's raw bytes.
    pub sha256: String,
}

/// Summary metadata returned by [`inspect_cbz`] and [`extract_cbz`].
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CbzMetadata {
    /// Naturally sorted image pages.
    pub pages: Vec<CbzPageInfo>,
    pub page_count: usize,
    pub total_bytes: u64,
    /// Canonical whole-book SHA-256: SHA-256 over the raw 32-byte SHA-256 digests of pages in natural order.
    /// Matches v1 `DuplicateScanner.computeBookFingerprint`.
    pub book_sha256: String,
}

/// Result of extracting a CBZ archive into a destination directory.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CbzExtractResult {
    pub metadata: CbzMetadata,
    /// Extracted file paths aligned 1:1 with `metadata.pages`.
    pub extracted_files: Vec<PathBuf>,
}

/// Input page descriptor for [`export_cbz`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CbzExportPage {
    pub entry_name: String,
    pub source_path: PathBuf,
}

/// Natural alphanumeric comparator matching v1 `NaturalSortComparator`:
/// - Case-insensitive primary pass comparing ASCII digit runs numerically without integer overflow
///   (by stripped leading-zero length, then digit bytes).
/// - Deterministic tie-breaking by token count, then original UTF-8 byte order.
pub fn natural_cmp(a: &str, b: &str) -> Ordering {
    let mut ai = a.char_indices().peekable();
    let mut bi = b.char_indices().peekable();

    loop {
        match (next_token(a, &mut ai), next_token(b, &mut bi)) {
            (None, None) => return a.cmp(b),
            (None, Some(_)) => return Ordering::Less,
            (Some(_), None) => return Ordering::Greater,
            (Some((is_num_a, tok_a)), Some((is_num_b, tok_b))) => {
                let ord = if is_num_a && is_num_b {
                    compare_numeric_tokens(tok_a, tok_b)
                } else {
                    compare_text_tokens_ci(tok_a, tok_b)
                };
                if ord != Ordering::Equal {
                    return ord;
                }
            }
        }
    }
}

fn next_token<'a>(
    s: &'a str,
    iter: &mut std::iter::Peekable<std::str::CharIndices<'a>>,
) -> Option<(bool, &'a str)> {
    let &(start, first) = iter.peek()?;
    let is_num = first.is_ascii_digit();
    let mut end = start + first.len_utf8();
    iter.next();

    while let Some(&(idx, ch)) = iter.peek() {
        if ch.is_ascii_digit() != is_num {
            break;
        }
        end = idx + ch.len_utf8();
        iter.next();
    }
    Some((is_num, &s[start..end]))
}

fn compare_numeric_tokens(a: &str, b: &str) -> Ordering {
    let na = a.trim_start_matches('0');
    let nb = b.trim_start_matches('0');
    let na = if na.is_empty() { "0" } else { na };
    let nb = if nb.is_empty() { "0" } else { nb };
    na.len().cmp(&nb.len()).then_with(|| na.cmp(nb))
}

fn compare_text_tokens_ci(a: &str, b: &str) -> Ordering {
    let mut ia = a.chars().flat_map(|c| c.to_lowercase());
    let mut ib = b.chars().flat_map(|c| c.to_lowercase());
    loop {
        match (ia.next(), ib.next()) {
            (None, None) => return Ordering::Equal,
            (None, Some(_)) => return Ordering::Less,
            (Some(_), None) => return Ordering::Greater,
            (Some(ca), Some(cb)) => {
                let ord = ca.cmp(&cb);
                if ord != Ordering::Equal {
                    return ord;
                }
            }
        }
    }
}

/// Validates and normalizes an archive entry path against Zip-Slip and malformed names.
///
/// Rejects: empty paths, NUL or control characters, leading `/` or `\`, Windows drive prefixes (`C:`),
/// any `..` or empty segment after splitting on `/` and `\`, and trailing path separators.
pub fn validate_archive_entry_path(raw: &str) -> Result<String, MediaUtilsError> {
    if raw.is_empty() {
        return Err(MediaUtilsError::InvalidArchivePath {
            path: raw.to_owned(),
            reason: "empty path",
        });
    }
    if raw.chars().any(|c| c == '\0' || c.is_control()) {
        return Err(MediaUtilsError::InvalidArchivePath {
            path: raw.to_owned(),
            reason: "contains NUL or control character",
        });
    }
    if raw.starts_with('/') || raw.starts_with('\\') {
        return Err(MediaUtilsError::InvalidArchivePath {
            path: raw.to_owned(),
            reason: "absolute path is forbidden",
        });
    }
    if has_windows_drive_prefix(raw) {
        return Err(MediaUtilsError::InvalidArchivePath {
            path: raw.to_owned(),
            reason: "Windows drive prefix is forbidden",
        });
    }
    if raw.ends_with('/') || raw.ends_with('\\') {
        return Err(MediaUtilsError::InvalidArchivePath {
            path: raw.to_owned(),
            reason: "directory entry path is not a file",
        });
    }

    let mut normalized = Vec::new();
    for segment in raw.split(['/', '\\']) {
        if segment.is_empty() {
            return Err(MediaUtilsError::InvalidArchivePath {
                path: raw.to_owned(),
                reason: "empty path segment",
            });
        }
        if segment == ".." {
            return Err(MediaUtilsError::InvalidArchivePath {
                path: raw.to_owned(),
                reason: "parent directory traversal ('..') is forbidden",
            });
        }
        if segment == "." {
            return Err(MediaUtilsError::InvalidArchivePath {
                path: raw.to_owned(),
                reason: "relative current-directory segment ('.') is forbidden",
            });
        }
        normalized.push(segment);
    }

    Ok(normalized.join("/"))
}

fn has_windows_drive_prefix(path: &str) -> bool {
    let bytes = path.as_bytes();
    bytes.len() >= 2 && bytes[0].is_ascii_alphabetic() && bytes[1] == b':'
}

/// Returns `false` for macOS metadata directories, hidden dotfiles/folders, and non-image entries.
/// Matches v1 `LocalLibraryImporter.shouldIncludeArchiveEntry`.
pub fn should_include_image_entry(normalized_path: &str) -> bool {
    if normalized_path.is_empty() || normalized_path.ends_with('/') {
        return false;
    }
    let segments: Vec<&str> = normalized_path.split('/').collect();
    if segments
        .iter()
        .any(|seg| seg.is_empty() || seg.starts_with('.') || seg.eq_ignore_ascii_case("__MACOSX"))
    {
        return false;
    }
    match segments.last() {
        Some(file_name) => is_supported_image_name(file_name),
        None => false,
    }
}

/// Inspects a CBZ archive with default limits, returning naturally sorted page metadata and book SHA-256.
pub fn inspect_cbz(path: &Path) -> Result<CbzMetadata, MediaUtilsError> {
    inspect_cbz_with_limits(path, CbzLimits::default())
}

/// Inspects a CBZ archive with explicit safety limits.
/// Never trusts ZIP header sizes; streams every entry through a bounded `Read::take` reader.
pub fn inspect_cbz_with_limits(
    path: &Path,
    limits: CbzLimits,
) -> Result<CbzMetadata, MediaUtilsError> {
    let file = File::open(path)?;
    let mut archive = ZipArchive::new(file)?;

    if archive.len() > limits.max_entries {
        return Err(MediaUtilsError::ArchiveLimitExceeded {
            reason: format!(
                "archive contains {} entries (limit: {})",
                archive.len(),
                limits.max_entries
            ),
        });
    }

    let mut pages_with_digest: Vec<(CbzPageInfo, [u8; 32])> = Vec::new();
    let mut total_bytes = 0u64;
    let mut buf = vec![0u8; COPY_BUF_SIZE];

    for index in 0..archive.len() {
        let entry = archive.by_index(index)?;
        if entry.is_dir() {
            continue;
        }
        let normalized = validate_archive_entry_path(&entry.name()?)?;
        if !should_include_image_entry(&normalized) {
            continue;
        }
        if pages_with_digest.len() >= limits.max_pages {
            return Err(MediaUtilsError::ArchiveLimitExceeded {
                reason: format!("page count exceeds limit of {}", limits.max_pages),
            });
        }

        let remaining_book = limits.max_book_bytes.saturating_sub(total_bytes);
        let entry_cap = limits.max_single_image_bytes.min(remaining_book);
        let (size_bytes, digest_bytes) =
            stream_hash_bounded(entry, entry_cap, limits, total_bytes, &mut buf)?;

        if size_bytes == 0 {
            return Err(MediaUtilsError::InvalidInput(format!(
                "archive image entry is empty: {normalized}"
            )));
        }
        total_bytes = total_bytes
            .checked_add(size_bytes)
            .ok_or_else(|| MediaUtilsError::ArchiveLimitExceeded {
                reason: "cumulative archive byte count overflow".to_owned(),
            })?;

        pages_with_digest.push((
            CbzPageInfo {
                entry_path: normalized,
                size_bytes,
                sha256: hex::encode(digest_bytes),
            },
            digest_bytes,
        ));
    }

    if pages_with_digest.is_empty() {
        return Err(MediaUtilsError::EmptyArchive);
    }

    pages_with_digest.sort_by(|a, b| natural_cmp(&a.0.entry_path, &b.0.entry_path));
    let mut book_hasher = Sha256::new();
    let mut pages = Vec::with_capacity(pages_with_digest.len());
    for (info, digest_bytes) in pages_with_digest {
        book_hasher.update(digest_bytes);
        pages.push(info);
    }

    Ok(CbzMetadata {
        page_count: pages.len(),
        total_bytes,
        book_sha256: hex::encode(book_hasher.finalize()),
        pages,
    })
}

/// Extracts all supported image pages from a CBZ archive into `dest_dir` with default limits.
///
/// Extracted files are written as `0000.<ext>`, `0001.<ext>`, ... in natural reader page order
/// (avoiding nested-directory collisions while preserving original extensions).
pub fn extract_cbz(path: &Path, dest_dir: &Path) -> Result<CbzExtractResult, MediaUtilsError> {
    extract_cbz_with_limits(path, dest_dir, CbzLimits::default())
}

/// Extracts all supported image pages from a CBZ archive into `dest_dir` with explicit limits.
pub fn extract_cbz_with_limits(
    path: &Path,
    dest_dir: &Path,
    limits: CbzLimits,
) -> Result<CbzExtractResult, MediaUtilsError> {
    let file = File::open(path)?;
    let mut archive = ZipArchive::new(file)?;

    if archive.len() > limits.max_entries {
        return Err(MediaUtilsError::ArchiveLimitExceeded {
            reason: format!(
                "archive contains {} entries (limit: {})",
                archive.len(),
                limits.max_entries
            ),
        });
    }

    let mut candidates: Vec<(usize, String)> = Vec::new();
    for index in 0..archive.len() {
        let entry = archive.by_index(index)?;
        if entry.is_dir() {
            continue;
        }
        let normalized = validate_archive_entry_path(&entry.name()?)?;
        if !should_include_image_entry(&normalized) {
            continue;
        }
        candidates.push((index, normalized));
    }

    if candidates.is_empty() {
        return Err(MediaUtilsError::EmptyArchive);
    }
    if candidates.len() > limits.max_pages {
        return Err(MediaUtilsError::ArchiveLimitExceeded {
            reason: format!("page count exceeds limit of {}", limits.max_pages),
        });
    }

    candidates.sort_by(|a, b| natural_cmp(&a.1, &b.1));
    fs::create_dir_all(dest_dir)?;

    let mut total_bytes = 0u64;
    let mut pages = Vec::with_capacity(candidates.len());
    let mut extracted_files = Vec::with_capacity(candidates.len());
    let mut book_hasher = Sha256::new();
    let mut buf = vec![0u8; COPY_BUF_SIZE];
    let pad_width = candidates.len().to_string().len().max(4);

    for (order_idx, (zip_idx, normalized)) in candidates.into_iter().enumerate() {
        let entry = archive.by_index(zip_idx)?;

        let ext = normalized
            .rsplit_once('.')
            .map(|(_, e)| e.to_ascii_lowercase())
            .unwrap_or_else(|| "img".to_owned());
        let out_name = format!("{order_idx:0pad_width$}.{ext}");
        let out_path = dest_dir.join(out_name);

        let remaining_book = limits.max_book_bytes.saturating_sub(total_bytes);
        let entry_cap = limits.max_single_image_bytes.min(remaining_book);

        let mut writer = BufWriter::new(File::create(&out_path)?);
        let result = stream_copy_hash_bounded(
            entry,
            &mut writer,
            entry_cap,
            limits,
            total_bytes,
            &mut buf,
        );
        let (size_bytes, digest_bytes) = match result {
            Ok(v) => v,
            Err(err) => {
                drop(writer);
                let _ = fs::remove_file(&out_path);
                return Err(err);
            }
        };
        writer.flush()?;
        drop(writer);

        if size_bytes == 0 {
            let _ = fs::remove_file(&out_path);
            return Err(MediaUtilsError::InvalidInput(format!(
                "archive image entry is empty: {normalized}"
            )));
        }

        total_bytes = total_bytes
            .checked_add(size_bytes)
            .ok_or_else(|| MediaUtilsError::ArchiveLimitExceeded {
                reason: "cumulative archive byte count overflow".to_owned(),
            })?;
        book_hasher.update(digest_bytes);
        pages.push(CbzPageInfo {
            entry_path: normalized,
            size_bytes,
            sha256: hex::encode(digest_bytes),
        });
        extracted_files.push(out_path);
    }

    Ok(CbzExtractResult {
        metadata: CbzMetadata {
            page_count: pages.len(),
            total_bytes,
            book_sha256: hex::encode(book_hasher.finalize()),
            pages,
        },
        extracted_files,
    })
}

/// Writes naturally ordered pages into a valid CBZ archive (stored compression for already-compressed images).
pub fn export_cbz(pages: &[CbzExportPage], dest_path: &Path) -> Result<CbzMetadata, MediaUtilsError> {
    if pages.is_empty() {
        return Err(MediaUtilsError::EmptyArchive);
    }

    let mut ordered: Vec<(String, &Path)> = Vec::with_capacity(pages.len());
    for page in pages {
        let normalized = validate_archive_entry_path(&page.entry_name)?;
        if !should_include_image_entry(&normalized) {
            return Err(MediaUtilsError::InvalidArchivePath {
                path: page.entry_name.clone(),
                reason: "not an allowed image entry name",
            });
        }
        ordered.push((normalized, page.source_path.as_path()));
    }
    ordered.sort_by(|a, b| natural_cmp(&a.0, &b.0));

    if let Some(parent) = dest_path.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent)?;
        }
    }

    let file = File::create(dest_path)?;
    let mut zip = ZipWriter::new(file);
    let options = SimpleFileOptions::default().compression_method(CompressionMethod::Stored);

    let mut total_bytes = 0u64;
    let mut page_infos = Vec::with_capacity(ordered.len());
    let mut book_hasher = Sha256::new();
    let mut buf = vec![0u8; COPY_BUF_SIZE];

    for (entry_name, src_path) in ordered {
        zip.start_file(&entry_name, options)?;
        let mut src = File::open(src_path)?;
        let mut page_hasher = Sha256::new();
        let mut page_bytes = 0u64;

        loop {
            let n = src.read(&mut buf)?;
            if n == 0 {
                break;
            }
            page_bytes = page_bytes
                .checked_add(n as u64)
                .ok_or_else(|| MediaUtilsError::ArchiveLimitExceeded {
                    reason: "page byte count overflow".to_owned(),
                })?;
            page_hasher.update(&buf[..n]);
            zip.write_all(&buf[..n])?;
        }

        if page_bytes == 0 {
            return Err(MediaUtilsError::InvalidInput(format!(
                "source page file is empty: {}",
                src_path.display()
            )));
        }
        let digest: [u8; 32] = page_hasher.finalize().into();
        book_hasher.update(digest);
        total_bytes = total_bytes
            .checked_add(page_bytes)
            .ok_or_else(|| MediaUtilsError::ArchiveLimitExceeded {
                reason: "book byte count overflow".to_owned(),
            })?;
        page_infos.push(CbzPageInfo {
            entry_path: entry_name,
            size_bytes: page_bytes,
            sha256: hex::encode(digest),
        });
    }

    zip.finish()?;

    Ok(CbzMetadata {
        page_count: page_infos.len(),
        total_bytes,
        book_sha256: hex::encode(book_hasher.finalize()),
        pages: page_infos,
    })
}

fn stream_hash_bounded<R: Read>(
    reader: R,
    entry_cap: u64,
    limits: CbzLimits,
    book_bytes_so_far: u64,
    buf: &mut [u8],
) -> Result<(u64, [u8; 32]), MediaUtilsError> {
    let take_limit = entry_cap.saturating_add(1);
    let mut limited = reader.take(take_limit);
    let mut hasher = Sha256::new();
    let mut read_total = 0u64;

    loop {
        let n = limited.read(buf)?;
        if n == 0 {
            break;
        }
        read_total = read_total.saturating_add(n as u64);
        if read_total > entry_cap {
            return Err(limit_exceeded_error(limits, book_bytes_so_far, read_total));
        }
        hasher.update(&buf[..n]);
    }
    Ok((read_total, hasher.finalize().into()))
}

fn stream_copy_hash_bounded<R: Read, W: Write>(
    reader: R,
    writer: &mut W,
    entry_cap: u64,
    limits: CbzLimits,
    book_bytes_so_far: u64,
    buf: &mut [u8],
) -> Result<(u64, [u8; 32]), MediaUtilsError> {
    let take_limit = entry_cap.saturating_add(1);
    let mut limited = reader.take(take_limit);
    let mut hasher = Sha256::new();
    let mut read_total = 0u64;

    loop {
        let n = limited.read(buf)?;
        if n == 0 {
            break;
        }
        read_total = read_total.saturating_add(n as u64);
        if read_total > entry_cap {
            return Err(limit_exceeded_error(limits, book_bytes_so_far, read_total));
        }
        hasher.update(&buf[..n]);
        writer.write_all(&buf[..n])?;
    }
    Ok((read_total, hasher.finalize().into()))
}

fn limit_exceeded_error(
    limits: CbzLimits,
    book_bytes_so_far: u64,
    entry_bytes: u64,
) -> MediaUtilsError {
    if entry_bytes > limits.max_single_image_bytes {
        MediaUtilsError::ArchiveLimitExceeded {
            reason: format!(
                "single image entry exceeds limit of {} bytes",
                limits.max_single_image_bytes
            ),
        }
    } else {
        MediaUtilsError::ArchiveLimitExceeded {
            reason: format!(
                "cumulative book bytes ({}) exceeds limit of {} bytes",
                book_bytes_so_far.saturating_add(entry_bytes),
                limits.max_book_bytes
            ),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn unique_tmp_dir(label: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!(
            "raven_media_utils_cbz_{label}_{}_{nanos}",
            std::process::id()
        ));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn write_zip_entries(path: &Path, entries: &[(&str, &[u8], CompressionMethod)]) {
        let file = File::create(path).unwrap();
        let mut zip = ZipWriter::new(file);
        for (name, data, method) in entries {
            let opts = SimpleFileOptions::default().compression_method(*method);
            zip.start_file(*name, opts).unwrap();
            zip.write_all(data).unwrap();
        }
        zip.finish().unwrap();
    }

    #[test]
    fn natural_sort_handles_numbers_huge_digits_and_case() {
        let mut names = vec![
            "page10.jpg",
            "page2.jpg",
            "page1.jpg",
            "Page03.jpg",
            "page999999999999999999999999999999.jpg",
            "page1000000000000000000000000000000.jpg",
        ];
        names.sort_by(|a, b| natural_cmp(a, b));
        assert_eq!(
            names,
            vec![
                "page1.jpg",
                "page2.jpg",
                "Page03.jpg",
                "page10.jpg",
                "page999999999999999999999999999999.jpg",
                "page1000000000000000000000000000000.jpg",
            ]
        );
    }

    #[test]
    fn zip_slip_rejects_dangerous_paths() {
        let bad_paths = [
            "",
            "../evil.png",
            "a/../evil.png",
            "a\\..\\b.png",
            "/abs.png",
            "\\abs.png",
            "C:\\evil.png",
            "c:relative.png",
            "dir/file\0.png",
            "dir/./file.png",
            "dir//file.png",
            "dir/",
        ];
        for p in bad_paths {
            assert!(
                validate_archive_entry_path(p).is_err(),
                "expected rejection for {p:?}"
            );
        }
        assert_eq!(
            validate_archive_entry_path("vol1\\page01.png").unwrap(),
            "vol1/page01.png"
        );
    }

    #[test]
    fn filters_macosx_dotfiles_and_non_images() {
        assert!(should_include_image_entry("ch1/001.jpg"));
        assert!(!should_include_image_entry("__MACOSX/._001.jpg"));
        assert!(!should_include_image_entry("ch1/.hidden.png"));
        assert!(!should_include_image_entry("ch1/ComicInfo.xml"));
    }

    #[test]
    fn zip_bomb_and_limits_enforced_against_actual_decompressed_bytes() {
        let dir = unique_tmp_dir("bomb");
        let zip_path = dir.join("bomb.cbz");
        // Highly compressible payload (deflate ratio >> 100x)
        let big = vec![b'A'; 64 * 1024];
        write_zip_entries(&zip_path, &[("001.png", &big, CompressionMethod::Deflated)]);

        // Single image cap exceeded even though compressed archive is tiny
        let err = inspect_cbz_with_limits(
            &zip_path,
            CbzLimits {
                max_single_image_bytes: 1024,
                ..Default::default()
            },
        )
        .unwrap_err();
        assert!(matches!(err, MediaUtilsError::ArchiveLimitExceeded { .. }));

        // Book cap exceeded across multiple pages
        let two_pages = dir.join("two.cbz");
        let p = vec![b'B'; 600];
        write_zip_entries(
            &two_pages,
            &[
                ("001.png", &p, CompressionMethod::Stored),
                ("002.png", &p, CompressionMethod::Stored),
            ],
        );
        let err = inspect_cbz_with_limits(
            &two_pages,
            CbzLimits {
                max_single_image_bytes: 1000,
                max_book_bytes: 1000,
                ..Default::default()
            },
        )
        .unwrap_err();
        assert!(matches!(err, MediaUtilsError::ArchiveLimitExceeded { .. }));

        // Entry count exceeded
        let err = inspect_cbz_with_limits(
            &two_pages,
            CbzLimits {
                max_entries: 1,
                ..Default::default()
            },
        )
        .unwrap_err();
        assert!(matches!(err, MediaUtilsError::ArchiveLimitExceeded { .. }));

        // Page count exceeded
        let err = inspect_cbz_with_limits(
            &two_pages,
            CbzLimits {
                max_pages: 1,
                ..Default::default()
            },
        )
        .unwrap_err();
        assert!(matches!(err, MediaUtilsError::ArchiveLimitExceeded { .. }));

        // Junk entries filtered out cleanly
        let with_junk = dir.join("junk.cbz");
        write_zip_entries(
            &with_junk,
            &[
                ("__MACOSX/001.jpg", b"junk", CompressionMethod::Stored),
                (".DS_Store", b"junk", CompressionMethod::Stored),
                ("notes.txt", b"hello", CompressionMethod::Stored),
                ("page2.png", b"img2", CompressionMethod::Stored),
                ("page10.png", b"img10", CompressionMethod::Stored),
            ],
        );
        let meta = inspect_cbz(&with_junk).unwrap();
        assert_eq!(meta.page_count, 2);
        assert_eq!(meta.pages[0].entry_path, "page2.png");
        assert_eq!(meta.pages[1].entry_path, "page10.png");

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn inspect_and_extract_agree_on_utf8_names_and_reject_invalid_archives() {
        let dir = unique_tmp_dir("utf8");
        let path = dir.join("book.cbz");
        let pages = dir.join("pages");
        write_zip_entries(
            &path,
            &[("第一卷/第02页.png", b"page", CompressionMethod::Deflated)],
        );
        let metadata = inspect_cbz(&path).unwrap();
        assert_eq!(metadata.pages[0].entry_path, "第一卷/第02页.png");
        let extracted = extract_cbz(&path, &pages).unwrap();
        assert_eq!(extracted.metadata, metadata);
        assert_eq!(fs::read(&extracted.extracted_files[0]).unwrap(), b"page");

        fs::write(&path, b"not a zip archive").unwrap();
        assert!(matches!(
            inspect_cbz(&path),
            Err(MediaUtilsError::ArchiveError(_))
        ));
        assert!(matches!(
            extract_cbz(&path, &dir.join("invalid")),
            Err(MediaUtilsError::ArchiveError(_))
        ));
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn export_inspect_extract_roundtrip_preserves_order_and_sha256() {
        let dir = unique_tmp_dir("roundtrip");
        let src_dir = dir.join("src");
        fs::create_dir_all(&src_dir).unwrap();
        let p1 = src_dir.join("p1.png");
        let p2 = src_dir.join("p2.png");
        let p10 = src_dir.join("p10.png");
        fs::write(&p1, b"page-one-bytes").unwrap();
        fs::write(&p2, b"page-two-bytes").unwrap();
        fs::write(&p10, b"page-ten-bytes").unwrap();

        let cbz_path = dir.join("book.cbz");
        let exported = export_cbz(
            &[
                CbzExportPage {
                    entry_name: "page10.png".to_owned(),
                    source_path: p10,
                },
                CbzExportPage {
                    entry_name: "page1.png".to_owned(),
                    source_path: p1,
                },
                CbzExportPage {
                    entry_name: "page2.png".to_owned(),
                    source_path: p2,
                },
            ],
            &cbz_path,
        )
        .unwrap();

        assert_eq!(
            exported
                .pages
                .iter()
                .map(|p| p.entry_path.as_str())
                .collect::<Vec<_>>(),
            vec!["page1.png", "page2.png", "page10.png"]
        );

        let inspected = inspect_cbz(&cbz_path).unwrap();
        assert_eq!(inspected, exported);

        let out_dir = dir.join("extracted");
        let extracted = extract_cbz(&cbz_path, &out_dir).unwrap();
        assert_eq!(extracted.metadata, exported);
        assert_eq!(extracted.extracted_files.len(), 3);
        assert_eq!(fs::read(&extracted.extracted_files[0]).unwrap(), b"page-one-bytes");
        assert_eq!(fs::read(&extracted.extracted_files[1]).unwrap(), b"page-two-bytes");
        assert_eq!(fs::read(&extracted.extracted_files[2]).unwrap(), b"page-ten-bytes");

        let _ = fs::remove_dir_all(&dir);
    }
}
