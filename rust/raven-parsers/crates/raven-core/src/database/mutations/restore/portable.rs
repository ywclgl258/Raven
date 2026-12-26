//! Bind one authenticated RavenBackupPayload record in LibraryRowBindings order.
//! Defaults belong to the portable models. Local conflict resolution and generated
//! identities are shared with the row-based restore path in the parent module.
use crate::database::{
    connection::Row,
    open_counts::{trimmed, Fields},
};
use rusqlite::types::Value;
use serde::{Deserialize, Serialize};
use serde_json::value::RawValue;
use std::collections::HashMap;

mod structured;
#[cfg(test)]
mod tests;

const MEDIA: &[&str] = &["VIDEO", "COMIC", "SERIAL_COMIC", "PHOTO", "AUDIO", "NOVEL"];
const FAVORITES: &[&str] = &[
    "VIDEO",
    "COMIC",
    "PHOTO",
    "AUDIO",
    "NOVEL",
    "TAG",
    "AUTHOR",
    "CHARACTER",
];
const SCOPES: &[&str] = &["ALL", "TAG", "AUTHOR", "CHARACTER"];
const LANGUAGES: &[&str] = &["ALL", "CHINESE", "JAPANESE", "CHINESE_AND_JAPANESE"];
const SORTS: &[&str] = &[
    "DEFAULT",
    "NEWEST",
    "OLDEST",
    "POPULAR",
    "TRENDING",
    "VIEWS",
    "VIEWS_TODAY",
    "VIEWS_WEEK",
    "VIEWS_MONTH",
    "LIKES",
    "RATING",
    "DURATION",
    "RELEVANCE",
    "RANDOM",
];

// Keep nested objects borrowed until their column is encoded. A missing field
// may take its model default, but explicit null requires a nullable type.
struct Record<'a>(HashMap<String, &'a RawValue>);

impl<'a> Record<'a> {
    fn parse(json: &'a RawValue) -> Option<Self> {
        Some(Self(serde_json::from_str(json.get()).ok()?))
    }

    fn required<T: Deserialize<'a>>(&self, key: &str) -> Option<T> {
        serde_json::from_str(self.0.get(key)?.get()).ok()
    }

    fn or<T: Deserialize<'a>>(&self, key: &str, default: T) -> Option<T> {
        match self.0.get(key) {
            Some(raw) => serde_json::from_str(raw.get()).ok(),
            None => Some(default),
        }
    }

    fn nullable<T: Deserialize<'a>>(&self, key: &str) -> Option<Option<T>> {
        self.or(key, None)
    }

    fn text(&self, key: &str) -> Option<String> {
        self.required(key)
    }

    fn string(&self, key: &str) -> Option<String> {
        self.or(key, String::new())
    }

    fn name(&self, key: &str, choices: &[&str], default: Option<&str>) -> Option<String> {
        let name = if self.0.contains_key(key) {
            self.text(key)?
        } else {
            default?.to_owned()
        };
        choices.contains(&name.as_str()).then_some(name)
    }

    fn media(&self, key: &str) -> Option<Option<String>> {
        let kind = self.nullable::<String>(key)?;
        kind.as_deref()
            .is_none_or(|s| MEDIA.contains(&s))
            .then_some(kind)
    }

    fn site(&self) -> Option<String> {
        self.text("siteId").filter(|site| !trimmed(site).is_empty())
    }

    fn optional_site(&self, key: &str) -> Option<Option<String>> {
        let site = self.nullable::<String>(key)?;
        site.as_deref()
            .is_none_or(|s| !trimmed(s).is_empty())
            .then_some(site)
    }
}

fn encode(value: &impl Serialize) -> Option<String> {
    serde_json::to_string(value).ok()
}

// rusqlite converts bool to 0/1, Kotlin Float to a widened double and None to NULL.
macro_rules! bindings {
    ($($value:expr),+ $(,)?) => { vec![$(Value::from($value)),+] };
}

