//! Novel chapters are parsed by the owning guest. Chapter links stay on the Rust side.
use super::{invalid, FfiReaderChapter, FfiReaderContent, FfiReadingTarget};
use crate::{library::allowed_resource, now_epoch_ms, CoreFfiError, RavenCoreEngine};
use raven_db::DownloadItemRow;
use raven_download::{
    sha256_hex, DownloadMediaKind, DownloadTaskSpec, FileUnitRequest, StorageLocation,
};
use raven_plugin_host::{SiteDescriptor, WitMediaKind};
use std::{collections::HashSet, sync::Arc};
use url::Url;

mod offline;
pub(crate) const PREFIX: &str = "novel-v2-";
const MAX_DOWNLOAD_CHAPTERS: usize = 2048;

#[derive(uniffi::Record)]
pub struct FfiNovelOffer {
    pub id: String,
    pub revision: String,
    pub chapter_count: u32,
}

struct Book {
    site: String,
    work: String,
    title: String,
    url: String,
    units: Vec<FileUnitRequest>,
}

fn job_id(site: &str, work: &str) -> String {
    format!("{PREFIX}{}", sha256_hex(&format!("{site}\0{work}")))
}

fn filename(id: &str) -> Option<String> {
    (!id.is_empty()
        && id.len() <= 128
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b"._-".contains(&b)))
    .then(|| format!("ch_{id}.json"))
}

fn safe_label(s: &str) -> bool {
    !s.trim().is_empty() && s.len() <= 512 && !s.chars().any(char::is_control)
}

fn valid_page(site: &SiteDescriptor, raw: &str) -> bool {
    Url::parse(raw).is_ok_and(|url| allowed_resource(site, &url, false))
}

pub(crate) fn owned(row: &DownloadItemRow) -> bool {
    row.kind == "NOVEL"
        && row.storage_location == "PRIVATE"
        && (1..=MAX_DOWNLOAD_CHAPTERS as i64).contains(&row.total_units)
        && row.quality.as_ref().is_some_and(|q| q.len() == 64)
        && row.id == job_id(&row.site_id, &row.media_id)
}

impl Book {
    fn chapters(&self) -> Vec<FfiReaderChapter> {
        self.units
            .iter()
            .map(|u| FfiReaderChapter {
                id: format!("{}:{}", self.work, u.key),
                title: u.label.clone(),
            })
            .collect()
    }

    fn selected(
        &self,
        engine: &RavenCoreEngine,
        requested: Option<&str>,
    ) -> Result<usize, CoreFfiError> {
        let locate = |id: &str| {
            self.units
                .iter()
                .position(|u| format!("{}:{}", self.work, u.key) == id)
        };
        match requested {
            Some(id) => locate(id)
                .or_else(|| self.units.iter().position(|unit| unit.key == id))
                .ok_or_else(|| invalid("章节已不在目录中")),
            None => Ok(engine
                .db
                .reading_position(&self.site, &self.work, "NOVEL", None)?
                .and_then(|s| locate(&s.media_id))
                .unwrap_or(0)),
        }
    }

    fn target(&self, index: usize, pages: u32, live: bool) -> FfiReadingTarget {
        let unit = &self.units[index];
        FfiReadingTarget {
            site_id: self.site.clone(),
            work_id: self.work.clone(),
            title: self.title.clone(),
            kind: "NOVEL".into(),
            chapter: Some(FfiReaderChapter {
                id: format!("{}:{}", self.work, unit.key),
                title: unit.label.clone(),
            }),
            public_work_url: live.then(|| self.url.clone()),
            total_pages: pages,
            available_pages: pages,
        }
    }

