//! R34VBK01 personal collections. Keep only the cross-row state needed for
//! shelf membership, deterministic legacy IDs and inbox source labels.
use super::{
    each, field, language, trim, valid_id, HashMap, HashSet, Object, Payload, RawValue, Site,
};
use serde::de::{MapAccess, Visitor};
use serde::ser::SerializeSeq;
use serde::{Deserialize, Deserializer, Serialize, Serializer};
use serde_json::json;
mod searches;

type Catalog<'a> = HashMap<&'a str, Site<'a>>;

fn string(obj: &Object<'_>, key: &str) -> Option<String> {
    field(obj, key, String::new())
}

fn nonblank(s: &str) -> Option<&str> {
    (!trim(s).is_empty()).then_some(s)
}

fn site_id(raw: &str) -> Option<String> {
    nonblank(raw).map(|s| trim(s).to_lowercase())
}

fn rows<'a>(
    obj: &Object<'a>,
    key: &str,
    limit: usize,
    mut visit: impl FnMut(usize, Object<'a>) -> Option<()>,
) -> Option<()> {
    let Some(raw) = obj.get(key).filter(|raw| raw.get() != "null") else {
        return Some(());
    };
    each(raw, |i, row| {
        if i >= limit {
            return None;
        }
        visit(i, serde_json::from_str(row.get()).ok()?)
    })
}

// Kotlin iterates LinkedHashMap keys in input order when producing preference
// and inbox lists. A HashMap or serde_json::Value would lose that order.
fn entries<'a>(obj: &Object<'a>, key: &str) -> Option<Vec<(String, &'a RawValue)>> {
    struct Ordered;
    impl<'de> Visitor<'de> for Ordered {
        type Value = Vec<(String, &'de RawValue)>;
        fn expecting(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
            f.write_str("legacy map")
        }
        fn visit_map<A: MapAccess<'de>>(self, mut map: A) -> Result<Self::Value, A::Error> {
            let mut result = Vec::new();
            let mut positions = HashMap::new();
            while let Some((name, raw)) = map.next_entry::<String, &'de RawValue>()? {
                let index = *positions.entry(name.clone()).or_insert(result.len());
                if index == result.len() {
                    result.push((name, raw));
                } else {
                    result[index] = (name, raw);
                }
            }
            Ok(result)
        }
    }
    let Some(raw) = obj.get(key).filter(|raw| raw.get() != "null") else {
        return Some(Vec::new());
    };
    serde_json::Deserializer::from_str(raw.get())
        .deserialize_map(Ordered)
        .ok()
}

fn duration(raw: &str) -> Option<i32> {
    let mut seconds = 0i32;
    for (i, part) in trim(raw).split(':').enumerate() {
        if i >= 3 {
            return None;
        }
        seconds = seconds
            .wrapping_mul(60)
            .wrapping_add(part.parse::<i32>().ok()?);
    }
    (seconds > 0).then_some(seconds)
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Video<'a> {
    id: String,
    site: Option<String>,
    url: Option<String>,
    title: Option<String>,
    thumb: Option<String>,
    duration: Option<String>,
    preview: Option<String>,
    media_kind: Option<String>,
    thumb_width: Option<i32>,
    thumb_height: Option<i32>,
    #[serde(borrow)]
    tag_slugs: Option<&'a RawValue>,
    // LegacyVideo checked these fields even though Raven does not store them.
    #[serde(rename = "views")]
    _views: Option<String>,
    #[serde(rename = "rating")]
    _rating: Option<String>,
    #[serde(rename = "type")]
    _type: Option<String>,
}

fn validate_strings(list: &RawValue) -> Option<()> {
    each(list, |_, text| {
        serde_json::from_str::<String>(text.get()).ok().map(drop)
    })
}

impl<'a> Video<'a> {
    fn read(row: &Object<'a>) -> Option<Self> {
        let raw = row.get("video")?.get();
        if !raw.starts_with('{') {
            return None;
        }
        let video: Self = serde_json::from_str(raw).ok()?;
        if let Some(tags) = video.tag_slugs {
            validate_strings(tags)?;
        }
        valid_id(&video.id).then_some(video)
    }

    fn site(&self) -> String {
        self.site
            .as_deref()
            .and_then(site_id)
            .unwrap_or_else(|| "r34v".to_owned())
    }

    fn url(&self, site: &str, info: &Site<'_>) -> String {
        info.resolve(site, self.url.as_deref().unwrap_or_default(), &self.id)
    }

