//! Shared by the default Android wire protocol and the multiplatform SQLite catalog.
//! Callers filter invisible rows first. Results are positions in that visible input.
#[cfg(feature = "database-gate")]
pub mod upgrade_gate;

use std::cmp::Reverse;
use std::collections::HashMap;

pub const DAY: i64 = 86_400_000;
pub const SMART_SHELF_LIMIT: usize = 500;

/// Only recorder markers with a nonempty decimal track index identify track-relative progress.
pub fn is_audio_track(quality: Option<&str>) -> bool {
    quality
        .and_then(|q| q.strip_prefix("track:"))
        .is_some_and(|index| !index.is_empty() && index.bytes().all(|b| b.is_ascii_digit()))
}

pub fn watch_done(position: i64, duration: i64, complete: bool, audio: bool) -> bool {
    let end = if duration <= 40_000 {
        duration
    } else {
        duration - 20_000
    };
    complete || (!audio && end > 0 && position >= end)
}

pub fn reading_done(page: i64, total: i64, complete: bool) -> bool {
    complete || total > 0 && page >= total
}

#[derive(Default)]
pub struct Activity {
    pub added: i64,
    pub updated: i64,
    pub offline: bool,
    pub started: bool,
    pub completed: bool,
}

pub struct Rule<'a> {
    pub name: &'a str,
    pub now: i64,
    pub offline_only: bool,
    pub completion: &'a str,
    pub days: i32,
}

impl Rule<'_> {
    /// Site/kind visibility and tag decoding belong to the input adapter.
    pub fn accepts(&self, a: &Activity, tags_match: impl FnOnce() -> bool) -> Option<bool> {
        Some(match self.name {
            "UNFINISHED" => a.started && !a.completed,
            "OFFLINE_UNSEEN" => a.offline && !a.started,
            "RECENT" => a.added > 0 && self.now.wrapping_sub(a.added) <= 30 * DAY,
            "" => {
                (!self.offline_only || a.offline)
                    && (self.completion != "COMPLETED" || a.completed)
                    && (self.completion != "UNFINISHED" || !a.completed)
                    && (self.days == 0
                        || a.updated > 0
                            && a.updated >= self.now.wrapping_sub(i64::from(self.days) * DAY))
                    && tags_match()
            }
            _ => return None,
        })
    }

    pub fn rank(&self, a: &Activity) -> i64 {
        if self.name == "RECENT" {
            a.added
        } else {
            a.updated
        }
    }
}

/// Preserve original catalog order for equal timestamps, even across the display cutoff.
#[derive(Default)]
pub struct Matches(Vec<(Reverse<i64>, usize)>);

impl Matches {
    pub fn add(&mut self, index: usize, rank: i64) {
        self.0.push((Reverse(rank), index));
    }
    pub fn finish(mut self, limit: usize) -> (usize, impl Iterator<Item = usize>) {
        let total = self.0.len();
        if limit == 0 {
            self.0.clear();
        } else {
            if limit < total {
                self.0.select_nth_unstable(limit);
                self.0.truncate(limit);
            }
            self.0.sort_unstable();
        }
        (total, self.0.into_iter().map(|(_, i)| i))
    }
}

pub fn work_id<'a>(series: Option<&'a str>, media: &'a str, kind: &str) -> &'a str {
    if let Some(id) = series.filter(|id| !id.trim().is_empty()) {
        return id;
    }
    if kind.eq_ignore_ascii_case("SERIAL_COMIC") {
        if let Some((id, _)) = media
            .split_once(':')
            .filter(|(id, _)| !id.trim().is_empty())
        {
            return id;
        }
    }
    media
}

pub struct Chapter<'a> {
    pub site: &'a str,
    pub work: &'a str,
    pub media: &'a str,
    pub updated: i64,
    pub implicit_series: bool,
    pub has_title: bool,
    pub has_url: bool,
    pub has_fallback_title: bool,
    pub has_cover: bool,
}

pub fn newer(updated: i64, media: &str, previous: i64, previous_media: &str) -> bool {
    updated > previous
        || updated == previous
            && media
                .encode_utf16()
                .cmp(previous_media.encode_utf16())
                .is_gt()
}

#[derive(Clone, Copy)]
pub struct Work<'a> {
    pub latest: usize,
    media: &'a str,
    updated: i64,
    pub set_series: bool,
    // Explicit or inherited series metadata precedes chapter-derived metadata.
    pub title: Option<usize>,
    pub url: Option<usize>,
    fallback_title: Option<usize>,
    fallback_url: Option<usize>,
    pub cover: usize,
    has_cover: bool,
}

impl Work<'_> {
    fn merge(&mut self, mut other: Self) {
        if newer(other.updated, other.media, self.updated, self.media) {
            std::mem::swap(self, &mut other);
        }
        self.set_series = true;
        self.title = self
            .title
            .or(other.title)
            .or(self.fallback_title)
            .or(other.fallback_title);
        self.url = self
            .url
            .or(other.url)
            .or(self.fallback_url)
            .or(other.fallback_url);
        if !self.has_cover {
            self.cover = other.cover;
            self.has_cover = other.has_cover;
        }
    }
}

#[derive(Default)]
pub struct History<'a> {
    positions: HashMap<(&'a str, &'a str), usize>,
    works: Vec<Work<'a>>,
}

impl<'a> History<'a> {
    pub fn push(&mut self, index: usize, c: Chapter<'a>) {
        let row = Work {
            latest: index,
            media: c.media,
            updated: c.updated,
            set_series: c.implicit_series && c.work != c.media,
            title: c.has_title.then_some(index),
            url: c.has_url.then_some(index),
            fallback_title: c.has_fallback_title.then_some(index),
            fallback_url: (c.media == c.work).then_some(index),
            cover: index,
            has_cover: c.has_cover,
        };
        let pos = *self
            .positions
            .entry((c.site, c.work))
            .or_insert(self.works.len());
        if pos == self.works.len() {
            self.works.push(row);
        } else {
            self.works[pos].merge(row);
        }
    }

    pub fn finish(mut self) -> Vec<Work<'a>> {
        self.works.sort_by_key(|entry| Reverse(entry.updated));
        self.works
    }
}
