//! Re-encode structured SQLite columns in RavenTypeConverters declaration order,
//! including defaults and nulls even when an older source omitted them.
use super::{encode, trimmed, Fields, Record, LANGUAGES, MEDIA};
use serde::{ser::SerializeSeq, Deserialize, Serialize, Serializer};
use serde_json::value::RawValue;
use std::collections::HashSet;

#[derive(Default, PartialEq, Deserialize, Serialize)]
#[serde(default, rename_all = "camelCase")]
struct SmartFilter {
    include_tags: Vec<String>,
    exclude_tags: Vec<String>,
    site_ids: Vec<String>,
    media_kinds: Vec<String>,
    offline_only: bool,
    completed_state: String,
    updated_within_days: i32,
}

fn distinct(values: Vec<String>, normalize: fn(&str) -> String) -> Vec<String> {
    let mut seen = HashSet::new();
    values
        .into_iter()
        .map(|value| normalize(trimmed(&value)))
        .filter(|s| !s.is_empty() && seen.insert(s.clone()))
        .collect()
}

pub(super) fn smart_filter(record: &Record<'_>) -> Option<String> {
    let mut filter = record.or("filterSpec", SmartFilter::default())?;
    filter.include_tags = distinct(filter.include_tags, str::to_owned);
    filter.exclude_tags = distinct(filter.exclude_tags, str::to_owned);
    filter.site_ids = distinct(filter.site_ids, str::to_lowercase);
    filter.media_kinds = distinct(filter.media_kinds, str::to_uppercase);
    filter.completed_state = trimmed(&filter.completed_state).to_uppercase();
    if !matches!(
        filter.completed_state.as_str(),
        "ANY" | "UNFINISHED" | "COMPLETED"
    ) {
        filter.completed_state.clear();
    }
    filter.updated_within_days = filter.updated_within_days.max(0);
    if filter == SmartFilter::default() {
        return Some(String::new());
    }
    encode(&filter)
}

#[derive(Default, Deserialize, Serialize)]
#[serde(default, rename_all = "camelCase")]
struct SearchFilter {
    include_tags: Vec<String>,
    exclude_tags: Vec<String>,
    category: Option<String>,
    brand: Option<String>,
    year: Option<i32>,
    month: Option<i32>,
    min_duration_minutes: Option<i32>,
    max_duration_minutes: Option<i32>,
    min_pages: Option<i32>,
    max_pages: Option<i32>,
    min_rating: Option<i32>,
    published_from: Option<String>,
    published_to: Option<String>,
    site_languages: Fields<String>,
}

pub(super) fn search_filter(record: &Record<'_>) -> Option<String> {
    let filter = record.or("filters", SearchFilter::default())?;
    for (site, language) in &filter.site_languages.0 {
        if trimmed(site).is_empty() || !LANGUAGES.contains(&language.as_str()) {
            return None;
        }
    }
    encode(&filter)
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct Author {
    id: String,
    name: String,
    #[serde(default)]
    role: String,
    #[serde(default)]
    url: String,
    #[serde(default)]
    avatar_url: String,
}

#[derive(Serialize)]
struct Tag {
    slug: String,
    label: String,
    namespace: String,
    url: String,
    count: Option<i32>,
}

impl Tag {
    fn read(raw: &RawValue) -> Option<Self> {
        let r = Record::parse(raw)?;
        let slug = r.text("slug")?;
        let label = if r.0.contains_key("label") {
            r.text("label")?
        } else {
            slug.clone()
        };
        Some(Self {
            slug,
            label,
            namespace: r.string("namespace")?,
            url: r.string("url")?,
            count: r.nullable("count")?,
        })
    }
}

// Converted R34V items can have many slug-only tags. Expand one at a time.
fn tags<S: Serializer>(rows: &[&RawValue], output: S) -> Result<S::Ok, S::Error> {
    let mut seq = output.serialize_seq(Some(rows.len()))?;
    for row in rows {
        let tag = Tag::read(row).ok_or_else(|| serde::ser::Error::custom("invalid tag"))?;
        seq.serialize_element(&tag)?;
    }
    seq.end()
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct MediaItem<'a> {
    site_id: String,
    id: String,
    url: String,
    kind: String,
    title: String,
    #[serde(default)]
    cover_url: String,
    cover_aspect_ratio: Option<f32>,
    duration_seconds: Option<i32>,
    page_count: Option<i32>,
    views: Option<i64>,
    likes: Option<i64>,
    rating: Option<f32>,
    date_label: Option<String>,
    author: Option<Author>,
    #[serde(default, borrow, serialize_with = "tags")]
    tags: Vec<&'a RawValue>,
    language: Option<String>,
    preview_url: Option<String>,
    #[serde(default)]
    extra: Fields<String>,
}

pub(super) fn inbox_item(record: &Record<'_>) -> Option<(String, String, String)> {
    let item: MediaItem<'_> = record.required("item")?;
    if trimmed(&item.site_id).is_empty()
        || !MEDIA.contains(&item.kind.as_str())
        || item.cover_aspect_ratio.is_some_and(|f| !f.is_finite())
        || item.rating.is_some_and(|f| !f.is_finite())
    {
        return None;
    }
    let json = encode(&item)?;
    Some((item.site_id, item.id, json))
}