    fn kind<'s>(&self, info: &'s Site<'_>) -> &'s str {
        info.media_kind(self.media_kind.as_deref().unwrap_or("VIDEO"))
    }

    fn item<'s>(&'s self, site: &'s str, info: &'s Site<'_>) -> MediaItem<'s> {
        let cover_aspect_ratio = match (self.thumb_width, self.thumb_height) {
            (Some(w), Some(h)) if w > 0 && h > 0 => Some((w as f32 / h as f32).clamp(0.45, 1.8)),
            _ => None,
        };
        MediaItem {
            site_id: site,
            id: &self.id,
            url: self.url(site, info),
            kind: self.kind(info),
            title: self.title.as_deref().unwrap_or_default(),
            cover_url: self.thumb.as_deref().unwrap_or_default(),
            duration_seconds: self.duration.as_deref().and_then(duration),
            cover_aspect_ratio,
            tags: self.tag_slugs,
            preview_url: self.preview.as_deref().and_then(nonblank),
        }
    }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct MediaItem<'a> {
    site_id: &'a str,
    id: &'a str,
    url: String,
    kind: &'a str,
    title: &'a str,
    cover_url: &'a str,
    duration_seconds: Option<i32>,
    cover_aspect_ratio: Option<f32>,
    #[serde(serialize_with = "tag_refs")]
    tags: Option<&'a RawValue>,
    preview_url: Option<&'a str>,
}

// A large tag list must not be expanded into a tree of per-tag JSON objects.
fn tag_refs<S: Serializer>(raw: &Option<&RawValue>, serializer: S) -> Result<S::Ok, S::Error> {
    #[derive(Serialize)]
    struct Tag<'a> {
        slug: &'a RawValue,
    }
    let mut seq = serializer.serialize_seq(None)?;
    if let Some(raw) = raw {
        each(raw, |_, slug| seq.serialize_element(&Tag { slug }).ok())
            .ok_or_else(|| serde::ser::Error::custom("invalid tag list"))?;
    }
    seq.end()
}

fn cover_key(raw: &str) -> Option<String> {
    let mut parts = nonblank(raw)?.split(':');
    match (parts.next(), parts.next(), parts.next(), parts.next()) {
        (Some(site), Some("gallery"), Some(id), None) => Some(format!("{site}:{id}")),
        _ => Some(raw.to_owned()),
    }
}

fn shelves(root: &Object<'_>, catalog: &Catalog<'_>, out: &mut Payload) -> Option<()> {
    let mut entries = Vec::new();
    out.array("shelves", |out| {
        if root.get("shelves").is_none_or(|v| v.get() == "null") {
            return out.row(&json!({"id": "watch-later", "name": "稍后看", "isSystem": true}));
        }
        let mut ids = HashSet::new();
        rows(root, "shelves", 1000, |_, shelf| {
            let id = string(&shelf, "id")?;
            if !valid_id(&id) || !ids.insert(id.clone()) {
                return None;
            }
            let modified = field(&shelf, "modifiedAt", 0i64)?;
            out.row(&json!({
                "id": id,
                "name": string(&shelf, "name")?,
                "note": string(&shelf, "note")?,
                "isPinned": field(&shelf, "pinned", false)?,
                "isSystem": id == "watch-later",
                "coverCompositeKey": cover_key(&string(&shelf, "coverKey")?),
                "createdAt": modified,
                "modifiedAt": modified
            }))?;
            entries.push((id, shelf));
            Some(())
        })?;
        ids.contains("watch-later").then_some(())
    })?;
    out.array("shelfItems", |out| {
        for (id, shelf) in entries {
            rows(&shelf, "entries", 50_000, |index, entry| {
                let v = Video::read(&entry)?;
                let site = v.site();
                let info = catalog.get(site.as_str())?;
                let added = field(&entry, "addedAt", 0i64)?;
                let at = field(&entry, "at", 0i64)?;
                out.row(&json!({
                    "shelfId": id,
                    "siteId": site,
                    "mediaId": v.id,
                    "url": v.url(&site, info),
                    "kind": v.kind(info),
                    "title": v.title.unwrap_or_default(),
                    "coverUrl": v.thumb.unwrap_or_default(),
                    "position": index,
                    "addedAt": if added > 0 { added } else { at },
                    "completed": field(&entry, "completed", false)?,
                    "durationSeconds": v.duration.as_deref().and_then(duration)
                }))
            })?;
        }
        Some(())
    })
}

