//! Index one local book without unpacking the archive or reading all pages into memory.
use std::fs::{self, File};
use std::io::Read;
use std::path::{Path, PathBuf};

use zip::ZipArchive;

use crate::{
    is_supported_image_name, natural_cmp, should_include_image_entry, validate_archive_entry_path,
    validate_image_bytes, MediaUtilsError, MAX_ARCHIVE_ENTRIES, MAX_BOOK_BYTES, MAX_PAGES,
    MAX_VALIDATED_IMAGE_BYTES,
};

/// Android owns document permissions. Each access returns a new owned handle,
/// so indexing never keeps a descriptor alive after a grant is revoked.
pub trait DocumentSource: Send + Sync {
    fn can_read(&self) -> bool;
    fn open(&self, child_id: Option<&str>) -> std::io::Result<File>;
}

pub struct DocumentChild {
    pub id: String,
    pub name: String,
    pub size: Option<u64>,
}

pub struct LocalBook {
    root: Root,
    pages: Vec<Page>,
}

enum Root {
    Path(PathBuf),
    Document(Box<dyn DocumentSource>),
}

impl Root {
    fn check_access(&self) -> Result<(), MediaUtilsError> {
        match self {
            Self::Path(path) => {
                check_metadata(path)?;
            }
            Self::Document(source) if !source.can_read() => {
                return Err(invalid("Document permission expired"))
            }
            Self::Document(_) => {}
        }
        Ok(())
    }

    fn open(&self, child: Option<&str>) -> Result<File, MediaUtilsError> {
        match self {
            Self::Path(path) => {
                let file = child.map_or_else(|| path.clone(), |name| path.join(name));
                if !check_metadata(&file)?.is_file() {
                    return Err(invalid("Missing image file"));
                }
                Ok(File::open(file)?)
            }
            Self::Document(source) => Ok(source.open(child)?),
        }
    }
}

struct Page {
    name: String,
    location: Location,
}

enum Location {
    Single,
    Child(String),
    Entry(usize),
}

#[derive(Default)]
struct Index {
    pages: Vec<Page>,
    size: u64,
}

impl Index {
    fn add(&mut self, name: String, location: Location, len: u64) -> Result<(), MediaUtilsError> {
        if len == 0 || len > MAX_VALIDATED_IMAGE_BYTES || self.pages.len() >= MAX_PAGES {
            return Err(invalid("Invalid image size or page count"));
        }
        self.size += len;
        if self.size > MAX_BOOK_BYTES {
            return Err(invalid("Book exceeds size limit"));
        }
        self.pages.push(Page { name, location });
        Ok(())
    }

    fn file(&mut self, root: &Root, name: &str) -> Result<(), MediaUtilsError> {
        let file = root.open(None)?;
        let len = file.metadata()?.len();
        if is_supported_image_name(name) {
            // Some providers report a zero length for a pipe. The read is still bounded.
            let len = if len == 0 && matches!(root, Root::Document(_)) {
                MAX_VALIDATED_IMAGE_BYTES
            } else {
                len
            };
            return self.add(name.into(), Location::Single, len);
        }
        let extension = Path::new(name)
            .extension()
            .and_then(|s| s.to_str())
            .unwrap_or_default()
            .to_ascii_lowercase();
        if !matches!(extension.as_str(), "cbz" | "zip") {
            return Err(invalid("Unsupported book type"));
        }
        let mut archive = ZipArchive::new(file)?;
        if archive.len() > MAX_ARCHIVE_ENTRIES {
            return Err(invalid("Too many archive entries"));
        }
        for idx in 0..archive.len() {
            let entry = archive.by_index(idx)?;
            if entry.is_dir() {
                continue;
            }
            let name = validate_archive_entry_path(&entry.name()?)?;
            if should_include_image_entry(&name) {
                self.add(name, Location::Entry(idx), entry.size())?;
            }
        }
        Ok(())
    }

    fn finish(mut self, root: Root) -> Result<LocalBook, MediaUtilsError> {
        if self.pages.is_empty() {
            return Err(MediaUtilsError::EmptyArchive);
        }
        self.pages.sort_by(|a, b| natural_cmp(&a.name, &b.name));
        Ok(LocalBook {
            root,
            pages: self.pages,
        })
    }
}

fn invalid(reason: &str) -> MediaUtilsError {
    MediaUtilsError::InvalidInput(reason.to_owned())
}

fn check_metadata(path: &Path) -> Result<fs::Metadata, MediaUtilsError> {
    let metadata = fs::symlink_metadata(path)?;
    if metadata.is_symlink() || !(metadata.is_file() || metadata.is_dir()) {
        return Err(invalid("Unsupported local file"));
    }
    Ok(metadata)
}

