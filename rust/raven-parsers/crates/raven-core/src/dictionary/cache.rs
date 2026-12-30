//! Each row has a separate namespace. A duplicate keeps the first tag's metadata.
//! An entirely invalid update must not insert an empty row or change its timestamp.
use super::{key, put_int, put_text, HashSet, Reader};
use serde::{Deserialize, Serialize};

#[derive(Serialize)]
struct Tag<'a> {
    slug: &'a str,
    label: &'a str,
    namespace: &'a str,
    url: &'a str,
    count: Option<i32>,
}

fn field<'a>(r: &mut Reader<'a>) -> Option<(&'a str, String)> {
    let value = Reader(r.0).text()?;
    Some((value, key(r, true)?.1))
}

pub(super) fn merge(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let rows = r.count()?;
    let mut out = Vec::new();
    put_int(&mut out, rows as i32);
    for _ in 0..rows {
        let old = r.count()?;
        let total = r.count()?;
        if old > total {
            return None;
        }
        let mut tags = Vec::new();
        let mut seen = HashSet::new();
        let mut updated = false;
        for index in 0..total {
            let (slug, bare) = field(r)?;
            let (label, normalized) = if bare.is_empty() {
                field(r)?
            } else {
                let label = r.text()?;
                r.text()?; // The simplified label is only a fallback for an empty slug.
                (label, bare)
            };
            let namespace = r.text()?;
            let url = r.text()?;
            let count = match r.int()? {
                0 => None,
                1 => Some(r.int()?),
                _ => return None,
            };
            if normalized.is_empty() {
                continue;
            }
            updated |= index >= old;
            if seen.insert((namespace.trim().to_lowercase(), normalized)) {
                tags.push(Tag {
                    slug,
                    label,
                    namespace,
                    url,
                    count,
                });
            }
        }
        if updated {
            put_text(&mut out, &serde_json::to_string(&tags).ok()?);
        } else {
            put_text(&mut out, "");
        }
        if out.len() > crate::MAX_BYTES {
            return None;
        }
    }
    Some(out)
}

#[derive(Deserialize)]
struct StoredTag {
    slug: String,
    label: Option<String>,
    namespace: Option<String>,
    url: Option<String>,
    count: Option<i32>,
}

pub(super) fn decode(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let rows = r.count()?;
    let mut out = Vec::new();
    put_int(&mut out, rows as i32);
    for _ in 0..rows {
        let json = r.text()?;
        write_cached_tags(&mut out, json, false);
    }
    Some(out)
}

pub(crate) fn write_cached_tags(out: &mut Vec<u8>, json: &str, include_legacy: bool) {
    if json.trim().is_empty() || json == "[]" {
        put_int(out, 0);
        return;
    }
    let Ok(tags) = serde_json::from_str::<Vec<StoredTag>>(json) else {
        // Preserve Kotlin's tolerant parser for a single legacy or damaged row.
        put_int(out, -1);
        if include_legacy {
            put_text(out, json);
        }
        return;
    };
    put_int(out, tags.len() as i32);
    for tag in tags {
        put_text(out, &tag.slug);
        put_text(out, tag.label.as_deref().unwrap_or(&tag.slug));
        put_text(out, tag.namespace.as_deref().unwrap_or(""));
        put_text(out, tag.url.as_deref().unwrap_or(""));
        put_int(out, i32::from(tag.count.is_some()));
        if let Some(n) = tag.count {
            put_int(out, n);
        }
    }
}

#[cfg(feature = "sqlite")]
pub(crate) fn cached_keys(
    json: &str,
) -> Option<std::collections::HashMap<String, HashSet<String>>> {
    let mut keys = std::collections::HashMap::new();
    if json.trim().is_empty() || json == "[]" {
        return Some(keys);
    }
    for tag in serde_json::from_str::<Vec<StoredTag>>(json).ok()? {
        for raw in std::iter::once(&tag.slug).chain(tag.label.as_ref()) {
            let (ns, bare) = super::split(raw);
            let key = super::normalized(&crate::text::simplify(super::clean(bare)), true)?;
            if !key.is_empty() {
                let namespace = if ns.is_empty() {
                    super::trim_tag(tag.namespace.as_deref().unwrap_or("")).to_lowercase()
                } else {
                    ns
                };
                keys.entry(key)
                    .or_insert_with(HashSet::new)
                    .insert(namespace);
            }
        }
    }
    Some(keys)
}
#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn merge_preserves_first_label_and_never_loses_an_author_namespace() {
        let mut data = Vec::new();
        for n in [1, 1, 3] {
            put_int(&mut data, n);
        }
        for (slug, label, ns) in [
            ("ns:two-words", "first", "TAG"),
            ("two_words", "second", "tag"),
            ("two words", "author", "artist"),
        ] {
            for text in [slug, "", label, "", ns, ""] {
                put_text(&mut data, text);
            }
            put_int(&mut data, 0);
        }
        let result = super::super::run(74, &data).unwrap();
        let mut r = Reader(&result);
        assert_eq!(r.int(), Some(1));
        let tags: Vec<StoredTag> = serde_json::from_str(r.text().unwrap()).unwrap();
        assert_eq!(tags.len(), 2);
        assert_eq!(tags[0].label.as_deref(), Some("first"));
        assert_eq!(tags[1].namespace.as_deref(), Some("artist"));
        assert!(r.finish().is_some());
    }

    #[test]
    fn one_damaged_row_does_not_drop_its_neighbors() {
        let mut data = Vec::new();
        put_int(&mut data, 3);
        for text in ["[]", "{", r#"[{"slug":"a","count":0}]"#] {
            put_text(&mut data, text);
        }
        let result = super::super::run(75, &data).unwrap();
        let mut r = Reader(&result);
        for n in [3, 0, -1, 1] {
            assert_eq!(r.int(), Some(n));
        }
        assert_eq!(r.text(), Some("a"));
        assert_eq!(r.text(), Some("a"));
    }
}
