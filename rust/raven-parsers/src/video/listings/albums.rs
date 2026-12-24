//! Public albums. Raw link attributes are always checked against the response URL
//! and the media record by the host before a model or a playback URL is returned.
use super::*;
use crate::wire::Reader;
use reqwest::Url;
use serde_json::Value;
use std::collections::BTreeMap;

fn site_reference(page: &Url, raw: &str) -> Option<Url> {
    let raw = raw.trim();
    if raw.is_empty()
        || raw.contains('\\')
        || raw.chars().any(char::is_control)
        || raw.split(['?', '#']).next()?.contains('@')
    {
        return None;
    }
    let link = page.join(raw).ok()?;
    (link.origin() == page.origin() && link.username().is_empty() && link.password().is_none())
        .then_some(link)
}

fn age_link(page: &Url, href: &str) -> bool {
    if !href.contains('?') {
        return false;
    }
    let Some(link) = site_reference(page, href) else {
        return false;
    };
    if link.path() != "/age" || link.fragment().is_some() {
        return false;
    }
    let mut pairs = link.query_pairs();
    let Some((key, next)) = pairs.next() else {
        return false;
    };
    if key != "next" || pairs.next().is_some() {
        return false;
    }
    if next == "/" {
        return true;
    }
    if page.path() != "/" && !pattern!(r"^/watch/[1-9][0-9]*$").is_match(page.path()) {
        return false;
    }
    let target = page.query().map_or_else(
        || page.path().to_owned(),
        |q| format!("{}?{q}", page.path()),
    );
    next == target || link.query().and_then(|q| q.strip_prefix("next=")) == Some(target.as_str())
}

fn visible(el: ElementRef<'_>) -> bool {
    std::iter::once(el)
        .chain(el.ancestors().filter_map(ElementRef::wrap))
        .all(|node| {
            node.attr("hidden").is_none()
                && !matches!(
                    node.value().name(),
                    "template" | "noscript" | "iframe" | "script" | "style"
                )
        })
}

// Gate responses end at the status word. Never follow a page-supplied return target.
fn gate_status(root: ElementRef<'_>, page: &Url) -> i32 {
    let mut links = root
        .select(css!("a[href]"))
        .filter(|a| age_link(page, a.attr("href").unwrap_or_default()) && visible(*a))
        .peekable();
    if links.peek().is_none() {
        return 0;
    }
    let heading = root.select(css!("body, body *")).any(|el| {
        let own = el
            .children()
            .filter_map(|child| child.value().as_text().map(|s| &**s))
            .collect::<String>();
        clean(&own) == "成人内容提示" && visible(el)
    });
    if !heading && !links.any(|a| text(a) == "我已满 18 岁，进入") {
        return 0;
    }
    let terms = root
        .select(css!("body"))
        .next()
        .and_then(dom::rich_text)
        .unwrap_or_default();
    if terms.contains("已年满 18 周岁") && terms.contains("所在地区允许浏览此类内容")
    {
        2
    } else {
        1
    }
}

fn empty_marker(root: ElementRef<'_>, markers: &[&str]) -> bool {
    let body = dom::rich_text(root)
        .unwrap_or_default()
        .to_ascii_lowercase();
    markers.iter().any(|marker| body.contains(marker))
}