fn bookmarks(root: &Object<'_>, catalog: &Catalog<'_>, out: &mut Payload) -> Option<()> {
    for (key, dest, limit) in [
        ("bookmarks", "pageBookmarks", 50_000),
        ("timeBookmarks", "timeBookmarks", 5000),
        ("imageFavorites", "imageFavorites", 20_000),
    ] {
        let mut ids = HashSet::new();
        out.array(dest, |out| {
            rows(root, key, limit, |_, row| {
                let v = Video::read(&row)?;
                let site = v.site();
                let info = catalog.get(site.as_str())?;
                let at = field(&row, "at", 0i64)?;
                let (id, page) = if key == "timeBookmarks" {
                    (string(&row, "id")?, 0)
                } else {
                    let page = field(&row, "page", 1i32)?;
                    (format!("{site}:{}:{page}", v.id), page)
                };
                if !valid_id(&id) || (key != "bookmarks" && !ids.insert(id.clone())) {
                    return None;
                }
                if key == "imageFavorites" {
                    let page_url = string(&row, "pageUrl")?;
                    return out.row(&json!({
                        "id": id,
                        "siteId": site,
                        "mediaId": v.id,
                        "mediaTitle": v.title.unwrap_or_default(),
                        "pageUrl": if site == "local" { page_url } else { info.resolve(&site, &page_url, "") },
                        "imageUrl": string(&row, "imageUrl")?,
                        "pageIndex": page,
                        "addedAt": at
                    }));
                }
                let mut mark = json!({
                    "id": id,
                    "siteId": site,
                    "mediaId": v.id,
                    "url": v.url(&site, info),
                    "title": v.title.unwrap_or_default(),
                    "coverUrl": v.thumb.unwrap_or_default(),
                    "createdAt": at
                });
                if key == "bookmarks" {
                    mark["page"] = page.into();
                    mark["scrollOffsetPx"] = field(&row, "offset", 0i32)?.into();
                } else {
                    mark["positionMs"] = field(&row, "positionMs", 0i64)?.into();
                    mark["label"] = string(&row, "note")?.into();
                    mark["groupName"] = string(&row, "group")?.into();
                }
                out.row(&mark)
            })
        })?;
    }
    Some(())
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct InboxEntry<'a> {
    id: String,
    source_kind: &'static str,
    source_id: &'a str,
    source_label: &'a str,
    item: MediaItem<'a>,
    discovered_at: i64,
    is_read: bool,
}

fn inbox(
    root: &Object<'_>,
    catalog: &Catalog<'_>,
    names: &HashMap<String, String>,
    out: &mut Payload,
) -> Option<()> {
    out.array("updateInbox", |out| {
        let mut count = 0;
        for key in ["inboxes", "searchUpdates"] {
            for (source, raw) in entries(root, key)? {
                let group: Object<'_> = serde_json::from_str(raw.get()).ok()?;
                let known: Object<'_> = field(&group, "known", HashMap::new())?;
                for list in known.values() {
                    validate_strings(list)?;
                }
                let subscription = key == "inboxes";
                let source = if subscription {
                    site_id(&source)?
                } else {
                    string(&group, "conditionKey")?;
                    source
                };
                let label = if subscription {
                    &source
                } else {
                    names.get(&source).unwrap_or(&source)
                };
                rows(&group, "entries", 10_000, |_, row| {
                    count += 1;
                    if count > 10_000 {
                        return None;
                    }
                    let v = Video::read(&row)?;
                    let site = if subscription {
                        source.clone()
                    } else {
                        v.site()
                    };
                    let info = catalog.get(site.as_str())?;
                    let id = if subscription {
                        format!("sub:{site}:{}", v.id)
                    } else {
                        format!("search:{source}:{site}:{}", v.id)
                    };
                    if !valid_id(&id) {
                        return None;
                    }
                    out.row(&InboxEntry {
                        id,
                        source_kind: if subscription {
                            "TAG_SUBSCRIPTION"
                        } else {
                            "SAVED_SEARCH"
                        },
                        source_id: &source,
                        source_label: label,
                        item: v.item(&site, info),
                        discovered_at: field(&row, "at", 0i64)?,
                        is_read: field(&row, "read", false)?,
                    })
                })?;
            }
        }
        Some(())
    })
}

fn mode(value: &str) -> Option<&'static str> {
    match trim(value).to_uppercase().as_str() {
        "" | "STRIP" => Some("STRIP"),
        "LTR" | "LEFT_TO_RIGHT" => Some("LTR"),
        "RTL" | "RIGHT_TO_LEFT" => Some("RTL"),
        "SPREAD" => Some("SPREAD"),
        _ => None,
    }
}

