//! Public albums. Raw link attributes are always checked against the response URL
//! and the media record by the host before a model or a playback URL is returned.
use super::*;
use crate::wire::Reader;
use serde_json::Value;
use std::borrow::Cow;
use std::collections::BTreeMap;

pub(in crate::video) fn cospie(html: &str, detail: bool) -> Option<Vec<u8>> {
    let doc = dom::document(html)?;
    let root = doc.root_element();
    let mut out = Vec::new();
    if detail {
        put_text(&mut out, &first(root, css!("title")));
        let players = root.select(css!("video[controls][src]"));
        put_int(&mut out, players.clone().count() as i32);
        for player in players {
            put_text(&mut out, player.attr("src")?);
            put_text(&mut out, player.attr("poster").unwrap_or_default());
        }
        let offset = out.len();
        put_int(&mut out, 0);
        let mut count = 0_i32;
        for script in root.select(css!(r#"script[type="application/ld+json" i]"#)) {
            let script = script.text().collect::<String>();
            if script.trim().is_empty() {
                continue;
            }
            let schema = super::super::metadata::parse(script.trim().as_bytes())?;
            if !schema.is_empty() {
                out.extend(schema);
                count += 1;
            }
        }
        out[offset..offset + 4].copy_from_slice(&count.to_be_bytes());
    } else {
        emit_strings(
            &mut out,
            root.select(css!("a[href]")).filter_map(|a| a.attr("href")),
        )?;
    }
    for row in root.select(css!("div.grid > a.card[href]")) {
        let title = first(row, css!("h3"));
        if title.is_empty() {
            continue;
        }
        put_text(&mut out, row.attr("href")?);
        put_text(&mut out, &title);
        put_text(&mut out, &attr(row.select(css!("img[src]")).next(), "src"));
        put_int(&mut out, listing_duration(row).unwrap_or_default());
        put_int(&mut out, quality(row));
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    Some(out)
}

pub(super) fn scalar(v: &Value) -> String {
    match v {
        Value::String(s) => s.to_owned(),
        Value::Bool(_) | Value::Number(_) => v.to_string(),
        _ => String::new(),
    }
}
fn id(row: &Value) -> Option<String> {
    let s = scalar(&row["id"]);
    pattern!(r"^[1-9][0-9]*$").is_match(&s).then_some(s)
}
fn video(row: &Value) -> bool {
    scalar(&row["is_video"]).eq_ignore_ascii_case("true")
}

fn leak_record(out: &mut Vec<u8>, row: &Value) -> Option<()> {
    put_text(out, &id(row)?);
    for key in ["caption_title", "title"] {
        put_text(out, &clean(&scalar(&row[key])));
    }
    for key in ["file_path", "thumbnail_path", "added"] {
        put_text(out, &scalar(&row[key]));
    }
    put_int(
        out,
        scalar(&row["duration"]).parse::<i32>().unwrap_or_default(),
    );
    for key in ["views_count", "likes_count"] {
        let count = scalar(&row[key]).parse::<i64>().unwrap_or(-1);
        out.extend_from_slice(&count.to_be_bytes());
    }
    let mut seen = HashSet::new();
    let tags: Vec<_> = row["tags"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|tag| {
            let slug = scalar(&tag["slug"]);
            (!slug.trim().is_empty() && seen.insert(slug.clone())).then_some(slug)
        })
        .collect();
    emit_strings(out, tags.iter().map(String::as_str))
}

// Angular's <base href="/"> makes path-relative references start at the
// origin. Leave absolute references untouched for the host's URL validators.
fn album_reference(raw: &str, rooted: bool) -> Cow<'_, str> {
    let value = raw.trim();
    if !rooted
        || value.is_empty()
        || value.starts_with('/')
        || value
            .split(['/', '?', '#'])
            .next()
            .is_some_and(|s| s.contains(':'))
    {
        Cow::Borrowed(raw)
    } else {
        Cow::Owned(format!("/{value}"))
    }
}

pub(in crate::video) fn leak(mut r: Reader<'_>, detail: bool) -> Option<Vec<u8>> {
    let html = r.text()?;
    let expected = r.text()?;
    r.finish()?;
    let doc = dom::document(html)?;
    let root = doc.root_element();
    let rooted = match root
        .select(css!("base[href]"))
        .next()
        .and_then(|e| e.attr("href"))
    {
        Some("/") => true,
        Some(_) => return None,
        None => false,
    };
    let raw = root
        .select(css!("script#ng-state"))
        .next()?
        .text()
        .collect::<String>();
    let state: Value = serde_json::from_str(&raw).ok()?;
    let state = state.as_object()?;
    let mut out = Vec::new();
    let records: Vec<_> = if detail {
        let mut candidates = state
            .values()
            .filter(|row| id(row).as_deref() == Some(expected) && video(row));
        let record = candidates.next()?;
        // serde_json's map iteration order can differ from the original object's.
        if candidates.next().is_some() {
            return None;
        }
        let canonical = root.select(css!("link[rel=canonical i][href]")).next();
        put_int(&mut out, i32::from(canonical.is_some()));
        if let Some(link) = canonical {
            put_text(&mut out, &album_reference(link.attr("href")?, rooted));
        }
        let sources = root
            .select(css!(r#"video > source[type="video/mp4" i][src]"#))
            .filter_map(|el| el.attr("src"))
            .map(|src| album_reference(src, rooted))
            .collect::<Vec<_>>();
        emit_strings(&mut out, sources.iter().map(AsRef::as_ref))?;
        put_text(
            &mut out,
            &clean(&attr(
                root.select(css!(r#"meta[property="og:title" i]"#)).next(),
                "content",
            )),
        );
        put_text(
            &mut out,
            &album_reference(
                &attr(
                    root.select(css!(r#"meta[property="og:image" i]"#)).next(),
                    "content",
                ),
                rooted,
            ),
        );
        put_text(&mut out, &clean(&scalar(&record["caption_description"])));
        leak_record(&mut out, record)?;
        record["suggested_media"]
            .as_array()
            .into_iter()
            .flatten()
            .collect()
    } else {
        root.select(css!("app-medias-album")).next()?;
        state
            .values()
            .filter_map(|v| v.as_array().or_else(|| v["items"].as_array()))
            .flatten()
            .filter(|row| {
                row.get("is_video")
                    .is_some_and(|v| !v.is_array() && !v.is_object())
            })
            .collect()
    };
    // Conflicting records for the same identifier cannot be joined to a public card.
    let mut distinct = BTreeMap::new();
    for row in records {
        if let Some(key) = id(row) {
            distinct
                .entry(key)
                .and_modify(|entry| {
                    if *entry != Some(row) {
                        *entry = None;
                    }
                })
                .or_insert(Some(row));
        }
    }
    let offset = out.len();
    let mut total = 0_i32;
    put_int(&mut out, 0);
    for record in distinct.into_values().flatten().filter(|r| video(r)) {
        leak_record(&mut out, record)?;
        total += 1;
    }
    out[offset..offset + 4].copy_from_slice(&total.to_be_bytes());
    for node in root.select(css!("app-medias-album #scroller > a.media-content[href]")) {
        put_text(&mut out, &album_reference(node.attr("href")?, rooted));
        put_text(&mut out, &first(node, css!("p.media-title")));
        put_text(
            &mut out,
            &album_reference(
                &attr(
                    node.select(css!(".thumbnail-container img[src]")).next(),
                    "src",
                ),
                rooted,
            ),
        );
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn root_base_handles_local_cards_and_never_rewrites_external_origins() {
        assert_eq!(album_reference("author/item-1", true), "/author/item-1");
        for raw in [
            "//other.test/p",
            "https://other.test/p",
            "/p",
            "data:value",
            "",
        ] {
            assert_eq!(album_reference(raw, true), raw);
        }
        let html = r#"<base href="/"><app-medias-album><div id="scroller"><a class="media-content" href="author/item-1"></a></div></app-medias-album><script id="ng-state">{"a":[]}</script>"#;
        let feed = |doc: &str| {
            let mut input = Vec::new();
            put_text(&mut input, doc);
            put_text(&mut input, "");
            leak(Reader(&input), false)
        };
        let bytes = feed(html).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("/author/item-1"));
        assert!(feed(&html.replace("href=\"/\"", "href=\"https://other.test/\"")).is_none());
    }

    #[test]
    fn conflicting_records_are_omitted_and_titles_are_decoded() {
        let html = r#"<app-medias-album><div id="scroller"><a class="media-content" href="/a/b-2"><p class="media-title">A &amp; B</p></a></div></app-medias-album><script id="ng-state">{"a":[{"id":2,"is_video":true},{"id":2,"is_video":false}]}</script>"#;
        let mut input = Vec::new();
        put_text(&mut input, html);
        put_text(&mut input, "");
        let out = leak(Reader(&input), false).unwrap();
        let mut result = Reader(&out);
        assert_eq!(result.int(), Some(0));
        assert_eq!(result.text(), Some("/a/b-2"));
        assert_eq!(result.text(), Some("A & B"));
        assert!(leak(Reader(&input), true).is_none());
    }

    #[test]
    fn player_requires_controls_and_keeps_opaque_parameters() {
        let html =
            r#"<video src="/wrong"></video><video controls src="/s/3.mp4?x=%2F&amp;y=2"></video>"#;
        let out = cospie(html, true).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("/s/3.mp4?x=%2F&y=2"));
    }
}
