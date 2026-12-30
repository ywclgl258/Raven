use super::*;
use base64::{engine::general_purpose::STANDARD, Engine};
use raven_download::{
    ensure_confined, read_manifest, sha256_bytes_hex, ChapterLoader, DownloadError,
    OFFLINE_FILE_MANIFEST_NAME,
};
use serde::{Deserialize, Serialize};
use std::{
    fs,
    future::Future,
    path::{Path, PathBuf},
    pin::Pin,
};

const MAX_BYTES: usize = 24 * 1024 * 1024;

fn unavailable() -> CoreFfiError {
    invalid("小说下载缺失、损坏或目录已变化")
}

#[derive(Serialize, Deserialize)]
#[serde(tag = "type")]
enum Block {
    #[serde(rename = "com.raven.app.core.model.NovelContentBlock.Paragraph")]
    Paragraph { text: String },
    #[serde(rename = "com.raven.app.core.model.NovelContentBlock.Image")]
    Image { url: String },
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Chapter {
    site_id: String,
    novel_id: String,
    chapter_id: String,
    title: String,
    url: String,
    blocks: Vec<Block>,
}

struct GuestChapters<'a> {
    engine: &'a RavenCoreEngine,
    book: &'a Book,
}

impl ChapterLoader for GuestChapters<'_> {
    fn load(
        &self,
        index: usize,
    ) -> Pin<Box<dyn Future<Output = Result<Vec<u8>, DownloadError>> + Send + '_>> {
        Box::pin(async move {
            let book = self.book;
            let body = self
                .engine
                .novel_body(book, index)
                .await
                .map_err(|_| DownloadError::Integrity("Unable to parse chapter".into()))?;
            let mut blocks: Vec<_> = body
                .text
                .into_iter()
                .map(|text| Block::Paragraph { text })
                .collect();
            let mut size = 0;
            for url in body.images {
                let image = self
                    .engine
                    .load_reader_image(book.target(index, 1, true), url, false, false)
                    .await
                    .map_err(|_| DownloadError::Network("Illustration unavailable".into()))?;
                size += image.len();
                if size > MAX_BYTES * 3 / 4 {
                    return Err(DownloadError::Integrity("Chapter too large".into()));
                }
                blocks.push(Block::Image {
                    url: format!(
                        "data:application/octet-stream;base64,{}",
                        STANDARD.encode(image)
                    ),
                });
            }
            let unit = &book.units[index];
            let bytes = serde_json::to_vec(&Chapter {
                site_id: book.site.clone(),
                novel_id: book.work.clone(),
                chapter_id: unit.key.clone(),
                title: unit.label.clone(),
                url: String::new(),
                blocks,
            })?;
            if bytes.len() > MAX_BYTES {
                return Err(DownloadError::Integrity("Chapter too large".into()));
            }
            self.engine
                .check_reader(
                    &book.site,
                    &book.work,
                    &format!("{}:{}", book.work, unit.key),
                )
                .map_err(|_| DownloadError::Cancelled("Work hidden".into()))?;
            Ok(bytes)
        })
    }
}

struct LocalBook {
    book: Book,
    folder: PathBuf,
    // Bound to the current generation and not to caller-supplied chapter paths.
    digests: Vec<(String, u64)>,
    created: i64,
}

impl LocalBook {
    fn read(&self, index: usize) -> Result<Body, CoreFfiError> {
        let unit = &self.book.units[index];
        let (digest, size) = &self.digests[index];
        let path = self.folder.join(&unit.file_name);
        if !fs::symlink_metadata(&path).is_ok_and(|m| m.is_file() && m.len() == *size) {
            return Err(unavailable());
        }
        let bytes = fs::read(path).map_err(|_| unavailable())?;
        if bytes.len() as u64 != *size || sha256_bytes_hex(&bytes) != *digest {
            return Err(unavailable());
        }
        let chapter: Chapter = serde_json::from_slice(&bytes).map_err(|_| unavailable())?;
        if chapter.site_id != self.book.site
            || chapter.novel_id != self.book.work
            || chapter.chapter_id != unit.key
            || chapter.title != unit.label
            || chapter.blocks.is_empty()
            || chapter.blocks.len() > 50_128
        {
            return Err(unavailable());
        }
        let mut body = Body {
            text: vec![],
            images: vec![],
        };
        for block in chapter.blocks {
            match block {
                Block::Paragraph { text } if !text.trim().is_empty() && body.images.is_empty() => {
                    body.text.push(text)
                }
                Block::Image { url }
                    if body.images.len() < 128
                        && url.starts_with("data:application/octet-stream;base64,") =>
                {
                    body.images.push(url)
                }
                _ => return Err(unavailable()),
            }
        }
        Ok(body)
    }
    fn image_key(&self, index: usize, page: usize) -> String {
        format!("raven-novel:{}/{page}", self.digests[index].0)
    }
}

impl RavenCoreEngine {
    pub(crate) async fn run_novel_job(
        &self,
        lease: &mut raven_download::queue::FileDownloadLease<'_>,
    ) -> Result<(), CoreFfiError> {
        let row = lease.row();
        let book = self
            .novel_book(&row.site_id, &row.media_id, &row.url)
            .await?;
        let offer = book.offer().ok_or_else(unavailable)?;
        if !owned(row)
            || row.id != offer.id
            || row.url != book.url
            || row.quality.as_ref() != Some(&offer.revision)
            || row.total_units != book.units.len() as i64
        {
            return Err(unavailable());
        }
        let chapters = GuestChapters {
            engine: self,
            book: &book,
        };
        match lease
            .run_novel(&book.units, now_epoch_ms(), &chapters)
            .await
        {
            Ok(_) | Err(DownloadError::Cancelled(_)) => Ok(()),
            Err(error) => Err(error.into()),
        }
    }

