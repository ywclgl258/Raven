//! Whole-book duplicate detection (op 740). Phase 1 stats every page file and
//! pre-filters books by `(page_count, total_bytes)`. Only colliding buckets stream
//! page-by-page SHA-256 through one reusable 64 KiB buffer.
use super::flag;
use super::image_structure::inspect_file;
use crate::wire::Reader;
use crate::{put_int, put_text};
use ring::digest::{Context, SHA256};
use std::collections::{BTreeMap, HashMap};
use std::fmt::Write as _;
use std::fs::{self, File};
use std::io::Read;
use std::path::Path;

const BUFFER_BYTES: usize = 64 * 1024;

struct Book<'a> {
    id: i32,
    validate: bool,
    pages: Vec<&'a str>,
}

struct Measured<'a> {
    id: i32,
    validate: bool,
    paths: Vec<&'a str>,
    lengths: Vec<u64>,
    total: u64,
}

pub(super) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let book_count = r.count()?;
    let mut books = Vec::with_capacity(book_count);
    for _ in 0..book_count {
        let id = r.int()?;
        let validate = flag(&mut r)?;
        let page_count = r.count()?;
        let mut pages = Vec::with_capacity(page_count);
        for _ in 0..page_count {
            pages.push(r.text()?);
        }
        books.push(Book {
            id,
            validate,
            pages,
        });
    }
    r.finish()?;

    let mut measured = Vec::new();
    for book in books {
        if book.pages.is_empty() {
            continue;
        }
        let mut lengths = Vec::with_capacity(book.pages.len());
        let mut total = 0u64;
        let mut valid = true;
        for path in &book.pages {
            let Ok(meta) = fs::metadata(path) else {
                valid = false;
                break;
            };
            if !meta.is_file() || meta.len() == 0 {
                valid = false;
                break;
            }
            let Some(next) = total.checked_add(meta.len()) else {
                valid = false;
                break;
            };
            total = next;
            lengths.push(meta.len());
        }
        if valid {
            measured.push(Measured {
                id: book.id,
                validate: book.validate,
                paths: book.pages,
                lengths,
                total,
            });
        }
    }
    let scanned_books = i32::try_from(measured.len()).ok()?;

    let mut buckets: BTreeMap<(usize, u64), Vec<usize>> = BTreeMap::new();
    for (index, book) in measured.iter().enumerate() {
        buckets
            .entry((book.paths.len(), book.total))
            .or_default()
            .push(index);
    }

    let mut buffer = vec![0u8; BUFFER_BYTES];
    let mut hashed_candidates = 0i32;
    let mut fingerprinted: Vec<(String, i32)> = Vec::new();
    for indices in buckets.values() {
        if indices.len() < 2 {
            continue;
        }
        for &index in indices {
            hashed_candidates = hashed_candidates.checked_add(1)?;
            if let Some(fingerprint) = fingerprint(&measured[index], &mut buffer) {
                fingerprinted.push((fingerprint, measured[index].id));
            }
        }
    }

    let mut group_index: HashMap<String, usize> = HashMap::new();
    let mut groups: Vec<(String, Vec<i32>)> = Vec::new();
    for (fingerprint, id) in fingerprinted {
        if let Some(&index) = group_index.get(&fingerprint) {
            groups[index].1.push(id);
        } else {
            group_index.insert(fingerprint.clone(), groups.len());
            groups.push((fingerprint, vec![id]));
        }
    }
    let groups: Vec<_> = groups
        .into_iter()
        .filter(|(_, ids)| ids.len() > 1)
        .collect();

    let mut out = Vec::new();
    put_int(&mut out, scanned_books);
    put_int(&mut out, hashed_candidates);
    put_int(&mut out, i32::try_from(groups.len()).ok()?);
    for (fingerprint, ids) in groups {
        put_text(&mut out, &fingerprint);
        put_int(&mut out, i32::try_from(ids.len()).ok()?);
        for id in ids {
            put_int(&mut out, id);
        }
    }
    Some(out)
}

