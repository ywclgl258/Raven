use std::collections::HashMap;
use std::fs::{self, File};
use std::io::Read;
use std::path::{Path, PathBuf};
use std::time::SystemTime;

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::cbz::natural_cmp;
use crate::image_validator::is_supported_image_name;

const HASH_BUF_SIZE: usize = 64 * 1024;

/// Candidate comic/gallery book supplied to the read-only two-phase duplicate scanner.
#[derive(Debug, Clone)]
pub struct BookCandidate {
    pub id: String,
    pub path: PathBuf,
    /// Page files in natural reader order.
    pub page_files: Vec<PathBuf>,
}

/// Verified copy within a duplicate group.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DuplicateCopy {
    pub id: String,
    pub path: PathBuf,
    pub page_count: usize,
    pub total_bytes: u64,
}

/// Group of books sharing an identical canonical page-by-page SHA-256 fingerprint.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DuplicateGroup {
    pub fingerprint: String,
    pub copies: Vec<DuplicateCopy>,
    pub unit_bytes: u64,
    pub reclaimable_bytes: u64,
}

/// Aggregate read-only scan report produced by [`scan_duplicates`].
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DuplicateReport {
    pub groups: Vec<DuplicateGroup>,
    pub scanned_books: usize,
    pub skipped_singletons: usize,
    pub hashed_candidates: usize,
    pub skipped_unstable: usize,
    pub total_reclaimable_bytes: u64,
}

struct MeasuredBook<'a> {
    candidate: &'a BookCandidate,
    page_lengths: Vec<u64>,
    total_bytes: u64,
}

/// Read-only two-phase duplicate book scanner matching v1 `DuplicateScanner`.
///
/// 1. Phase 1: pre-buckets valid books by `(page_count, total_bytes)`. Singleton buckets are skipped
///    without opening or hashing any image bytes.
/// 2. Phase 2: for multi-element buckets, captures `(size, mtime)` before reading each page,
///    stream-hashes pages in order into a canonical whole-book SHA-256 digest, re-checks
///    `(size, mtime)` afterward (skipping any candidate that changed mid-scan), and groups exact
///    SHA-256 matches.
///
/// Never deletes or modifies any files on disk.
pub fn scan_duplicates(candidates: &[BookCandidate]) -> DuplicateReport {
    let mut measured = Vec::with_capacity(candidates.len());

    for candidate in candidates {
        if candidate.page_files.is_empty() {
            continue;
        }
        let mut lengths = Vec::with_capacity(candidate.page_files.len());
        let mut total_bytes = 0u64;
        let mut valid = true;

        for page in &candidate.page_files {
            match fs::metadata(page) {
                Ok(meta) if meta.is_file() && meta.len() > 0 => {
                    let len = meta.len();
                    match total_bytes.checked_add(len) {
                        Some(sum) => {
                            total_bytes = sum;
                            lengths.push(len);
                        }
                        None => {
                            valid = false;
                            break;
                        }
                    }
                }
                _ => {
                    valid = false;
                    break;
                }
            }
        }

        if valid && !lengths.is_empty() {
            measured.push(MeasuredBook {
                candidate,
                page_lengths: lengths,
                total_bytes,
            });
        }
    }

    let scanned_books = measured.len();
    let mut buckets: HashMap<(usize, u64), Vec<MeasuredBook<'_>>> = HashMap::new();
    for entry in measured {
        let key = (entry.page_lengths.len(), entry.total_bytes);
        buckets.entry(key).or_default().push(entry);
    }

    let mut groups = Vec::new();
    let mut skipped_singletons = 0usize;
    let mut hashed_candidates = 0usize;
    let mut skipped_unstable = 0usize;
    let mut buf = vec![0u8; HASH_BUF_SIZE];

    for bucket in buckets.into_values() {
        if bucket.len() < 2 {
            skipped_singletons += 1;
            continue;
        }

        let mut by_digest: HashMap<String, Vec<DuplicateCopy>> = HashMap::new();
        for entry in bucket {
            hashed_candidates += 1;
            match compute_book_fingerprint(&entry, &mut buf) {
                Some(digest) => {
                    by_digest.entry(digest).or_default().push(DuplicateCopy {
                        id: entry.candidate.id.clone(),
                        path: entry.candidate.path.clone(),
                        page_count: entry.page_lengths.len(),
                        total_bytes: entry.total_bytes,
                    });
                }
                None => {
                    skipped_unstable += 1;
                }
            }
        }

        for (fingerprint, mut copies) in by_digest {
            if copies.len() > 1 {
                copies.sort_by(|a, b| a.id.cmp(&b.id).then_with(|| a.path.cmp(&b.path)));
                let unit_bytes = copies[0].total_bytes;
                let reclaimable_bytes = unit_bytes.saturating_mul((copies.len() - 1) as u64);
                groups.push(DuplicateGroup {
                    fingerprint,
                    copies,
                    unit_bytes,
                    reclaimable_bytes,
                });
            }
        }
    }

    groups.sort_by(|a, b| {
        b.reclaimable_bytes
            .cmp(&a.reclaimable_bytes)
            .then_with(|| a.fingerprint.cmp(&b.fingerprint))
    });
    let total_reclaimable_bytes = groups
        .iter()
        .fold(0u64, |acc, g| acc.saturating_add(g.reclaimable_bytes));

    DuplicateReport {
        groups,
        scanned_books,
        skipped_singletons,
        hashed_candidates,
        skipped_unstable,
        total_reclaimable_bytes,
    }
}

