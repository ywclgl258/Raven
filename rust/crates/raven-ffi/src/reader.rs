mod image;
pub(crate) mod novel;

use crate::{map_plugin_error, now_epoch_ms, CoreFfiError, RavenCoreEngine};
use raven_db::ReadingProgressRow;
use std::sync::Arc;

#[derive(Clone, uniffi::Record)]
pub struct FfiReaderChapter {
    pub id: String,
    pub title: String,
}

#[derive(Clone, uniffi::Record)]
pub struct FfiReadingTarget {
    pub site_id: String,
    pub work_id: String,
    pub title: String,
    pub kind: String,
    pub chapter: Option<FfiReaderChapter>,
    /// Only the public work page. Never a chapter, signed image, or document URI.
    pub public_work_url: Option<String>,
    pub total_pages: u32,
    pub available_pages: u32,
}

#[derive(uniffi::Record)]
pub struct FfiReaderContent {
    pub target: FfiReadingTarget,
    pub chapters: Vec<FfiReaderChapter>,
    pub page_urls: Vec<String>,
    pub paragraphs: Vec<String>,
    pub novel_offer: Option<novel::FfiNovelOffer>,
    pub resume_index: u32,
}

fn invalid(detail: &str) -> CoreFfiError {
    CoreFfiError::InvalidInput {
        detail: detail.into(),
    }
}

impl FfiReadingTarget {
    fn chapter_id(&self) -> &str {
        self.chapter.as_ref().map_or(&self.work_id, |ch| &ch.id)
    }

    fn validate(&self) -> Result<(), CoreFfiError> {
        if self.site_id.trim().is_empty()
            || self.work_id.trim().is_empty()
            || self.chapter_id().trim().is_empty()
            || self.available_pages == 0
            || self.total_pages < self.available_pages
            || !matches!(
                self.kind.as_str(),
                "PHOTO" | "COMIC" | "SERIAL_COMIC" | "NOVEL"
            )
            || (self.kind == "NOVEL"
                && !self
                    .chapter_id()
                    .strip_prefix(&self.work_id)
                    .and_then(|id| id.strip_prefix(':'))
                    .is_some_and(|id| !id.is_empty()))
        {
            return Err(invalid("阅读目标或页数无效"));
        }
        Ok(())
    }
}

#[derive(uniffi::Record)]
pub struct FfiOfflineComicChapter {
    pub content: FfiReaderContent,
    pub book: Arc<crate::library::FfiLocalBook>,
}

impl RavenCoreEngine {
    fn check_reader(&self, site: &str, work: &str, chapter: &str) -> Result<(), CoreFfiError> {
        if !self.db.reader_visible(site, work, chapter)? {
            return Err(invalid("作品或章节已隐藏"));
        }
        Ok(())
    }

    fn reader_content(
        &self,
        target: FfiReadingTarget,
        chapters: Vec<FfiReaderChapter>,
        page_urls: Vec<String>,
    ) -> Result<FfiReaderContent, CoreFfiError> {
        target.validate()?;
        let saved = self.db.reading_position(
            &target.site_id,
            &target.work_id,
            &target.kind,
            Some(target.chapter_id()),
        )?;
        self.check_reader(&target.site_id, &target.work_id, target.chapter_id())?;
        let prefix = format!("{}:", target.work_id);
        if !chapters.is_empty()
            && !self.db.reader_chapters_visible(
                &target.site_id,
                &target.work_id,
                chapters.iter().flat_map(|chapter| {
                    let leaf = chapter.id.strip_prefix(&prefix).unwrap_or(&chapter.id);
                    [leaf.to_string(), format!("{prefix}{leaf}")]
                }),
            )?
        {
            return Err(invalid("作品或章节已隐藏"));
        }
        let resume_index = saved.map_or(0, |r| {
            r.current_page.clamp(1, i64::from(target.available_pages)) as u32 - 1
        });
        Ok(FfiReaderContent {
            target,
            chapters,
            page_urls,
            resume_index,
            paragraphs: Vec::new(),
            novel_offer: None,
        })
    }
}

