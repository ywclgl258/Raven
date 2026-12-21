//! Public work responses. Account playlists use their own stricter pagination checks.
mod detail;
use super::{clean, display, DirectoryTag};
use crate::{put_int, put_text, wire::Reader};
pub use detail::{description, detail};
use serde::Deserialize;
use std::collections::HashSet;

#[derive(Deserialize, Default)]
struct Circle {
    id: Option<i32>,
    name: Option<String>,
}

// The API identifies voices with opaque string keys. Only the name appears
// on a work card, unlike circles whose numeric ID is used in the metadata.
#[derive(Deserialize)]
struct Voice {
    name: Option<String>,
}

#[derive(Deserialize)]
struct TranslationInfo {
    lang: Option<String>,
}

#[derive(Deserialize)]
struct Work {
    id: Option<i32>,
    title: Option<String>,
    source_id: Option<String>,
    name: Option<String>,
    circle: Option<Circle>,
    circle_id: Option<i32>,
    #[serde(rename = "thumbnailCoverUrl")]
    thumb: Option<String>,
    #[serde(rename = "mainCoverUrl")]
    cover: Option<String>,
    release: Option<String>,
    rate_average_2dp: Option<f64>,
    dl_count: Option<i64>,
    review_count: Option<i64>,
    duration: Option<i64>,
    has_subtitle: Option<bool>,
    age_category_string: Option<String>,
    nsfw: Option<bool>,
    translation_info: Option<TranslationInfo>,
    work_attributes: Option<String>,
    vas: Option<Vec<Option<Voice>>>,
    tags: Option<Vec<Option<DirectoryTag>>>,
}

#[derive(Default, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Pagination {
    total_count: Option<i64>,
    page_size: Option<i32>,
}

#[derive(Deserialize)]
struct Catalog {
    #[serde(deserialize_with = "work_rows")]
    works: Vec<Option<Work>>,
    pagination: Option<Pagination>,
}

// Even "{}" expands into a full Work in a typed Vec. Enforce the same memory
// budget as the result buffer while decoding, before allocating another row.
fn work_rows<'de, D: serde::Deserializer<'de>>(d: D) -> Result<Vec<Option<Work>>, D::Error> {
    struct Rows;
    impl<'de> serde::de::Visitor<'de> for Rows {
        type Value = Vec<Option<Work>>;

        fn expecting(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
            f.write_str("an array of works")
        }

        fn visit_seq<A: serde::de::SeqAccess<'de>>(
            self,
            mut seq: A,
        ) -> Result<Self::Value, A::Error> {
            let mut rows = Vec::new();
            while let Some(row) = seq.next_element()? {
                if rows.len() >= crate::MAX_BYTES / size_of::<Option<Work>>() {
                    return Err(serde::de::Error::custom("oversized work array"));
                }
                rows.push(row);
            }
            Ok(rows)
        }
    }
    d.deserialize_seq(Rows)
}

fn language_code(w: &Work) -> String {
    let code = w
        .translation_info
        .as_ref()
        .and_then(|v| v.lang.as_deref())
        .unwrap_or("")
        .trim()
        .to_uppercase();
    let attrs = w.work_attributes.as_deref().unwrap_or("");
    if code.is_empty() {
        ["CHI_HANS", "CHI_HANT", "ENG", "JPN"]
            .into_iter()
            .find(|c| attrs.contains(c))
            .unwrap_or("")
            .to_owned()
    } else {
        code
    }
}

fn language(value: &str) -> &'static str {
    match value {
        "CHI_HANS" => "简体中文",
        "CHI_HANT" => "繁体中文",
        "CHI" => "中文",
        "JPN" => "日本語",
        "ENG" => "English",
        "KO_KR" | "KOR" => "한국어",
        _ => "",
    }
}

fn normalize(raw: Option<&str>, numeric: i32) -> String {
    let id = raw.unwrap_or("").trim();
    if id.is_empty() {
        return format!("RJ{numeric}");
    }
    let bytes = id.as_bytes();
    if bytes.len() > 2
        && matches!(bytes[0].to_ascii_uppercase(), b'R' | b'V' | b'B')
        && bytes[1].eq_ignore_ascii_case(&b'J')
        && bytes[2..].iter().all(u8::is_ascii_digit)
    {
        id.to_ascii_uppercase()
    } else {
        id.to_string()
    }
}

