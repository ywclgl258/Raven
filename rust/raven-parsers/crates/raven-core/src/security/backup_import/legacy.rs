//! Legacy R34VBK01 site buckets and personal library. Emit one Raven row at a time. Android
//! supplies catalog facts, including retired and local site identities.
use super::{each, record_work, trim, valid_id, HashMap, HashSet, RawValue, MAX_HISTORY};
use crate::{put_int, wire::Reader};
use serde::Deserialize;
use serde_json::{json, Value};
mod personal;

pub(super) struct Site<'a> {
    base: &'a str,
    primary: &'a str,
    gallery: &'a str,
    favorite: &'a str,
}

impl Site<'_> {
    fn resolve(&self, site: &str, url: &str, id: &str) -> String {
        let path = trim(url);
        if site == "local" && path.is_empty() && !trim(id).is_empty() {
            format!("r34local://{id}")
        } else if site != "local" && path.starts_with('/') {
            format!("{}{path}", self.base)
        } else {
            path.to_owned()
        }
    }

    fn media_kind(&self, raw: &str) -> &str {
        if raw.eq_ignore_ascii_case("gallery") {
            self.gallery
        } else if raw.eq_ignore_ascii_case("video") {
            "VIDEO"
        } else {
            self.primary
        }
    }
}

fn language(raw: &str) -> Option<&str> {
    match raw {
        "ALL" | "CHINESE" | "JAPANESE" => Some(raw),
        "CHINESE_JAPANESE" | "CHINESE_AND_JAPANESE" => Some("CHINESE_AND_JAPANESE"),
        _ => None,
    }
}

pub(super) fn sites<'a>(r: &mut Reader<'a>) -> Option<HashMap<&'a str, Site<'a>>> {
    let mut sites = HashMap::new();
    for _ in 0..r.count()? {
        sites.insert(
            r.text()?,
            Site {
                base: r.text()?,
                primary: r.text()?,
                gallery: r.text()?,
                favorite: r.text()?,
            },
        );
    }
    Some(sites)
}

#[derive(Deserialize)]
struct Legacy<'a> {
    schema: Option<i32>,
    at: Option<i64>,
    #[serde(borrow)]
    sites: Option<&'a RawValue>,
    #[serde(borrow)]
    personal: Option<&'a RawValue>,
    settings: Option<HashMap<String, String>>,
}

type Object<'a> = HashMap<String, &'a RawValue>;

fn field<'a, T: Deserialize<'a>>(obj: &Object<'a>, key: &str, default: T) -> Option<T> {
    match obj.get(key) {
        Some(raw) if raw.get() != "null" => serde_json::from_str(raw.get()).ok(),
        _ => Some(default),
    }
}

struct Bucket<'a> {
    id: String,
    fields: Object<'a>,
}