/// Convenience helper that builds [`BookCandidate`] entries from book directory roots by listing
/// direct supported image files in natural order.
pub fn scan_duplicate_directories(roots: &[PathBuf]) -> DuplicateReport {
    let candidates: Vec<BookCandidate> = roots
        .iter()
        .filter_map(|root| candidate_from_directory(root))
        .collect();
    scan_duplicates(&candidates)
}

fn candidate_from_directory(root: &Path) -> Option<BookCandidate> {
    let entries = fs::read_dir(root).ok()?;
    let mut pages = Vec::new();
    for entry in entries.flatten() {
        let path = entry.path();
        if !path.is_file() {
            continue;
        }
        let Some(name) = path.file_name().and_then(|n| n.to_str()) else {
            continue;
        };
        if name.starts_with('.') || !is_supported_image_name(name) {
            continue;
        }
        pages.push((name.to_owned(), path));
    }
    if pages.is_empty() {
        return None;
    }
    pages.sort_by(|a, b| natural_cmp(&a.0, &b.0));
    let id = root
        .file_name()
        .and_then(|n| n.to_str())
        .map(str::to_owned)
        .unwrap_or_else(|| root.display().to_string());
    Some(BookCandidate {
        id,
        path: root.to_path_buf(),
        page_files: pages.into_iter().map(|(_, p)| p).collect(),
    })
}