pub(super) fn row(kind: i32, json: &RawValue) -> Option<Row> {
    let r = Record::parse(json)?;
    Some(match kind {
        510 => {
            let created = r.or("createdAt", 0_i64)?;
            bindings![
                r.text("id")?,
                r.text("name")?,
                r.string("note")?,
                r.or("isPinned", false)?,
                r.or("isSystem", false)?,
                r.nullable::<String>("coverCompositeKey")?
                    .filter(|s| !trimmed(s).is_empty()),
                created,
                r.or("modifiedAt", created)?,
                r.or("isHidden", false)?,
            ]
        }
        652 => bindings![
            r.text("shelfId")?,
            r.site()?,
            r.text("mediaId")?,
            r.text("url")?,
            r.name("kind", MEDIA, None)?,
            r.text("title")?,
            r.string("coverUrl")?,
            r.or("position", 0)?,
            r.or("addedAt", 0_i64)?,
            r.or("completed", false)?,
            r.nullable::<i32>("durationSeconds")?,
            r.nullable::<i32>("pageCount")?,
            r.nullable::<i64>("completionChangedAt")?,
        ],
        511 => bindings![
            r.text("id")?,
            r.text("name")?,
            r.name("rule", &["UNFINISHED", "OFFLINE_UNSEEN", "RECENT"], None)?,
            r.media("mediaKindFilter")?,
            r.optional_site("siteIdFilter")?,
            r.or("isPinned", false)?,
            r.or("createdAt", 0_i64)?,
            structured::smart_filter(&r)?,
        ],
        512 => bindings![
            r.text("id")?,
            r.site()?,
            r.text("mediaId")?,
            r.text("url")?,
            r.text("title")?,
            r.string("coverUrl")?,
            r.required::<i32>("page")?,
            r.or("totalPages", 0)?,
            r.or("scrollOffsetPx", 0)?,
            r.string("note")?,
            r.or("createdAt", 0_i64)?,
        ],
        513 => {
            let position = r.required::<i64>("positionMs")?.max(0);
            bindings![
                r.text("id")?,
                r.site()?,
                r.text("mediaId")?,
                r.text("url")?,
                r.text("title")?,
                r.string("coverUrl")?,
                position,
                r.or("durationMs", 0_i64)?.max(0),
                r.string("label")?,
                r.string("groupName")?,
                r.or("createdAt", 0_i64)?,
                r.nullable::<i64>("endPositionMs")?
                    .filter(|&end| end > position),
            ]
        }
        514 => bindings![
            r.text("id")?,
            r.site()?,
            r.text("mediaId")?,
            r.text("mediaTitle")?,
            r.text("pageUrl")?,
            r.text("imageUrl")?,
            r.required::<i32>("pageIndex")?,
            r.or("addedAt", 0_i64)?,
        ],
        515 => {
            let slug = r.text("slug")?;
            let mut label = r.text("label")?;
            if trimmed(&label).is_empty() {
                label.clone_from(&slug);
            }
            bindings![
                r.site()?,
                slug,
                r.name("scope", SCOPES, Some("TAG"))?,
                label,
                r.text("url")?,
                r.or("sortOrder", 0)?,
                r.or("createdAt", 0_i64)?,
                r.nullable::<i64>("lastCheckedAt")?,
                r.nullable::<i64>("avgUpdateIntervalMs")?,
                r.nullable::<i64>("nextCheckAfterMs")?,
            ]
        }
        516 => bindings![
            r.site()?,
            r.text("seriesId")?,
            r.text("title")?,
            r.text("url")?,
            r.string("coverUrl")?,
            r.or("createdAt", 0_i64)?.max(0),
            r.nullable::<i64>("lastCheckedAt")?,
            encode(&r.or::<Vec<String>>("seenChapterIds", Vec::new())?)?,
            r.or("autoDownload", false)?,
            r.nullable::<i64>("avgUpdateIntervalMs")?,
            r.nullable::<i64>("nextCheckAfterMs")?,
        ],
        517 => {
            let sites = r.required::<Vec<String>>("siteIds")?;
            let checked = r.nullable::<i64>("lastCheckedAt")?;
            let baseline = r.or(
                "baselinedSiteIds",
                if checked.is_some() && sites.len() == 1 {
                    sites.clone()
                } else {
                    Vec::new()
                },
            )?;
            if sites.iter().chain(&baseline).any(|s| trimmed(s).is_empty()) {
                return None;
            }
            bindings![
                r.text("id")?,
                r.text("name")?,
                r.string("query")?,
                r.name("scope", SCOPES, Some("ALL"))?,
                encode(&sites)?,
                r.media("mediaKind")?,
                r.name("sort", SORTS, Some("NEWEST"))?,
                r.name("language", LANGUAGES, Some("ALL"))?,
                structured::search_filter(&r)?,
                r.or("createdAt", 0_i64)?,
                checked,
                encode(&baseline)?,
            ]
        }
        518 => bindings![r.site()?, r.text("term")?, r.or("createdAt", 0_i64)?],
        519 => playback(&r)?,
        520 => reader(&r)?,
        521 => bindings![
            r.name(
                "source",
                &["USER_CUSTOM", "COMMUNITY_EHTAG", "BUILTIN"],
                Some("USER_CUSTOM")
            )?,
            trimmed(&r.string("namespace")?).to_lowercase(),
            trimmed(&r.text("rawSlug")?).to_lowercase(),
            trimmed(&r.text("chineseName")?).to_owned(),
            trimmed(&r.string("intro")?).to_owned(),
            r.or("updatedAt", 0_i64)?.max(0),
        ],
        653 => {
            let (site, id, item) = structured::inbox_item(&r)?;
            bindings![
                r.text("id")?,
                r.name(
                    "sourceKind",
                    &["TAG_SUBSCRIPTION", "SAVED_SEARCH", "SERIES_FOLLOW"],
                    None
                )?,
                r.text("sourceId")?,
                r.text("sourceLabel")?,
                site,
                id,
                item,
                r.required::<i64>("discoveredAt")?,
                r.or("isRead", false)?,
            ]
        }
        648 => annotation(&r)?,
        650 => bindings![
            r.site()?,
            r.text("mediaId")?,
            take(trimmed(&r.string("mediaTitle")?), 512),
            take(&trimmed(&r.text("mediaKind")?).to_uppercase(), 32),
            r.required::<i64>("startedAt")?.max(0),
            r.required::<i64>("durationMs")?.max(0),
            r.or("pagesRead", 0)?.max(0),
        ],
        651 => bindings![
            r.site()?,
            r.text("mediaId")?,
            r.text("url")?,
            r.text("title")?,
            r.string("coverUrl")?,
            r.required::<i64>("positionMs")?.max(0),
            r.required::<i64>("durationMs")?.max(0),
            r.required::<i64>("updatedAt")?,
            r.or("completed", false)?,
            r.nullable::<String>("quality")?,
        ],
        672 => bindings![
            r.site()?,
            r.text("mediaId")?,
            r.text("url")?,
            r.text("title")?,
            r.string("coverUrl")?,
            r.name("kind", MEDIA, Some("COMIC"))?,
            r.required::<i32>("currentPage")?.max(0),
            r.required::<i32>("totalPages")?.max(0),
            r.or("scrollOffsetPx", 0)?,
            r.required::<i64>("updatedAt")?,
            r.or("completed", false)?,
            // Parent derives a fallback work id only after inheriting series metadata.
            r.nullable::<String>("seriesId")?,
            r.nullable::<String>("seriesTitle")?,
            r.nullable::<String>("seriesUrl")?,
        ],
        522 => bindings![
            r.site()?,
            r.name("kind", FAVORITES, None)?,
            r.text("targetId")?,
            r.text("title")?,
            r.text("url")?,
            r.string("coverUrl")?,
            r.required::<i64>("addedAt")?,
            encode(&r.or("extra", Fields::<String>::default())?)?,
        ],
        654 => bindings![
            r.site()?,
            r.text("query")?,
            r.name("scope", SCOPES, Some("ALL"))?,
            r.required::<i64>("searchedAt")?,
        ],
        _ => return None,
    })
}