impl Bucket<'_> {
    fn row(
        &self,
        info: &Site<'_>,
        source: &str,
        raw: &RawValue,
        at: i64,
        index: usize,
    ) -> Option<Value> {
        let site = self.id.as_str();
        if matches!(source, "blocked" | "searches") {
            let text: String = serde_json::from_str(raw.get()).ok()?;
            return Some(if source == "blocked" {
                json!({"siteId":site, "term":text})
            } else {
                json!({"siteId":site, "query":text, "searchedAt":(at-index as i64).max(0)})
            });
        }
        let row: Object<'_> = serde_json::from_str(raw.get()).ok()?;
        let video;
        let entry = if source == "readings" {
            video = serde_json::from_str(row.get("entry")?.get()).ok()?;
            &video
        } else {
            &row
        };
        let string = |key| field(entry, key, String::new());
        let number = |key| field(&row, key, 0i64);
        let owner = trim(&string("site")?).to_lowercase();
        if !owner.is_empty() && owner != site {
            return None;
        }
        let timestamp = number("at")?;
        if source == "subscriptions" {
            let slug = string("slug")?;
            let label = string("label")?;
            let url = info.resolve(site, &string("url")?, "");
            return Some(
                json!({"siteId":site,"slug":slug,"label":if trim(&label).is_empty(){ &slug } else { &label },
                "url":url, "sortOrder":index, "createdAt":timestamp}),
            );
        }
        let title = string("title")?;
        let cover = string("thumb")?;
        let id = string(if source == "favorites" { "t" } else { "id" })?;
        if !valid_id(&id) {
            return None;
        }
        let url = info.resolve(
            site,
            &string(if source == "readings" { "url" } else { "path" })?,
            &id,
        );
        match source {
            "favorites" => {
                let raw_kind = field(entry, "k", String::from("video"))?;
                let kind = match raw_kind.as_str() {
                    "video" => "VIDEO",
                    "gallery" => info.favorite,
                    "character" => "CHARACTER",
                    "model" => "AUTHOR",
                    "tag" => "TAG",
                    _ => return None,
                };
                let subtitle = string("sub")?;
                let mut extra = json!({"legacyKind":raw_kind});
                if !trim(&subtitle).is_empty() {
                    extra["subtitle"] = Value::String(subtitle);
                }
                Some(
                    json!({"siteId":site,"targetId":id,"kind":kind,"title":title,"url":url,
                    "coverUrl":cover,"addedAt":timestamp,"extra":extra}),
                )
            }
            "watches" => {
                let pos = number("pos")?;
                let dur = number("dur")?;
                if pos < 0 || dur < 0 {
                    return None;
                }
                let ended: Option<bool> = field(&row, "ended", None)?;
                let complete = ended == Some(true)
                    || pos > 0
                        && match dur {
                            0 => false,
                            1..=40 => ended.is_none() && pos >= dur,
                            _ => pos >= dur - 20,
                        };
                let quality = string("q")?;
                Some(
                    json!({"siteId":site,"mediaId":id,"title":title,"url":url,"coverUrl":cover,
                    "positionMs":pos.checked_mul(1000)?, "durationMs":dur.checked_mul(1000)?,
                    "updatedAt":timestamp, "completed":complete, "quality":(!trim(&quality).is_empty()).then_some(quality)}),
                )
            }
            "readings" => {
                let raw_kind = field(entry, "mediaKind", String::from("VIDEO"))?;
                let kind = info.media_kind(&raw_kind);
                let page = field(&row, "page", 1i32)?;
                let pages = field(&row, "pages", 1i32)?;
                let offset = field(&row, "offset", 0i32)?;
                if !(1..=100_000).contains(&page)
                    || (pages != 0 && pages < page)
                    || !(-10_000_000..=10_000_000).contains(&offset)
                    || timestamp < 0
                {
                    return None;
                }
                Some(
                    json!({"siteId":site,"mediaId":id,"title":title,"url":url,"coverUrl":cover,
                    "currentPage":page, "totalPages":pages, "kind":kind, "scrollOffsetPx":offset,
                    "updatedAt":timestamp, "completed":pages>0 && page>=pages}),
                )
            }
            _ => None,
        }
    }
}

fn setting(key: &str) -> Option<&str> {
    Some(match key {
        "translate_tags" | "auto_fullscreen" | "auto_download" | "reduce_transparency" => key,
        "auto_update" => "auto_update_check",
        "download_unmetered" => "download_unmetered_only",
        "stream_cache" => "stream_cache_enabled",
        "seek_cache" => "seek_cache_enabled",
        "quality" => "preferred_quality",
        "native_speed" => "default_playback_speed",
        "cross_search_sites" => "cross_search_site_ids",
        _ => return None,
    })
}

// Stop buffering when a mapped payload no longer fits the preview frame. Continue
// validating every source row, including rows after the size limit was reached.
struct Payload {
    bytes: Vec<u8>,
    oversized: bool,
    limit: usize,
}

impl std::io::Write for Payload {
    fn write(&mut self, buf: &[u8]) -> std::io::Result<usize> {
        self.oversized |= self.bytes.len() + buf.len() > self.limit + 12;
        if !self.oversized {
            self.bytes.extend_from_slice(buf);
        }
        Ok(buf.len())
    }

    fn flush(&mut self) -> std::io::Result<()> {
        Ok(())
    }
}

impl Drop for Payload {
    fn drop(&mut self) {
        crate::security::zeroize_bytes(&mut self.bytes);
    }
}

impl Payload {
    fn array(&mut self, key: &str, emit: impl FnOnce(&mut Self) -> Option<()>) -> Option<()> {
        use std::io::Write;
        write!(self, ",\"{key}\":[").ok()?;
        emit(self)?;
        self.write_all(b"]").ok()
    }