fn compute_book_fingerprint(entry: &MeasuredBook<'_>, buf: &mut [u8]) -> Option<String> {
    let mut book_hasher = Sha256::new();

    for (page_path, &expected_len) in entry
        .candidate
        .page_files
        .iter()
        .zip(entry.page_lengths.iter())
    {
        let meta_before = fs::metadata(page_path).ok()?;
        let mtime_before: Option<SystemTime> = meta_before.modified().ok();
        if !meta_before.is_file() || meta_before.len() != expected_len {
            return None;
        }

        let mut file = File::open(page_path).ok()?;
        let mut page_hasher = Sha256::new();
        let mut remaining = expected_len;

        while remaining > 0 {
            let to_read = (remaining.min(buf.len() as u64)) as usize;
            let read = file.read(&mut buf[..to_read]).ok()?;
            if read == 0 {
                return None;
            }
            page_hasher.update(&buf[..read]);
            remaining -= read as u64;
        }

        // Verify EOF so a file that grew mid-read is treated as unstable.
        let mut extra = [0u8; 1];
        if file.read(&mut extra).ok()? != 0 {
            return None;
        }

        let meta_after = fs::metadata(page_path).ok()?;
        let mtime_after: Option<SystemTime> = meta_after.modified().ok();
        if meta_after.len() != expected_len || mtime_after != mtime_before {
            return None;
        }

        book_hasher.update(page_hasher.finalize());
    }

    Some(hex::encode(book_hasher.finalize()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::UNIX_EPOCH;

    fn unique_tmp_dir(label: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!(
            "raven_media_utils_dup_{label}_{}_{nanos}",
            std::process::id()
        ));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn create_book(dir: &Path, pages: &[(&str, &[u8])]) -> BookCandidate {
        fs::create_dir_all(dir).unwrap();
        let mut files = Vec::new();
        for (name, content) in pages {
            let p = dir.join(name);
            fs::write(&p, content).unwrap();
            files.push(p);
        }
        BookCandidate {
            id: dir.file_name().unwrap().to_str().unwrap().to_owned(),
            path: dir.to_path_buf(),
            page_files: files,
        }
    }

    #[test]
    fn skips_singletons_without_hashing_and_groups_exact_duplicates() {
        let root = unique_tmp_dir("scan");
        let unique_book = create_book(&root.join("unique"), &[("001.jpg", b"unique-content-12345")]);
        let dup_a = create_book(
            &root.join("dir_a/book_dup"),
            &[("001.jpg", b"AAAA"), ("002.jpg", b"BBBB")],
        );
        let dup_b = create_book(
            &root.join("dir_b/book_dup_copy"),
            &[("001.jpg", b"AAAA"), ("002.jpg", b"BBBB")],
        );
        let same_size_diff = create_book(
            &root.join("dir_c/same_size"),
            &[("001.jpg", b"CCCC"), ("002.jpg", b"DDDD")],
        );

        let report = scan_duplicates(&[unique_book, dup_a, dup_b, same_size_diff]);
        assert_eq!(report.scanned_books, 4);
        assert_eq!(report.skipped_singletons, 1);
        // Only the 3 colliding books (2 pages, 8 bytes) should be hashed!
        assert_eq!(report.hashed_candidates, 3);
        assert_eq!(report.skipped_unstable, 0);
        assert_eq!(report.groups.len(), 1);
        assert_eq!(report.groups[0].copies.len(), 2);
        assert_eq!(report.groups[0].unit_bytes, 8);
        assert_eq!(report.groups[0].reclaimable_bytes, 8);
        assert_eq!(report.total_reclaimable_bytes, 8);

        // Read-only invariant: all files still exist.
        assert!(root.join("dir_a/book_dup/001.jpg").is_file());
        assert!(root.join("dir_b/book_dup_copy/001.jpg").is_file());

        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn singleton_only_input_performs_zero_hashing() {
        let root = unique_tmp_dir("singletons");
        let b1 = create_book(&root.join("b1"), &[("1.png", b"1")]);
        let b2 = create_book(&root.join("b2"), &[("1.png", b"22")]);
        let b3 = create_book(&root.join("b3"), &[("1.png", b"3"), ("2.png", b"4")]);

        let report = scan_duplicates(&[b1, b2, b3]);
        assert_eq!(report.scanned_books, 3);
        assert_eq!(report.skipped_singletons, 3);
        assert_eq!(report.hashed_candidates, 0);
        assert!(report.groups.is_empty());

        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn directory_scanner_matches_cbz_book_sha256() {
        let root = unique_tmp_dir("cbz_parity");
        let book_a = root.join("book_a");
        let book_b = root.join("book_b");
        create_book(&book_a, &[("page2.png", b"two"), ("page10.png", b"ten")]);
        create_book(&book_b, &[("page2.png", b"two"), ("page10.png", b"ten")]);

        let cbz_path = root.join("book.cbz");
        let meta = crate::cbz::export_cbz(
            &[
                crate::cbz::CbzExportPage {
                    entry_name: "page2.png".to_owned(),
                    source_path: book_a.join("page2.png"),
                },
                crate::cbz::CbzExportPage {
                    entry_name: "page10.png".to_owned(),
                    source_path: book_a.join("page10.png"),
                },
            ],
            &cbz_path,
        )
        .unwrap();

        let report = scan_duplicate_directories(&[book_a, book_b]);
        assert_eq!(report.groups.len(), 1);
        assert_eq!(report.groups[0].fingerprint, meta.book_sha256);

        let _ = fs::remove_dir_all(&root);
    }
}