fn write_tags(out: &mut Vec<u8>, tags: Vec<Option<DirectoryTag>>, detail: bool) {
    let mut seen = HashSet::new();
    // A prior tag's alias may be a later tag's primary slug. Display tags
    // deliberately deduplicate only against other primary slugs.
    let mut displayed = HashSet::new();
    let mut primary_tags = Vec::new();
    let start = out.len();
    put_int(out, 0);
    let mut n = 0i32;
    for tag in tags.into_iter().flatten() {
        let count = tag.count.unwrap_or(-1).max(-1);
        let labels = tag.labels();
        let keys = labels
            .each_ref()
            .map(|s| s.as_deref().map(str::to_lowercase));
        let Some(best) = display(&keys) else { continue };
        let Some(primary) = [0, 1, 2, 4, 3].into_iter().find(|&i| labels[i].is_some()) else {
            continue;
        };
        let slug = labels[primary].as_deref().unwrap_or("");
        let url =
            form_urlencoded::byte_serialize(format!("$tag:{slug}$").as_bytes()).collect::<String>();
        if detail && displayed.insert(slug.to_lowercase()) {
            put_text(&mut primary_tags, slug);
            put_text(&mut primary_tags, labels[best].as_deref().unwrap_or(""));
            put_text(&mut primary_tags, &url);
            put_int(&mut primary_tags, count);
        }
        for i in [primary, 1, 2, 4, 3] {
            let Some(key) = &keys[i] else { continue };
            if (i != primary && keys[i] == keys[best]) || !seen.insert(key.clone()) {
                continue;
            }
            let alias = i != primary;
            let label = if alias { i } else { best };
            put_text(out, labels[i].as_deref().unwrap_or(""));
            put_text(out, labels[label].as_deref().unwrap_or(""));
            put_text(out, &url);
            put_int(out, if alias { -1 } else { count });
            n += 1;
        }
    }
    out[start..start + 4].copy_from_slice(&n.to_be_bytes());
    if detail {
        put_int(out, displayed.len() as i32);
        out.extend(primary_tags);
    }
}

impl Work {
    fn circle_name(&self) -> String {
        clean(
            self.circle
                .as_ref()
                .and_then(|c| c.name.as_deref())
                .or(self.name.as_deref())
                .unwrap_or_default(),
        )
    }
    fn rating(&self) -> f32 {
        self.rate_average_2dp
            .map(|n| n as f32)
            .filter(|&n| n > 0.0 && n <= 5.0)
            .unwrap_or(0.0)
    }
    fn actors(&self) -> Vec<String> {
        let mut seen = HashSet::new();
        self.vas
            .iter()
            .flatten()
            .flatten()
            .filter_map(|a| a.name.as_deref())
            .map(clean)
            .filter(|a| !a.is_empty() && seen.insert(a.to_lowercase()))
            .collect()
    }
}

fn write_item(out: &mut Vec<u8>, w: Work, title: &str, actors: &[String], detail: bool) {
    put_text(out, title);
    put_text(out, language(&language_code(&w)));
    put_text(out, &w.circle_name());
    let duration = w.duration.unwrap_or_default() as i32;
    let rating = w.rating();
    let circle_id = w
        .circle
        .and_then(|c| c.id)
        .or(w.circle_id)
        .unwrap_or_default();
    let cover = if detail {
        w.cover.or(w.thumb)
    } else {
        w.thumb.or(w.cover)
    };
    put_int(out, i32::from(cover.is_some()));
    if let Some(url) = cover {
        put_text(out, &url);
    }
    put_text(out, &w.release.unwrap_or_default());
    put_int(out, duration);
    put_int(out, rating.to_bits() as i32);
    put_int(out, i32::from(w.dl_count.is_some()));
    if let Some(v) = w.dl_count {
        out.extend(v.to_be_bytes());
    }
    out.extend(w.review_count.unwrap_or(0).to_be_bytes());
    let mut extra = Vec::new();
    if w.has_subtitle == Some(true) {
        extra.push(("hasSubtitle", "true".to_string()));
        extra.push(("filter.字幕", "带字幕".to_string()));
    }
    if rating > 0.0 {
        extra.push((
            "filter.评分",
            if rating >= 4.5 {
                "4.5 分及以上"
            } else {
                "低于 4.5 分"
            }
            .to_string(),
        ));
    }
    let age = w
        .age_category_string
        .as_deref()
        .unwrap_or(if w.nsfw == Some(false) { "general" } else { "" });
    if !actors.is_empty() {
        extra.push((
            "filter.声优",
            if actors.len() == 1 {
                "单人"
            } else {
                "多人"
            }
            .to_string(),
        ));
    }
    if !age.trim().is_empty() {
        extra.push(("ageRating", age.to_lowercase()));
    }
    if circle_id > 0 {
        extra.push(("circleId", circle_id.to_string()));
    }
    if !actors.is_empty() {
        extra.push(("vas", actors.join(" / ")));
    }
    put_int(out, extra.len() as i32);
    for (k, v) in extra {
        put_text(out, k);
        put_text(out, &v);
    }
    write_tags(out, w.tags.unwrap_or_default(), detail);
}