    fn row(&mut self, value: &impl serde::Serialize) -> Option<()> {
        use std::io::Write;
        if self.oversized {
            return Some(());
        }
        if self.bytes.last() != Some(&b'[') {
            self.write_all(b",").ok()?;
        }
        serde_json::to_writer(self, value).ok()
    }

    fn finish(mut self, plain: &[u8]) -> Vec<u8> {
        if self.oversized || self.bytes.len() >= self.limit + 12 {
            return super::frame(super::FORMAT_LEGACY_R34V, plain);
        }
        let mut out = std::mem::take(&mut self.bytes);
        out.push(b'}');
        let size = out.len() - 12;
        out[..4].copy_from_slice(&1i32.to_be_bytes());
        out[4..8].copy_from_slice(&super::FORMAT_LEGACY_R34V.to_be_bytes());
        out[8..12].copy_from_slice(&(size as i32).to_be_bytes());
        // Empty personal field marks a complete Raven payload. Raw fallback has no suffix.
        put_int(&mut out, 0);
        out
    }
}

pub(super) fn convert(
    plain: &[u8],
    catalog: &HashMap<&str, Site<'_>>,
    limit: usize,
) -> Option<Vec<u8>> {
    let input: Legacy<'_> = serde_json::from_slice(plain).ok()?;
    let at = input.at.unwrap_or_default();
    if input.schema.unwrap_or(1) != 1 || at < 0 {
        return None;
    }
    let mut settings = std::collections::BTreeMap::new();
    for (key, value) in input.settings.unwrap_or_default() {
        if !super::valid_setting_value(&key, &value) {
            return None;
        }
        settings.insert(setting(&key)?.to_owned(), value);
    }
    let mut buckets = Vec::new();
    let mut languages = std::collections::BTreeMap::new();
    let mut seen = HashSet::new();
    if let Some(sites) = input.sites {
        each(sites, |_, item| {
            let fields: Object<'_> = serde_json::from_str(item.get()).ok()?;
            let id = trim(&field(&fields, "site", String::new())?).to_lowercase();
            if id.is_empty() || !seen.insert(id.clone()) {
                return None;
            }
            let raw = field(&fields, "language", String::from("ALL"))?;
            let lang = language(&raw)?;
            if lang != "ALL" {
                languages.insert(id.clone(), lang.to_owned());
            }
            let order = field(&fields, "order", String::from("SUBSCRIBED"))?;
            match order.as_str() {
                "SUBSCRIBED" => {}
                "INTERLEAVED" | "TITLE" => {
                    settings.insert(format!("legacy_subscription_order_{id}"), order);
                }
                _ => return None,
            }
            buckets.push(Bucket { id, fields });
            Some(())
        })?;
    }
    let mut out = Payload {
        bytes: vec![0; 12],
        oversized: false,
        limit,
    };
    serde_json::to_writer(
        &mut out,
        &json!({"exportedAt":at,"appVersion":"r34v-legacy",
        "siteLanguages":languages,"settings":settings}),
    )
    .ok()?;
    if !out.oversized {
        out.bytes.pop()?;
    }
    for (source, dest, max) in [
        ("favorites", "favorites", 50_000),
        ("watches", "watchProgress", MAX_HISTORY),
        ("readings", "readingProgress", usize::MAX),
        ("subscriptions", "tagSubscriptions", 5000),
        ("blocked", "blockedTerms", 10_000),
        ("searches", "searchHistory", 30),
    ] {
        out.array(dest, |out| {
            for bucket in &buckets {
                let Some(rows) = bucket.fields.get(source).filter(|v| v.get() != "null") else {
                    continue;
                };
                let mut works = HashSet::new();
                each(rows, |i, row| {
                    if i >= max {
                        return None;
                    }
                    let mapped =
                        bucket.row(catalog.get(bucket.id.as_str())?, source, row, at, i)?;
                    if source == "readings" {
                        record_work(
                            &mut works,
                            mapped["mediaId"].as_str()?,
                            None,
                            mapped["kind"].as_str(),
                        )?;
                    }
                    out.row(&mapped)
                })?;
            }
            Some(())
        })?;
    }
    personal::map(input.personal, at, catalog, &mut out)?;
    Some(out.finish(plain))
}