pub(in crate::video) fn cospie(input: &str, detail: bool) -> Option<Vec<u8>> {
    // Ops 190/191 receive UTF-8 text. A validated response URI cannot contain a literal LF.
    let (location, html) = input.split_once('\n')?;
    let page = Url::parse(location).ok()?;
    if page.origin().ascii_serialization() != "https://cospie.xyz" {
        return None;
    }
    let (expected, html) = if detail {
        html.split_once('\n')?
    } else {
        ("", html)
    };
    let doc = dom::document(html)?;
    let root = doc.root_element();
    let status = gate_status(root, &page);
    let mut out = Vec::new();
    if status != 0 {
        return Some(status.to_be_bytes().to_vec());
    }
    if detail {
        if !pattern!(r"^[1-9][0-9]*$").is_match(expected)
            || page.path() != format!("/watch/{expected}")
        {
            return Some(4_i32.to_be_bytes().to_vec());
        }
        let path = format!("/s/{expected}.mp4");
        let players: Vec<_> = root
            .select(css!("video[controls][src]"))
            .filter(|player| {
                player
                    .attr("src")
                    .and_then(|src| site_reference(&page, src))
                    .is_some_and(|url| url.path() == path)
            })
            .collect();
        if players.is_empty() {
            return Some(3_i32.to_be_bytes().to_vec());
        }
        put_int(&mut out, 0);
        put_text(&mut out, &first(root, css!("title")));
        put_int(&mut out, players.len() as i32);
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
            let Some(schema) = super::super::metadata::parse(script.trim().as_bytes()) else {
                continue;
            };
            if !schema.is_empty() {
                out.extend(schema);
                count += 1;
            }
        }
        out[offset..offset + 4].copy_from_slice(&count.to_be_bytes());
    } else {
        put_int(&mut out, 0);
        let recognized = root.select(css!(".grid")).next().is_some()
            || empty_marker(
                root,
                &[
                    "没有找到",
                    "沒有找到",
                    "找不到",
                    "无结果",
                    "無結果",
                    "暂无",
                    "暫無",
                    "no results",
                    "nothing found",
                ],
            );
        put_int(&mut out, recognized.into());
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

// The first matching detail is authoritative. Keep Angular's insertion order even
// when serde_json::Map sorts keys, and replace duplicate keys in place.
fn transfer_state(raw: &str) -> Option<Vec<Value>> {
    struct State;
    impl<'de> serde::de::Visitor<'de> for State {
        type Value = Vec<Value>;
        fn expecting(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
            f.write_str("Angular transfer state")
        }
        fn visit_map<A: serde::de::MapAccess<'de>>(
            self,
            mut map: A,
        ) -> Result<Vec<Value>, A::Error> {
            let mut keys = BTreeMap::new();
            let mut values = Vec::new();
            while let Some((key, value)) = map.next_entry::<String, Value>()? {
                let index = *keys.entry(key).or_insert(values.len());
                if index == values.len() {
                    values.push(value);
                } else {
                    values[index] = value;
                }
            }
            Ok(values)
        }
    }
    let mut decoder = serde_json::Deserializer::from_str(raw);
    let values = serde::Deserializer::deserialize_map(&mut decoder, State).ok()?;
    decoder.end().ok()?;
    Some(values)
}