pub fn page(data: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(data);
    let current = r.int()?;
    let default_size = r.int()?;
    let min = r.int()?.max(0).checked_mul(60)?;
    let max = r.int()?.max(0).checked_mul(60)?;
    let min_rating = r.int()?;
    let catalog: Catalog = serde_json::from_str(r.text()?).ok()?;
    r.finish()?;
    if current <= 0 || default_size <= 0 {
        return None;
    }
    let pagination = catalog.pagination.unwrap_or_default();
    let total = i32::try_from(pagination.total_count.unwrap_or(0)).ok()?;
    let size = pagination
        .page_size
        .filter(|&v| v > 0)
        .unwrap_or(default_size);
    let pages = if total <= 0 {
        1
    } else {
        total.checked_add(size - 1)? / size
    };
    let mut out = Vec::new();
    put_int(&mut out, total);
    put_int(&mut out, pages.max(current));
    let mut seen = HashSet::new();
    for w in catalog.works.into_iter().flatten() {
        let Some(numeric) = w.id else { continue };
        let title = clean(w.title.as_deref().unwrap_or(""));
        if title.is_empty() {
            continue;
        }
        let id = normalize(w.source_id.as_deref(), numeric);
        put_int(&mut out, numeric);
        put_text(&mut out, &id);
        let duration = w.duration.unwrap_or_default() as i32;
        let rating = w.rating();
        let keep = seen.insert(id)
            && (duration <= 0 || duration >= min && (max == 0 || duration <= max))
            && (rating == 0.0 || !(1..=5).contains(&min_rating) || rating >= min_rating as f32);
        put_int(&mut out, i32::from(keep));
        if keep {
            let actors = w.actors();
            write_item(&mut out, w, &title, &actors, false);
        }
        if out.len() > crate::MAX_BYTES {
            return None;
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn opaque_voice_ids_do_not_discard_a_page_or_change_circle_ids() {
        let mut data = Vec::new();
        for n in [1, 24, 0, 0, 0] {
            put_int(&mut data, n);
        }
        put_text(
            &mut data,
            r#"{"works":[{"id":2,"title":"Sample","circle":{"id":12,"name":"Series"},"vas":[{"id":"person-one","name":"A"},{"id":3,"name":"a"},{"id":"person-two","name":"B"}]}],"pagination":{"totalCount":24}}"#,
        );
        let bytes = page(&data).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!((r.int(), r.int(), r.int()), (Some(24), Some(1), Some(2)));
        assert_eq!((r.text(), r.int()), (Some("RJ2"), Some(1)));
        assert_eq!(
            (r.text(), r.text(), r.text()),
            (Some("Sample"), Some(""), Some("Series"))
        );
        assert_eq!((r.int(), r.text()), (Some(0), Some("")));
        assert_eq!(
            (r.int(), r.int(), r.int(), r.long()),
            (Some(0), Some(0), Some(0), Some(0))
        );
        let pairs = (0..r.count().unwrap())
            .map(|_| (r.text().unwrap(), r.text().unwrap()))
            .collect::<Vec<_>>();
        assert_eq!(
            pairs,
            [
                ("filter.声优", "多人"),
                ("circleId", "12"),
                ("vas", "A / B")
            ]
        );
        assert_eq!(r.int(), Some(0));
        assert!(r.finish().is_some());
    }

    #[test]
    fn preserves_filtered_ids_for_cache_and_filters_after_deduplication() {
        let mut data = Vec::new();
        for n in [2, 24, 1, 0, 4] {
            put_int(&mut data, n);
        }
        put_text(
            &mut data,
            r#"{"works":[{"id":4,"title":"A","duration":15},{"id":4,"title":"B"},{"id":5,"title":"C","rate_average_2dp":3.5}],"pagination":{"totalCount":75}}"#,
        );
        let bytes = page(&data).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!((r.int(), r.int()), (Some(75), Some(4)));
        for id in [4, 4, 5] {
            assert_eq!(r.int(), Some(id));
            assert_eq!(r.text().unwrap(), format!("RJ{id}"));
            assert_eq!(r.int(), Some(0));
        }
        assert!(r.finish().is_some());
    }
}