#[uniffi::export]
impl RavenCoreEngine {
    pub fn open_offline_comic_chapter(
        &self,
        site: String,
        series: String,
        title: String,
        chapter: Option<String>,
    ) -> Result<FfiOfflineComicChapter, CoreFfiError> {
        let entries = self.db.downloaded_chapters(&site, &series)?;
        let prefix = format!("{series}:");
        let selected = match chapter {
            Some(value) => {
                let leaf = value.strip_prefix(&prefix).unwrap_or(&value);
                if leaf.trim().is_empty() || leaf.contains(':') {
                    return Err(invalid("离线章节标识不可用"));
                }
                let id = format!("{prefix}{leaf}");
                entries.iter().find(|(_, media, _)| *media == id)
            }
            None => {
                let last = self
                    .db
                    .reading_position(&site, &series, "SERIAL_COMIC", None)?;
                last.and_then(|row| entries.iter().find(|(_, media, _)| *media == row.media_id))
                    .or_else(|| entries.first())
            }
        }
        .ok_or_else(|| invalid("此章节没有可用的离线文件"))?;
        let opened = self.open_download(selected.0.clone())?;
        if opened.site_id != site
            || opened.media_id != selected.1
            || !matches!(opened.kind.as_str(), "COMIC" | "SERIAL_COMIC")
        {
            return Err(invalid("离线章节已变化"));
        }
        let book = opened.book.ok_or_else(|| invalid("离线章节文件不可读"))?;
        if self.db.downloaded_chapters(&site, &series)? != entries {
            return Err(invalid("离线目录已变化，请重新打开"));
        }
        let active = FfiReaderChapter {
            id: selected.1.clone(),
            title: selected.2.clone(),
        };
        let chapters = entries
            .into_iter()
            .map(|(_, id, title)| FfiReaderChapter { id, title })
            .collect();
        let target = FfiReadingTarget {
            site_id: site,
            work_id: series,
            title,
            kind: "SERIAL_COMIC".into(),
            chapter: Some(active),
            public_work_url: None,
            total_pages: book.page_count(),
            available_pages: book.page_count(),
        };
        let content = self.reader_content(target, chapters, Vec::new())?;
        Ok(FfiOfflineComicChapter { content, book })
    }

    pub fn local_reader(
        &self,
        site_id: String,
        work_id: String,
        title: String,
        kind: String,
        page_count: u32,
    ) -> Result<FfiReaderContent, CoreFfiError> {
        self.reader_content(
            FfiReadingTarget {
                site_id,
                work_id,
                title,
                kind,
                chapter: None,
                public_work_url: None,
                total_pages: page_count,
                available_pages: page_count,
            },
            vec![],
            vec![],
        )
    }

    pub fn save_reader_progress(
        &self,
        target: FfiReadingTarget,
        page_index: u32,
    ) -> Result<bool, CoreFfiError> {
        target.validate()?;
        if page_index >= target.available_pages {
            return Err(invalid("阅读页码越界"));
        }
        if let Some(raw) = &target.public_work_url {
            let site = self.plugin_host.descriptor(&target.site_id)?;
            let supported = if target.kind == "NOVEL" {
                site.capabilities.novel
            } else {
                site.capabilities.gallery
            };
            if !supported
                || !url::Url::parse(raw)
                    .is_ok_and(|url| crate::library::allowed_resource(&site, &url, false))
            {
                return Err(invalid("作品公开页不可用"));
            }
        }
        if target.kind == "NOVEL" && target.public_work_url.is_none() {
            self.check_offline_chapter(&target)?;
        }
        if target.kind == "SERIAL_COMIC"
            && target.public_work_url.is_none()
            && target.chapter.is_some()
        {
            let entries = self
                .db
                .downloaded_chapters(&target.site_id, &target.work_id)?;
            if !entries.iter().any(|(_, id, _)| id == target.chapter_id()) {
                return Ok(false);
            }
        }
        let chapter = target.chapter.as_ref();
        Ok(self.db.save_reader_position(ReadingProgressRow {
            site_id: target.site_id.clone(),
            media_id: target.chapter_id().into(),
            title: chapter.map_or(&target.title, |c| &c.title).clone(),
            kind: target.kind,
            current_page: i64::from(page_index) + 1,
            total_pages: i64::from(target.total_pages),
            scroll_offset_px: 0,
            completed: false,
            updated_at: now_epoch_ms(),
            series_id: chapter.map(|_| target.work_id),
            series_title: chapter.map(|_| target.title),
            series_url: chapter.and(target.public_work_url.clone()),
            url: if chapter.is_none() {
                target.public_work_url.unwrap_or_default()
            } else {
                String::new()
            },
            cover_url: String::new(),
        })?)
    }
}