    fn local_novel(&self, site: &str, work: &str) -> Result<LocalBook, CoreFfiError> {
        let row = self
            .db
            .file_download(&job_id(site, work))?
            .filter(owned)
            .ok_or_else(unavailable)?;
        let layout = self.coordinator()?.layout();
        let folder = layout.novel_item_dir(site, work);
        if row.site_id != site
            || row.media_id != work
            || row.status != "COMPLETED"
            || row.local_path.as_deref().map(Path::new) != Some(folder.as_path())
        {
            return Err(unavailable());
        }
        ensure_confined(&layout.root, &folder).map_err(|_| unavailable())?;
        if !fs::symlink_metadata(folder.join(OFFLINE_FILE_MANIFEST_NAME)).is_ok_and(|m| m.is_file())
        {
            return Err(unavailable());
        }
        let manifest = read_manifest(&folder)
            .map_err(|_| unavailable())?
            .ok_or_else(unavailable)?;
        if manifest.kind != DownloadMediaKind::Novel
            || manifest.site_id != site
            || manifest.media_id != work
            || manifest.units.len() as i64 != row.total_units
            || row.quality
                != Some(revision(manifest.units.iter().map(|u| {
                    (
                        u.key.as_str(),
                        u.label.as_str(),
                        u.source_sha256.clone().unwrap_or_default(),
                    )
                })))
        {
            return Err(unavailable());
        }
        let mut units = Vec::new();
        let mut digests = Vec::new();
        for slot in manifest.units {
            if !slot.completed
                || slot.downloaded_bytes == 0
                || slot.downloaded_bytes > MAX_BYTES as u64
                || filename(&slot.key).as_ref() != Some(&slot.file_name)
                || !safe_label(&slot.label)
                || !slot
                    .source_sha256
                    .as_ref()
                    .is_some_and(|s| s.len() == 64 && s.bytes().all(|b| b.is_ascii_hexdigit()))
            {
                return Err(unavailable());
            }
            digests.push((slot.sha256.ok_or_else(unavailable)?, slot.downloaded_bytes));
            units.push(FileUnitRequest {
                key: slot.key,
                label: slot.label,
                file_name: slot.file_name,
                url: String::new(),
                referer: None,
                expected_bytes: None,
            });
        }
        let book = Book {
            site: row.site_id,
            work: row.media_id,
            title: row.title,
            url: row.url,
            units,
        };
        self.check_novel(&book)?;
        Ok(LocalBook {
            book,
            folder,
            digests,
            created: row.created_at,
        })
    }

    pub(in crate::reader) fn check_offline_chapter(
        &self,
        target: &FfiReadingTarget,
    ) -> Result<(), CoreFfiError> {
        let local = self.local_novel(&target.site_id, &target.work_id)?;
        local.book.selected(self, Some(target.chapter_id()))?;
        Ok(())
    }

    pub(crate) fn check_local_novel(
        &self,
        site: &str,
        work: &str,
        path: &str,
    ) -> Result<(), CoreFfiError> {
        if self.local_novel(site, work)?.folder != Path::new(path) {
            return Err(unavailable());
        }
        Ok(())
    }

    fn confirm_novel(&self, local: &LocalBook) -> Result<(), CoreFfiError> {
        let current = self.local_novel(&local.book.site, &local.book.work)?;
        if current.created != local.created || current.digests != local.digests {
            return Err(unavailable());
        }
        Ok(())
    }

    pub(in crate::reader) fn offline_illustration(
        &self,
        target: &FfiReadingTarget,
        key: &str,
    ) -> Result<Vec<u8>, CoreFfiError> {
        let local = self.local_novel(&target.site_id, &target.work_id)?;
        let index = local.book.selected(self, Some(target.chapter_id()))?;
        let body = local.read(index)?;
        let data = body
            .images
            .iter()
            .enumerate()
            .find(|(i, _)| local.image_key(index, *i) == key)
            .and_then(|(_, data)| data.split_once(','))
            .ok_or_else(unavailable)?
            .1;
        let bytes = STANDARD.decode(data).map_err(|_| unavailable())?;
        raven_media_utils::validate_image_bytes(&bytes)?;
        self.confirm_novel(&local)?;
        Ok(bytes)
    }
}

#[uniffi::export]
impl RavenCoreEngine {
    pub fn open_offline_novel(
        &self,
        site_id: String,
        work_id: String,
        chapter_id: Option<String>,
    ) -> Result<FfiReaderContent, CoreFfiError> {
        let local = self.local_novel(&site_id, &work_id)?;
        let index = local.book.selected(self, chapter_id.as_deref())?;
        let body = local.read(index)?;
        let target = local
            .book
            .target(index, (body.text.len() + body.images.len()) as u32, false);
        let keys = (0..body.images.len())
            .map(|page| local.image_key(index, page))
            .collect();
        self.confirm_novel(&local)?;
        let mut content = self.reader_content(target, local.book.chapters(), keys)?;
        content.paragraphs = body.text;
        Ok(content)
    }
}