fn preferences(root: &Object<'_>, out: &mut Payload) -> Option<()> {
    out.array("playbackPreferences", |out| {
        for (site, raw) in entries(root, "playbackPreferences")? {
            let prefs: Object<'_> = serde_json::from_str(raw.get()).ok()?;
            let speed = field(&prefs, "defaultRate", 1.0f32)?;
            let hold = field(&prefs, "holdRate", 2.0f32)?;
            if !speed.is_finite() || !hold.is_finite() {
                return None;
            }
            out.row(&json!({
                "siteId": site_id(&site)?,
                "defaultSpeed": speed,
                "longPressSpeed": hold,
                "seekStepSeconds": (field(&prefs, "seekStepMs", 10_000i64)? / 1000) as i32,
                "gestureSensitivitySeconds": (field(&prefs, "gestureRangeMs", 120_000i64)? / 1000) as i32
            }))?;
        }
        Some(())
    })?;
    out.array("readerPreferences", |out| {
        let modes = entries(root, "readerModes")?;
        let behaviors = entries(root, "readingBehaviors")?;
        let by_site = behaviors
            .iter()
            .map(|(site, raw)| (site, *raw))
            .collect::<HashMap<_, _>>();
        let explicit = modes.iter().map(|(site, raw)| (site, Some(raw)));
        let defaults = behaviors.iter().map(|(site, _)| (site, None));
        let mut seen = HashSet::new();
        for (site, raw) in explicit.chain(defaults) {
            if !seen.insert(site) {
                continue;
            }
            let mode_raw: String = if let Some(raw) = raw {
                serde_json::from_str(raw.get()).ok()?
            } else {
                String::new()
            };
            let mut prefs = json!({"siteId": site_id(site)?, "mode": mode(&mode_raw)?});
            // An explicit empty behavior uses R34V defaults; a missing one uses Raven's.
            if let Some(raw) = by_site.get(site) {
                let behavior: Object<'_> = serde_json::from_str(raw.get()).ok()?;
                field(&behavior, "autoPageSeconds", 0i32)?;
                field(&behavior, "slideshowSeconds", 0i32)?;
                prefs["preferOriginalImages"] = field(&behavior, "originalImages", false)?.into();
                prefs["volumeKeyPaging"] = field(&behavior, "volumeKeys", true)?.into();
                prefs["reverseVolumeKeys"] = field(&behavior, "reverseVolume", false)?.into();
                prefs["keepScreenOn"] = field(&behavior, "keepAwake", false)?.into();
                prefs["brightnessPercent"] = field(&behavior, "brightnessPercent", -1i32)?.into();
            }
            out.row(&prefs)?;
        }
        for (key, raw) in entries(root, "readerPreferences")? {
            let (site, media) = key.split_once(':')?;
            let prefs: Object<'_> = serde_json::from_str(raw.get()).ok()?;
            let fit = trim(&string(&prefs, "fit")?).to_uppercase();
            let start = trim(&string(&prefs, "start")?).to_uppercase();
            if !matches!(fit.as_str(), "" | "WIDTH" | "HEIGHT" | "ORIGINAL")
                || !matches!(start.as_str(), "" | "RESUME" | "FIRST" | "LAST")
            {
                return None;
            }
            out.row(&json!({
                "siteId": site_id(site)?,
                "mediaId": media.strip_prefix("gallery:").unwrap_or(media),
                "mode": mode(&string(&prefs, "mode")?)?,
                "fit": if fit.is_empty() { "WIDTH" } else { &fit },
                "startPosition": if start.is_empty() { "RESUME" } else { &start },
                "cropPercent": field(&prefs, "cropPercent", 0i32)?,
                "combineCover": field(&prefs, "doubleCover", true)?
            }))?;
        }
        Some(())
    })
}

pub(super) fn map(
    personal: Option<&RawValue>,
    at: i64,
    catalog: &Catalog<'_>,
    out: &mut Payload,
) -> Option<()> {
    let root: Object<'_> = serde_json::from_str(personal.map_or("{}", RawValue::get)).ok()?;
    shelves(&root, catalog, out)?;
    bookmarks(&root, catalog, out)?;
    let names = searches::map(&root, at, out)?;
    inbox(&root, catalog, &names, out)?;
    preferences(&root, out)
}