fn playback(r: &Record<'_>) -> Option<Row> {
    let speed = r.or("defaultSpeed", 1.0_f32)?;
    let hold = r.or("longPressSpeed", 2.0_f32)?;
    if !speed.is_finite() || !hold.is_finite() {
        return None;
    }
    let quality = r.string("preferredQuality")?;
    let quality = trimmed(&quality);
    Some(bindings![
        r.optional_site("siteId")?.unwrap_or_else(|| "*".to_owned()),
        speed.clamp(0.25, 3.0),
        hold.clamp(1.0, 4.0),
        r.or("seekStepSeconds", 10)?.clamp(5, 60),
        r.or("gestureSensitivitySeconds", 90)?.clamp(30, 300),
        if quality.is_empty() { "auto" } else { quality }.to_owned(),
        r.or("autoFullscreen", false)?,
        r.or("autoDownload", false)?,
        r.or("subtitleOffsetMs", 0)?.clamp(-10_000, 10_000),
    ])
}

fn reader(r: &Record<'_>) -> Option<Row> {
    let preset = |key: &str, fallback: &str| {
        let value = r.string(key)?;
        let value = trimmed(&value);
        Some(if value.is_empty() {
            fallback.to_owned()
        } else {
            value.to_uppercase()
        })
    };
    Some(bindings![
        r.optional_site("siteId")?.unwrap_or_else(|| "*".to_owned()),
        r.nullable::<String>("mediaId")?
            .filter(|s| !trimmed(s).is_empty())
            .unwrap_or_default(),
        r.name("mode", &["STRIP", "LTR", "RTL", "SPREAD"], Some("STRIP"))?,
        r.name("fit", &["WIDTH", "HEIGHT", "ORIGINAL"], Some("WIDTH"))?,
        r.name(
            "startPosition",
            &["RESUME", "FIRST", "LAST"],
            Some("RESUME")
        )?,
        r.or("cropPercent", 0)?.clamp(0, 20),
        r.or("combineCover", false)?,
        r.or("preferOriginalImages", false)?,
        r.or("volumeKeyPaging", false)?,
        r.or("reverseVolumeKeys", false)?,
        r.or("keepScreenOn", true)?,
        r.or("brightnessPercent", -1)?.clamp(-1, 100),
        r.name(
            "colorFilter",
            &["NONE", "WARM_EYE_CARE", "GRAYSCALE", "INVERT"],
            Some("NONE")
        )?,
        r.or("colorFilterIntensity", 100)?.clamp(0, 100),
        r.or("autoTrimMargins", false)?,
        r.or("autoScrollSpeedDp", 80)?.clamp(20, 300),
        r.or("spreadPageOffset", 0)?.clamp(0, 1),
        r.or("spreadSoloWidePages", true)?,
        r.or("spreadPageShift", 0)?.clamp(0, 1),
        preset("tapZonePreset", "CLASSIC")?,
        r.or("stripPageGapDp", 0)?.clamp(0, 48),
        r.or("smartEdgeBackground", false)?,
        r.or("autoWebtoonDetect", true)?,
        preset("backgroundPalette", "OBSIDIAN")?,
        preset("pageAnimation", "SLIDE")?,
        r.nullable::<String>("tapZoneActions")?
            .map(|s| trimmed(&s).to_owned())
            .filter(|s| !s.is_empty()),
    ])
}