fn fingerprint(book: &Measured<'_>, buffer: &mut [u8]) -> Option<String> {
    let mut book_hasher = Context::new(&SHA256);
    for (path, &expected) in book.paths.iter().zip(book.lengths.iter()) {
        let before = fs::metadata(path).ok()?;
        if !before.is_file() || before.len() != expected {
            return None;
        }
        let modified_before = before.modified().ok();
        if book.validate {
            let expected_i64 = i64::try_from(expected).ok()?;
            let code = inspect_file(Path::new(path), expected_i64, 0)?;
            if code & 1 == 0 {
                return None;
            }
        }
        let mut file = File::open(path).ok()?;
        let mut page_hasher = Context::new(&SHA256);
        let mut remaining = expected;
        while remaining > 0 {
            let to_read = remaining.min(buffer.len() as u64) as usize;
            let read = loop {
                match file.read(&mut buffer[..to_read]) {
                    Ok(0) => return None,
                    Ok(read) => break read,
                    Err(error) if error.kind() == std::io::ErrorKind::Interrupted => continue,
                    Err(_) => return None,
                }
            };
            page_hasher.update(&buffer[..read]);
            remaining -= read as u64;
        }
        let mut probe = [0u8; 1];
        if file.read(&mut probe).ok()? != 0 {
            return None;
        }
        let after = fs::metadata(path).ok()?;
        if after.len() != expected || after.modified().ok() != modified_before {
            return None;
        }
        book_hasher.update(page_hasher.finish().as_ref());
    }
    let digest = book_hasher.finish();
    let mut hex = String::with_capacity(digest.as_ref().len() * 2);
    for byte in digest.as_ref() {
        let _ = write!(hex, "{byte:02x}");
    }
    Some(hex)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{put_int, put_text};
    use std::path::{Path, PathBuf};

    fn temp_root(name: &str) -> PathBuf {
        let root =
            std::env::temp_dir().join(format!("raven-duplicate-{}-{name}", std::process::id()));
        let _ = fs::remove_dir_all(&root);
        fs::create_dir_all(&root).unwrap();
        root
    }

    fn valid_png(payload: &[u8]) -> Vec<u8> {
        let mut out = vec![0x89, b'P', b'N', b'G', 0x0d, 0x0a, 0x1a, 0x0a];
        out.extend_from_slice(&13u32.to_be_bytes());
        out.extend_from_slice(b"IHDR");
        out.extend_from_slice(&[0, 0, 0, 1, 0, 0, 0, 1, 8, 2, 0, 0, 0]);
        out.extend_from_slice(&[0, 0, 0, 0]);
        out.extend_from_slice(&(payload.len() as u32).to_be_bytes());
        out.extend_from_slice(b"IDAT");
        out.extend_from_slice(payload);
        out.extend_from_slice(&[0, 0, 0, 0]);
        out.extend_from_slice(&0u32.to_be_bytes());
        out.extend_from_slice(b"IEND");
        out.extend_from_slice(&0xae42_6082u32.to_be_bytes());
        out
    }

    struct BookSpec<'a> {
        id: i32,
        validate: bool,
        pages: &'a [&'a PathBuf],
    }

    fn frame(books: &[BookSpec<'_>]) -> Vec<u8> {
        let mut out = Vec::new();
        put_int(&mut out, books.len() as i32);
        for book in books {
            put_int(&mut out, book.id);
            put_int(&mut out, i32::from(book.validate));
            put_int(&mut out, book.pages.len() as i32);
            for page in book.pages {
                put_text(&mut out, page.to_str().unwrap());
            }
        }
        out
    }

    struct Report {
        scanned_books: i32,
        hashed_candidates: i32,
        groups: Vec<(String, Vec<i32>)>,
    }

    fn decode(frame: &[u8]) -> Report {
        let mut r = Reader(frame);
        let scanned_books = r.int().unwrap();
        let hashed_candidates = r.int().unwrap();
        let group_count = r.int().unwrap();
        let mut groups = Vec::new();
        for _ in 0..group_count {
            let fingerprint = r.text().unwrap().to_owned();
            let member_count = r.int().unwrap();
            let members = (0..member_count).map(|_| r.int().unwrap()).collect();
            groups.push((fingerprint, members));
        }
        r.finish().unwrap();
        Report {
            scanned_books,
            hashed_candidates,
            groups,
        }
    }

    fn write_page(root: &Path, name: &str, bytes: &[u8]) -> PathBuf {
        let path = root.join(name);
        fs::write(&path, bytes).unwrap();
        path
    }

    fn hex(bytes: &[u8]) -> String {
        let mut out = String::new();
        for byte in bytes {
            let _ = write!(out, "{byte:02x}");
        }
        out
    }

    #[test]
    fn identical_books_group_together_with_expected_fingerprint() {
        let root = temp_root("identical");
        let a = valid_png(b"page-a");
        let b = valid_png(b"page-b-longer");
        let a0 = write_page(&root, "a0.png", &a);
        let a1 = write_page(&root, "a1.png", &b);
        let b0 = write_page(&root, "b0.png", &a);
        let b1 = write_page(&root, "b1.png", &b);
        let data = frame(&[
            BookSpec {
                id: 0,
                validate: false,
                pages: &[&a0, &a1],
            },
            BookSpec {
                id: 1,
                validate: false,
                pages: &[&b0, &b1],
            },
        ]);
        let report = decode(&crate::media::run(740, &data).unwrap());
        assert_eq!(report.scanned_books, 2);
        assert_eq!(report.hashed_candidates, 2);
        assert_eq!(report.groups.len(), 1);
        let (fingerprint, members) = &report.groups[0];
        assert_eq!(members, &vec![0, 1]);
        assert_eq!(fingerprint.len(), 64);
        let mut book = Context::new(&SHA256);
        book.update(ring::digest::digest(&SHA256, &a).as_ref());
        book.update(ring::digest::digest(&SHA256, &b).as_ref());
        assert_eq!(fingerprint, &hex(book.finish().as_ref()));
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn same_pages_in_different_order_are_not_grouped() {
        let root = temp_root("order");
        let a = valid_png(b"page-a");
        let b = valid_png(b"page-b-longer");
        let a0 = write_page(&root, "a0.png", &a);
        let a1 = write_page(&root, "a1.png", &b);
        let b0 = write_page(&root, "b0.png", &b);
        let b1 = write_page(&root, "b1.png", &a);
        let data = frame(&[
            BookSpec {
                id: 0,
                validate: false,
                pages: &[&a0, &a1],
            },
            BookSpec {
                id: 1,
                validate: false,
                pages: &[&b0, &b1],
            },
        ]);
        let report = decode(&crate::media::run(740, &data).unwrap());
        assert_eq!(report.scanned_books, 2);
        assert_eq!(report.hashed_candidates, 2);
        assert!(report.groups.is_empty());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn different_sizes_skip_hashing_entirely() {
        let root = temp_root("sizes");
        let small = write_page(&root, "small.png", b"1234");
        let large = write_page(&root, "large.png", b"1234567890");
        let data = frame(&[
            BookSpec {
                id: 0,
                validate: false,
                pages: &[&small],
            },
            BookSpec {
                id: 1,
                validate: false,
                pages: &[&large],
            },
        ]);
        let report = decode(&crate::media::run(740, &data).unwrap());
        assert_eq!(report.scanned_books, 2);
        assert_eq!(report.hashed_candidates, 0);
        assert!(report.groups.is_empty());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn single_book_bucket_does_not_increment_hashed_candidates() {
        let root = temp_root("single");
        let page = write_page(&root, "page.png", b"only-one");
        let data = frame(&[BookSpec {
            id: 7,
            validate: false,
            pages: &[&page],
        }]);
        let report = decode(&crate::media::run(740, &data).unwrap());
        assert_eq!(report.scanned_books, 1);
        assert_eq!(report.hashed_candidates, 0);
        assert!(report.groups.is_empty());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn missing_empty_and_directory_entries_are_excluded_from_scanned_books() {
        let root = temp_root("excluded");
        let valid = write_page(&root, "valid.png", b"valid-page");
        let empty = write_page(&root, "empty.png", b"");
        let dir = root.join("dir.png");
        fs::create_dir_all(&dir).unwrap();
        let missing = root.join("missing.png");
        let data = frame(&[
            BookSpec {
                id: 0,
                validate: false,
                pages: &[&valid],
            },
            BookSpec {
                id: 1,
                validate: false,
                pages: &[&missing],
            },
            BookSpec {
                id: 2,
                validate: false,
                pages: &[&empty],
            },
            BookSpec {
                id: 3,
                validate: false,
                pages: &[&dir],
            },
            BookSpec {
                id: 4,
                validate: false,
                pages: &[],
            },
            BookSpec {
                id: 5,
                validate: false,
                pages: &[&valid, &missing],
            },
        ]);
        let report = decode(&crate::media::run(740, &data).unwrap());
        assert_eq!(report.scanned_books, 1);
        assert_eq!(report.hashed_candidates, 0);
        assert!(report.groups.is_empty());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn validate_image_structure_rejects_corrupt_fake_image_bytes() {
        let root = temp_root("validate");
        let fake = b"not-an-image-payload";
        let a = write_page(&root, "fake-a.bin", fake);
        let b = write_page(&root, "fake-b.bin", fake);
        let without_validation = frame(&[
            BookSpec {
                id: 0,
                validate: false,
                pages: &[&a],
            },
            BookSpec {
                id: 1,
                validate: false,
                pages: &[&b],
            },
        ]);
        let report = decode(&crate::media::run(740, &without_validation).unwrap());
        assert_eq!(report.groups.len(), 1);

        let with_validation = frame(&[
            BookSpec {
                id: 0,
                validate: true,
                pages: &[&a],
            },
            BookSpec {
                id: 1,
                validate: true,
                pages: &[&b],
            },
        ]);
        let report = decode(&crate::media::run(740, &with_validation).unwrap());
        assert_eq!(report.scanned_books, 2);
        assert_eq!(report.hashed_candidates, 2);
        assert!(report.groups.is_empty());

        let png = valid_png(b"real-image");
        let c = write_page(&root, "c.png", &png);
        let d = write_page(&root, "d.png", &png);
        let valid_images = frame(&[
            BookSpec {
                id: 0,
                validate: true,
                pages: &[&c],
            },
            BookSpec {
                id: 1,
                validate: true,
                pages: &[&d],
            },
        ]);
        let report = decode(&crate::media::run(740, &valid_images).unwrap());
        assert_eq!(report.groups.len(), 1);
        assert_eq!(report.groups[0].1, vec![0, 1]);
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn rejects_malformed_frames() {
        assert!(crate::media::run(740, &[]).is_none());
        let mut data = Vec::new();
        put_int(&mut data, 1);
        put_int(&mut data, 0);
        put_int(&mut data, 2);
        assert!(crate::media::run(740, &data).is_none());
        let mut data = Vec::new();
        put_int(&mut data, 1);
        put_int(&mut data, 0);
        put_int(&mut data, 0);
        put_int(&mut data, 0);
        put_int(&mut data, 0);
        assert!(crate::media::run(740, &data).is_none());
    }
}