impl LocalBook {
    pub fn open(path: &Path) -> Result<Self, MediaUtilsError> {
        let root = Root::Path(path.to_owned());
        let mut index = Index::default();
        if check_metadata(path)?.is_dir() {
            for (ordinal, item) in fs::read_dir(path)?.enumerate() {
                if ordinal >= MAX_ARCHIVE_ENTRIES {
                    return Err(invalid("Too many directory entries"));
                }
                let item = item?;
                let Ok(name) = item.file_name().into_string() else {
                    continue;
                };
                if item.file_type()?.is_file() && should_include_image_entry(&name) {
                    index.add(name.clone(), Location::Child(name), item.metadata()?.len())?;
                }
            }
        } else {
            index.file(&root, &path.to_string_lossy())?;
        }
        index.finish(root)
    }

    pub fn open_document(
        source: Box<dyn DocumentSource>,
        name: &str,
        children: Option<Vec<DocumentChild>>,
    ) -> Result<Self, MediaUtilsError> {
        let root = Root::Document(source);
        root.check_access()?;
        let mut index = Index::default();
        if let Some(children) = children {
            if children.len() > MAX_ARCHIVE_ENTRIES {
                return Err(invalid("Too many directory entries"));
            }
            let mut seen = std::collections::HashSet::new();
            for child in children {
                if !should_include_image_entry(&child.name) {
                    continue;
                }
                if child.name.contains(['/', '\\'])
                    || child.name.chars().any(char::is_control)
                    || child.id.is_empty()
                    || !seen.insert(child.id.clone())
                {
                    return Err(invalid("Invalid document entry"));
                }
                // Reserve the maximum for unknown lengths without opening every cloud-backed page.
                index.add(
                    child.name,
                    Location::Child(child.id),
                    child.size.unwrap_or(MAX_VALIDATED_IMAGE_BYTES),
                )?;
            }
        } else {
            index.file(&root, name)?;
        }
        index.finish(root)
    }

    pub fn page_count(&self) -> usize {
        self.pages.len()
    }

    pub fn read_page(&self, index: usize) -> Result<Vec<u8>, MediaUtilsError> {
        let page = self
            .pages
            .get(index)
            .ok_or_else(|| invalid("Invalid page index"))?;
        self.root.check_access()?;
        let bytes = match &page.location {
            Location::Single => read_image(self.root.open(None)?),
            Location::Child(id) => read_image(self.root.open(Some(id))?),
            Location::Entry(index) => {
                let mut archive = ZipArchive::new(self.root.open(None)?)?;
                let entry = archive.by_index(*index)?;
                if validate_archive_entry_path(&entry.name()?)? != page.name {
                    return Err(invalid("Archive changed, reopen the work"));
                }
                read_image(entry)
            }
        }?;
        self.root.check_access()?;
        Ok(bytes)
    }
}

fn read_image(input: impl Read) -> Result<Vec<u8>, MediaUtilsError> {
    let mut bytes = Vec::new();
    input
        .take(MAX_VALIDATED_IMAGE_BYTES + 1)
        .read_to_end(&mut bytes)?;
    validate_image_bytes(&bytes)?;
    Ok(bytes)
}

#[cfg(test)]
mod tests {
    use super::*;

    struct IndexOnly;
    impl DocumentSource for IndexOnly {
        fn can_read(&self) -> bool {
            true
        }
        fn open(&self, _: Option<&str>) -> std::io::Result<File> {
            panic!("folder indexing must not open page descriptors")
        }
    }

    #[test]
    fn document_folder_index_defends_page_counts_sizes_and_duplicate_handles() {
        let child = |id: usize, size| DocumentChild {
            id: id.to_string(),
            name: format!("{id}.png"),
            size,
        };
        let build = |items| LocalBook::open_document(Box::new(IndexOnly), "book", Some(items));
        assert!(build(vec![child(1, None), child(1, None)]).is_err());
        assert!(build(vec![child(1, Some(MAX_VALIDATED_IMAGE_BYTES + 1))]).is_err());
        assert!(build((0..=MAX_PAGES).map(|i| child(i, Some(1))).collect()).is_err());
        assert!(build(
            (0..=MAX_BOOK_BYTES / MAX_VALIDATED_IMAGE_BYTES)
                .map(|i| child(i as usize, None))
                .collect()
        )
        .is_err());
        let mut unsafe_name = child(1, Some(1));
        unsafe_name.name = "folder/file.png".into();
        assert!(build(vec![unsafe_name]).is_err());
        let index = build(vec![child(12, Some(5)), child(2, None)]).expect("valid book");
        assert_eq!(index.pages[0].name, "2.png");
        assert!(index.read_page(2).is_err());
    }

    #[test]
    fn corrupt_or_growing_pages_fail_with_bounded_reads() {
        assert!(read_image(&b"not an image"[..]).is_err());
        let mut oversized = std::io::repeat(0).take(MAX_VALIDATED_IMAGE_BYTES + 128);
        assert!(matches!(
            read_image(&mut oversized),
            Err(MediaUtilsError::SizeLimitExceeded { .. })
        ));
        assert_eq!(oversized.limit(), 127);
    }
}