// Kotlin String.take counts UTF-16 code units. Android's UTF-8 writer replaces
// a split surrogate with '?' if a caller bypassed backup length validation.
fn take(value: &str, limit: usize) -> String {
    let mut units = 0;
    for (at, ch) in value.char_indices() {
        units += ch.len_utf16();
        if units > limit {
            let mut prefix = value[..at].to_owned();
            if units - ch.len_utf16() < limit {
                prefix.push('?');
            }
            return prefix;
        }
    }
    value.to_owned()
}

fn annotation(r: &Record<'_>) -> Option<Row> {
    let note = |key, limit| {
        Some(
            r.nullable::<String>(key)?
                .map(|s| take(trimmed(&s), limit))
                .filter(|s| !s.is_empty()),
        )
    };
    Some(bindings![
        r.or("id", 0_i64)?.max(0),
        r.site()?,
        r.text("mediaId")?,
        trimmed(&r.text("chapterId")?).to_owned(),
        take(trimmed(&r.string("chapterTitle")?), 512),
        r.or("chapterIndex", 0)?.max(0),
        r.or("blockIndex", 0)?.max(0),
        r.or("startOffset", -1)?.max(-1),
        r.or("endOffset", -1)?.max(-1),
        note("textExcerpt", 500)?,
        note("note", 1000)?,
        note("color", 32)?,
        r.or("createdAt", 0_i64)?.max(0),
        r.or("updatedAt", 0_i64)?.max(0),
    ])
}