    fn offer(&self) -> Option<FfiNovelOffer> {
        if self.units.len() > MAX_DOWNLOAD_CHAPTERS {
            return None;
        }
        // Reserve the pretty-printed manifest fields, two digests and byte count per
        // unit. Labels contain no controls, so JSON escaping can at most double them.
        let mut budget =
            1024 + 2 * (self.site.len() + self.work.len() + self.title.len() + self.url.len());
        let mut names = HashSet::new();
        for unit in &self.units {
            if unit.file_name.is_empty() || !names.insert(unit.file_name.to_ascii_lowercase()) {
                return None;
            }
            budget += 512 + unit.key.len() + unit.file_name.len() + 2 * unit.label.len();
        }
        if budget > raven_download::MAX_OFFLINE_FILE_MANIFEST_BYTES as usize {
            return None;
        }
        let revision = revision(
            self.units
                .iter()
                .map(|u| (u.key.as_str(), u.label.as_str(), sha256_hex(&u.url))),
        );
        Some(FfiNovelOffer {
            id: job_id(&self.site, &self.work),
            revision,
            chapter_count: self.units.len() as u32,
        })
    }

    fn spec(&self, offer: FfiNovelOffer) -> DownloadTaskSpec {
        DownloadTaskSpec {
            download_id: offer.id,
            site_id: self.site.clone(),
            media_id: self.work.clone(),
            title: self.title.clone(),
            url: self.url.clone(),
            cover_url: String::new(),
            kind: DownloadMediaKind::Novel,
            quality: Some(offer.revision),
            total_units: self.units.len(),
            total_bytes: None,
            group_name: String::new(),
            selected_pages: vec![],
            priority: 0,
            storage_location: StorageLocation::Private,
            pinned_keep: false,
            is_site_download: Some(true),
            tags: vec![],
        }
    }
}

// Chapter order, titles and public link identities are frozen for the lifetime of a job.
fn revision<'a>(rows: impl Iterator<Item = (&'a str, &'a str, String)>) -> String {
    sha256_hex(
        &rows
            .map(|(id, label, url)| format!("{id}\0{label}\0{url}\0"))
            .collect::<String>(),
    )
}

struct Body {
    text: Vec<String>,
    images: Vec<String>,
}

impl RavenCoreEngine {
    async fn novel_book(&self, site: &str, work: &str, url: &str) -> Result<Book, CoreFfiError> {
        self.require_browse_site(site)?;
        self.check_reader(site, work, work)?;
        let descriptor = self.plugin_host.descriptor(site)?;
        if !descriptor.capabilities.novel || !valid_page(&descriptor, url) || !safe_label(work) {
            return Err(invalid("小说地址或来源不可用"));
        }
        let host = Arc::clone(&self.plugin_host);
        let (id, link) = (site.to_owned(), url.to_owned());
        let mut detail =
            tokio::task::spawn_blocking(move || host.call_load_novel_detail(&id, &link))
                .await
                .map_err(|_| invalid("目录加载已中断"))??
                .map_err(|_| invalid("暂时无法读取小说目录"))?;
        self.require_browse_site(site)?;
        let item = detail.item;
        if item.site_id != site
            || item.id != work
            || !matches!(item.kind, WitMediaKind::Novel)
            || !valid_page(&descriptor, &item.url)
            || !safe_label(&item.title)
        {
            return Err(invalid("小说详情与请求不一致"));
        }
        let mut units = Vec::new();
        let mut keys = HashSet::new();
        for volume in &mut detail.volumes {
            volume.chapters.sort_by_key(|c| c.order);
            for c in volume.chapters.drain(..) {
                if !safe_label(&c.id)
                    || !keys.insert(c.id.clone())
                    || !valid_page(&descriptor, &c.url)
                    || !safe_label(&c.title)
                {
                    return Err(invalid("小说目录存在重复或无效章节"));
                }
                // A chapter can be read online even when it has no portable file name.
                let name = filename(&c.id).unwrap_or_default();
                units.push(FileUnitRequest {
                    key: c.id,
                    label: c.title,
                    file_name: name,
                    url: c.url,
                    referer: None,
                    expected_bytes: None,
                });
            }
        }
        if units.is_empty() {
            return Err(invalid("暂无可读章节"));
        }
        let book = Book {
            site: item.site_id,
            work: item.id,
            title: item.title,
            url: item.url,
            units,
        };
        self.check_novel(&book)?;
        Ok(book)
    }