pub(in crate::video) fn leak(mut r: Reader<'_>, detail: bool) -> Option<Vec<u8>> {
    let html = r.text()?;
    let expected = r.text()?;
    r.finish()?;
    let doc = dom::document(html)?;
    let root = doc.root_element();
    let mut out = Vec::new();
    put_text(
        &mut out,
        &attr(root.select(css!("base[href]")).next(), "href"),
    );
    if detail {
        let canonical = root.select(css!("link[rel=canonical i][href]")).next();
        put_int(&mut out, i32::from(canonical.is_some()));
        if let Some(link) = canonical {
            put_text(&mut out, link.attr("href")?);
        }
    } else if root.select(css!("app-medias-album")).next().is_none() {
        // Unrelated pages cannot be treated as empty even on search and tag routes.
        if root
            .select(css!("#ng-state, app-search, app-tag, app-models-album"))
            .next()
            .is_none()
            && !empty_marker(
                root,
                &[
                    "no results",
                    "no videos",
                    "nothing found",
                    "沒有找到",
                    "没有找到",
                    "找不到",
                    "暫無",
                    "暂无",
                ],
            )
        {
            put_int(&mut out, 7);
            return Some(out);
        }
        put_int(&mut out, 1);
        return Some(out);
    }
    let Some(script) = root.select(css!("script#ng-state")).next() else {
        put_int(&mut out, 2);
        return Some(out);
    };
    let Some(state) = transfer_state(&script.text().collect::<String>()) else {
        put_int(&mut out, 3);
        return Some(out);
    };
    let cards = root.select(css!("app-medias-album #scroller > a.media-content[href]"));
    let records: Vec<_> = if detail {
        let Some(record) = state
            .iter()
            .find(|row| id(row).as_deref() == Some(expected) && video(row))
        else {
            put_int(&mut out, 4);
            return Some(out);
        };
        put_int(&mut out, 0);
        let sources = root
            .select(css!(r#"video > source[type="video/mp4" i][src]"#))
            .filter_map(|el| el.attr("src"));
        emit_strings(&mut out, sources)?;
        put_text(
            &mut out,
            &clean(&attr(
                root.select(css!(r#"meta[property="og:title" i]"#)).next(),
                "content",
            )),
        );
        put_text(
            &mut out,
            &attr(
                root.select(css!(r#"meta[property="og:image" i]"#)).next(),
                "content",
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
        let records: Vec<_> = state
            .iter()
            .filter_map(|v| v.as_array().or_else(|| v["items"].as_array()))
            .flatten()
            .filter(|row| {
                row.get("is_video")
                    .is_some_and(|v| !v.is_array() && !v.is_object())
            })
            .collect();
        let has_cards = cards.clone().next().is_some();
        if has_cards && records.is_empty() {
            put_int(&mut out, 5);
            return Some(out);
        }
        // Only the host can tell whether a validated card joined a video record.
        put_int(
            &mut out,
            if has_cards && records.iter().any(|row| video(row)) {
                6
            } else {
                0
            },
        );
        records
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
    for node in cards {
        put_text(&mut out, node.attr("href")?);
        put_text(&mut out, &first(node, css!("p.media-title")));
        put_text(
            &mut out,
            &attr(
                node.select(css!(".thumbnail-container img[src]")).next(),
                "src",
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

    fn album(html: &str, expected: &str) -> Option<Vec<u8>> {
        let mut input = Vec::new();
        put_text(&mut input, html);
        put_text(&mut input, expected);
        leak(Reader(&input), !expected.is_empty())
    }

    #[test]
    fn root_base_and_raw_links_are_preserved_for_host_validation() {
        let html = r#"<base href="/"><app-medias-album><div id="scroller"><a class="media-content" href="author/item-1"></a></div></app-medias-album><script id="ng-state">{"a":[{"id":1,"is_video":false}]}</script>"#;
        for base in ["/", "https://other.test/"] {
            let bytes =
                album(&html.replace("href=\"/\"", &format!("href=\"{base}\"")), "").unwrap();
            let mut r = Reader(&bytes);
            assert_eq!(r.text(), Some(base));
            assert_eq!(r.int(), Some(0));
            assert_eq!(r.int(), Some(0));
            assert_eq!(r.text(), Some("author/item-1"));
        }
    }

    #[test]
    fn conflicting_records_are_omitted_and_titles_are_decoded() {
        let html = r#"<app-medias-album><div id="scroller"><a class="media-content" href="/a/b-2"><p class="media-title">A &amp; B</p></a></div></app-medias-album><script id="ng-state">{"a":[{"id":2,"is_video":true},{"id":2,"is_video":false}]}</script>"#;
        let mut input = Vec::new();
        put_text(&mut input, html);
        put_text(&mut input, "");
        let out = leak(Reader(&input), false).unwrap();
        let mut result = Reader(&out);
        assert_eq!(result.text(), Some(""));
        assert_eq!(result.int(), Some(6));
        assert_eq!(result.int(), Some(0));
        assert_eq!(result.text(), Some("/a/b-2"));
        assert_eq!(result.text(), Some("A & B"));
        assert_eq!(result.text(), Some(""));
    }

    #[test]
    fn gate_requires_visible_copy_and_a_single_matching_return_target() {
        let gate = "https://cospie.xyz/?q=test\n<h1>成人内容提示</h1><p>已年满 18 周岁，所在地区允许浏览此类内容</p><a href='/age?next=%2F%3Fq%3Dtest'>进入</a>";
        let status = |input: &str| Reader(&cospie(input, false).unwrap()).int().unwrap();
        assert_eq!(status(gate), 2);
        assert_eq!(status(&gate.replace("18", "21")), 1);
        for bad in [
            "//outside.invalid/age?next=/",
            "/age?next=/&amp;next=/",
            "/age?next=/?q=other",
            "/age?next=/#fragment",
        ] {
            assert_eq!(status(&gate.replace("/age?next=%2F%3Fq%3Dtest", bad)), 0);
        }
        assert_eq!(status(&gate.replace("<a ", "<a hidden ")), 0);
        assert_eq!(
            status("https://cospie.xyz/\n<a href='/age?next=/'>我已满&nbsp;18 岁，进入</a>"),
            1
        );
    }

    #[test]
    fn empty_listing_preserves_pagination_and_ignores_script_text() {
        for (body, expected) in [
            ("<div class=grid></div>", 1),
            ("找不到相关内容", 1),
            ("<script>暂无</script>", 0),
        ] {
            let frame = cospie(
                &format!("https://cospie.xyz/\n{body}<a href='/?page=2'>Next</a>"),
                false,
            )
            .unwrap();
            let mut r = Reader(&frame);
            assert_eq!((r.int(), r.int()), (Some(0), Some(expected)));
            assert_eq!(r.strings(), Some(vec!["/?page=2"]));
            r.finish().unwrap();
        }
    }

    #[test]
    fn detail_reports_missing_player_and_skips_invalid_optional_schema() {
        let page = "https://cospie.xyz/watch/3\n3\n";
        assert_eq!(Reader(&cospie(page, true).unwrap()).int(), Some(3));
        for src in ["/s/4.mp4", "https://outside.invalid/s/3.mp4", "/s/%33.mp4"] {
            let input = format!("{page}<video controls src='{src}'></video>");
            assert_eq!(Reader(&cospie(&input, true).unwrap()).int(), Some(3));
        }
        assert_eq!(
            Reader(&cospie("https://cospie.xyz/watch/4\n3\n", true).unwrap()).int(),
            Some(4)
        );
        let html = r#"<video controls src="/s/3.mp4"></video><script type="application/ld+json">{</script>
            <script type="application/ld+json">{"@type":"VideoObject","name":"Selected"}</script>"#;
        let bytes = cospie(&format!("{page}{html}"), true).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!((r.int(), r.text(), r.int()), (Some(0), Some(""), Some(1)));
        assert_eq!(
            (r.text(), r.text(), r.int()),
            (Some("/s/3.mp4"), Some(""), Some(1))
        );
        assert_eq!(
            (r.text(), r.text(), r.text()),
            (Some(""), Some(""), Some("Selected"))
        );
    }

    #[test]
    fn unrelated_leak_pages_keep_the_listing_and_detail_headers() {
        for html in [
            "<html>challenge</html>",
            "No media",
            "<script>No results</script>",
        ] {
            let listing = album(html, "").unwrap();
            let mut r = Reader(&listing);
            assert_eq!((r.text(), r.int()), (Some(""), Some(7)));
            r.finish().unwrap();

            let detail = album(html, "1").unwrap();
            let mut r = Reader(&detail);
            assert_eq!((r.text(), r.int(), r.int()), (Some(""), Some(0), Some(2)));
            r.finish().unwrap();
        }
    }

    #[test]
    fn leak_empty_shells_and_invalid_albums_are_distinct() {
        for (html, status) in [
            ("<app-search><app-models-album></app-models-album></app-search>",1),
            ("<app-tag></app-tag>",1), ("No Results",1),
            ("<app-medias-album></app-medias-album>",2),
            ("<app-medias-album></app-medias-album><script id=ng-state>[]</script>",3),
            ("<app-medias-album><div id=scroller><a class=media-content href='/a/b-1'></a></div></app-medias-album><script id=ng-state>{}</script>",5),
            ("<app-medias-album></app-medias-album><script id=ng-state>{}</script>",0),
        ] {
            let bytes = album(html, "").unwrap();
            let mut r = Reader(&bytes);
            assert_eq!((r.text(), r.int()), (Some(""), Some(status)));
            if status == 0 {
                assert_eq!(r.int(), Some(0));
            }
            r.finish().unwrap();
        }
    }

    #[test]
    fn leak_detail_preserves_canonical_source_and_first_matching_record() {
        let html = r#"<link rel=canonical href="/a/b-1"><video><source type="video/mp4" src="https://cdn.leakgallery.com/a.mp4"></video>
            <script id=ng-state>{"z":{"id":1,"is_video":true,"caption_title":"First"},"a":{"id":1,"is_video":true,"caption_title":"Second"}}</script>"#;
        for (id, status) in [("1", 0), ("2", 4)] {
            let bytes = album(html, id).unwrap();
            let mut r = Reader(&bytes);
            assert_eq!(
                (r.text(), r.int(), r.text(), r.int()),
                (Some(""), Some(1), Some("/a/b-1"), Some(status))
            );
            if status == 0 {
                assert_eq!(r.strings(), Some(vec!["https://cdn.leakgallery.com/a.mp4"]));
                assert_eq!(
                    (r.text(), r.text(), r.text()),
                    (Some(""), Some(""), Some(""))
                );
                assert_eq!((r.text(), r.text()), (Some("1"), Some("First")));
            }
        }
    }

    #[test]
    fn player_requires_controls_and_keeps_opaque_parameters() {
        let html =
            r#"<video src="/wrong"></video><video controls src="/s/3.mp4?x=%2F&amp;y=2"></video>"#;
        let out = cospie(&format!("https://cospie.xyz/watch/3\n3\n{html}"), true).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("/s/3.mp4?x=%2F&y=2"));
    }
}