#[uniffi::export(async_runtime = "tokio")]
impl RavenCoreEngine {
    pub async fn open_live_reader(
        &self,
        site_id: String,
        work_id: String,
        mut title: String,
        kind: String,
        url: String,
        chapter_id: Option<String>,
    ) -> Result<FfiReaderContent, CoreFfiError> {
        if kind == "NOVEL" {
            return self
                .live_novel(&site_id, &work_id, &url, chapter_id.as_deref())
                .await;
        }
        self.require_browse_site(&site_id)?;
        self.check_reader(&site_id, &work_id, &work_id)?;
        let descriptor = self.plugin_host.descriptor(&site_id)?;
        if !descriptor.capabilities.gallery
            || !matches!(kind.as_str(), "PHOTO" | "COMIC" | "SERIAL_COMIC")
        {
            return Err(invalid("此作品暂不支持图集阅读"));
        }
        let public_work_url = url::Url::parse(&url)
            .ok()
            .filter(|u| crate::library::allowed_resource(&descriptor, u, false))
            .map(String::from);
        let mut chapters = Vec::new();
        let (chapter, detail_url) = if descriptor.capabilities.series && kind == "SERIAL_COMIC" {
            let host = Arc::clone(&self.plugin_host);
            let id = site_id.clone();
            let mut series = tokio::task::spawn_blocking(move || host.call_load_series(&id, &url))
                .await
                .map_err(|_| invalid("章节目录加载失败"))??
                .map_err(map_plugin_error)?;
            self.require_browse_site(&site_id)?;
            if !series.item.title.trim().is_empty() {
                title = series.item.title;
            }
            series.chapters.sort_by_key(|c| c.order);
            let mut seen = std::collections::HashSet::new();
            series.chapters.retain(|c| {
                !c.id.trim().is_empty() && !c.url.trim().is_empty() && seen.insert(c.id.clone())
            });
            let saved = self.db.reading_position(&site_id, &work_id, &kind, None)?;
            let selected = if let Some(id) = chapter_id {
                series
                    .chapters
                    .iter()
                    .find(|c| c.id == id)
                    .ok_or_else(|| invalid("章节已不在目录中"))?
            } else {
                saved
                    .and_then(|s| series.chapters.iter().find(|c| c.id == s.media_id))
                    .or_else(|| series.chapters.first())
                    .ok_or_else(|| invalid("暂无可读章节"))?
            };
            self.check_reader(&site_id, &work_id, &selected.id)?;
            self.check_reader(&site_id, &work_id, &format!("{work_id}:{}", selected.id))?;
            let chapter = FfiReaderChapter {
                id: selected.id.clone(),
                title: selected.title.clone(),
            };
            let detail_url = selected.url.clone();
            chapters = series
                .chapters
                .into_iter()
                .map(|c| FfiReaderChapter {
                    id: c.id,
                    title: c.title,
                })
                .collect();
            (Some(chapter), detail_url)
        } else {
            if chapter_id.as_ref().is_some_and(|id| id != &work_id) {
                return Err(invalid("作品不包含此章节"));
            }
            (None, url)
        };
        let detail = self
            .plugin_load_gallery_detail(site_id.clone(), detail_url)
            .await?;
        if chapter.is_none() && !detail.item.title.trim().is_empty() {
            title = detail.item.title;
        }
        if detail.pages.is_empty() || detail.pages.iter().any(|p| p.page_url.trim().is_empty()) {
            return Err(invalid("图集未返回有效正文页"));
        }
        let available_pages = detail.pages.len() as u32;
        let target = FfiReadingTarget {
            site_id,
            work_id,
            title,
            kind,
            chapter,
            public_work_url,
            total_pages: detail.total_pages.max(available_pages),
            available_pages,
        };
        self.reader_content(
            target,
            chapters,
            detail.pages.into_iter().map(|p| p.page_url).collect(),
        )
    }
}