    fn check_novel(&self, book: &Book) -> Result<(), CoreFfiError> {
        if !self.db.reader_chapters_visible(
            &book.site,
            &book.work,
            book.units
                .iter()
                .map(|u| format!("{}:{}", book.work, u.key)),
        )? {
            return Err(invalid("作品或章节已隐藏"));
        }
        Ok(())
    }

    async fn novel_body(&self, book: &Book, index: usize) -> Result<Body, CoreFfiError> {
        let unit = &book.units[index];
        let target = book.target(index, 1, true);
        self.require_browse_site(&book.site)?;
        self.check_reader(&book.site, &book.work, target.chapter_id())?;
        let host = Arc::clone(&self.plugin_host);
        let (id, url) = (book.site.clone(), unit.url.clone());
        let mut body = tokio::task::spawn_blocking(move || host.call_load_novel_chapter(&id, &url))
            .await
            .map_err(|_| invalid("章节加载已中断"))??
            .map_err(|_| invalid("章节加载失败，请检查访问权限后重试"))?;
        self.require_browse_site(&book.site)?;
        self.check_reader(&book.site, &book.work, target.chapter_id())?;
        body.paragraphs.retain(|p| !p.trim().is_empty());
        let site = self.plugin_host.descriptor(&book.site)?;
        if body.chapter_id != unit.key
            || (body.paragraphs.is_empty() && body.image_urls.is_empty())
            || body.paragraphs.len() > 50_000
            || body.paragraphs.iter().map(String::len).sum::<usize>() > 4 * 1024 * 1024
            || body.image_urls.len() > 128
            || body
                .image_urls
                .iter()
                .any(|s| !Url::parse(s).is_ok_and(|u| allowed_resource(&site, &u, true)))
        {
            return Err(invalid("小说正文为空、超限或章节不匹配"));
        }
        Ok(Body {
            text: body.paragraphs,
            images: body.image_urls,
        })
    }

    pub(super) async fn live_novel(
        &self,
        site: &str,
        work: &str,
        url: &str,
        chapter: Option<&str>,
    ) -> Result<FfiReaderContent, CoreFfiError> {
        let book = self.novel_book(site, work, url).await?;
        let index = book.selected(self, chapter)?;
        let body = self.novel_body(&book, index).await?;
        self.check_novel(&book)?;
        let target = book.target(index, (body.text.len() + body.images.len()) as u32, true);
        let mut content = self.reader_content(target, book.chapters(), body.images)?;
        content.paragraphs = body.text;
        if self.downloads.get().is_some() {
            content.novel_offer = book.offer();
        }
        Ok(content)
    }
}

#[uniffi::export(async_runtime = "tokio")]
impl RavenCoreEngine {
    pub async fn enqueue_novel(
        &self,
        target: FfiReadingTarget,
        offer: FfiNovelOffer,
    ) -> Result<(), CoreFfiError> {
        target.validate()?;
        let url = target
            .public_work_url
            .as_deref()
            .ok_or_else(|| invalid("缺少作品地址"))?;
        let book = self
            .novel_book(&target.site_id, &target.work_id, url)
            .await?;
        let actual = book
            .offer()
            .ok_or_else(|| invalid("当前目录不支持整本下载"))?;
        if target.kind != "NOVEL"
            || actual.id != offer.id
            || actual.chapter_count != offer.chapter_count
            || actual.revision != offer.revision
        {
            return Err(invalid("目录已变化，请重新打开作品"));
        }
        self.coordinator()?
            .enqueue(book.spec(actual), now_epoch_ms())
            .await
            .map_err(|_| invalid("无法加入小说下载队列"))?;
        Ok(())
    }
}
