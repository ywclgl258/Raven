//! Public CopyManga and HotManga feeds. Authenticated responses, chapter access
//! enforcement and request headers remain on the host.
use super::catalog::{clean, primitive};
use super::*;
use serde_json::Value;
use std::collections::HashSet;

/// The public directory and its topic pages share the same card projection.
pub(super) fn topics(input: &[u8], directory: bool) -> Option<Vec<u8>> {
    use crate::dom::{css, document};
    let doc = document(std::str::from_utf8(input).ok()?)?;
    let (cards, label, link, prefix) = if directory {
        (
            css!(".specialContent.comic .specialContentImage"),
            css!(".specialContentImageSpan"),
            css!("a[href]"),
            "/topic/",
        )
    } else {
        (
            css!(".specialDetailItemHeader"),
            css!(".specialDetailItemHeaderContentName a[href]"),
            css!(".specialDetailItemHeaderContentName a[href]"),
            "/comic/",
        )
    };
    let mut out = Vec::new();
    let title = doc
        .select(css!("title"))
        .next()
        .and_then(inline_text)
        .unwrap_or_default();
    put_text(&mut out, title.split(" - ").next().unwrap_or_default());
    let mut seen = HashSet::new();
    for card in doc.select(cards) {
        let Some(slug) = card
            .select(link)
            .next()
            .and_then(|a| a.attr("href"))
            .and_then(|href| href.strip_prefix(prefix))
        else {
            continue;
        };
        if slug.is_empty()
            || !slug
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_'))
        {
            continue;
        }
        let Some(name) = card.select(label).next().and_then(inline_text) else {
            continue;
        };
        if name.is_empty() || !seen.insert(slug) {
            continue;
        }
        let cover = card
            .select(css!("img"))
            .next()
            .and_then(|img| img.attr("data-src").or_else(|| img.attr("src")))
            .unwrap_or_default();
        put_text(&mut out, slug);
        put_text(&mut out, &name);
        put_text(&mut out, cover);
    }
    Some(out)
}

#[test]
fn topic_excludes_unrelated_and_offsite_links() {
    let html = br#"<title>Series - Copy</title><a href="/comic/outside">Other</a>
        <div class="specialDetailItemHeader"><img data-src="pic">
        <p class="specialDetailItemHeaderContentName"><a href="/comic/book">Book</a></p></div>
        <div class="specialDetailItemHeader"><p class="specialDetailItemHeaderContentName">
        <a href="https://other.invalid/comic/hidden">Hidden</a></p></div>"#;
    let bytes = topics(html, false).unwrap();
    let mut r = Reader(&bytes);
    for value in ["Series", "book", "Book", "pic"] {
        assert_eq!(r.text(), Some(value));
    }
    assert_eq!(r.finish(), Some(()));
}

fn credited(entry: &Value) -> Option<(String, String)> {
    let name = primitive(&entry["name"]);
    if name.is_empty() {
        return None;
    }
    let slug = primitive(&entry["path_word"]);
    Some((if slug.is_empty() { name.clone() } else { slug }, name))
}

fn number(value: &Value) -> Option<i32> {
    primitive(value).parse().ok()
}

/// Decode the public response in one pass without projecting every row through
/// a second JVM JSON tree. A status from the API is a valid wire result.
pub(super) fn feed(input: &[u8], hot: bool, home: bool) -> Option<Vec<u8>> {
    // API errors always carry a message field, even when their code is -1.
    let rejected = || Some((-1_i32).to_be_bytes().to_vec());
    let Ok(root) = serde_json::from_slice::<Value>(input) else {
        return rejected();
    };
    let mut out = Vec::new();
    let status = match root.get("code") {
        Some(value) if !value.is_null() => match number(value) {
            Some(code) => code,
            None => return rejected(),
        },
        _ => 200,
    };

    put_int(&mut out, status);
    if status != 200 {
        put_text(&mut out, &primitive(&root["message"]));
        return Some(out);
    }
    let Some(result) = root["results"].as_object() else {
        return rejected();
    };
    if home {
        let keys = [
            "banners",
            if hot { "recs" } else { "recComics" },
            "rankDayComics",
            "newComics",
            "finishComics",
        ];
        let mut unfiltered_newest = None;
        for key in keys {
            let shelf = result.get(key).unwrap_or(&Value::Null);
            let rows = if hot && key == "newComics" {
                &[][..]
            } else {
                shelf
                    .as_array()
                    .or_else(|| shelf["list"].as_array())
                    .map(Vec::as_slice)
                    .unwrap_or_default()
            };
            let start = out.len();
            put_int(&mut out, 0);
            let count = write_rows(&mut out, rows, hot, !hot && key == "banners")?;
            out[start..start + 4].copy_from_slice(&count.to_be_bytes());
            if key == "newComics" && rows.len() != count as usize {
                unfiltered_newest = Some(i32::try_from(rows.len()).ok()?);
            }
        }
        // Preserve the original five-shelf format for ordinary responses. A
        // filtered preview still consumes all raw entries in update/newest.
        if let Some(raw_count) = unfiltered_newest {
            put_int(&mut out, raw_count);
        }
        return Some(out);
    }
    let Some(rows) = result.get("list").and_then(Value::as_array) else {
        return rejected();
    };
    for name in ["total", "offset"] {
        let value = result.get(name).and_then(number);
        put_int(&mut out, i32::from(value.is_some()));
        if let Some(n) = value {
            put_int(&mut out, n);
        }
    }
    put_int(&mut out, rows.len().try_into().ok()?);
    write_rows(&mut out, rows, hot, false)?;
    Some(out)
}

fn is_locked(v: &Value) -> bool {
    let s = primitive(v);
    s == "1" || s.eq_ignore_ascii_case("true")
}

fn write_rows(out: &mut Vec<u8>, rows: &[Value], hot: bool, banners: bool) -> Option<i32> {
    let mut count = 0;
    for raw in rows {
        if banners && number(&raw["type"]).is_some_and(|kind| kind != 1) {
            continue;
        }
        let raw = if banners { &raw["comic"] } else { raw };
        let comic = raw
            .get("comic")
            .filter(|obj| obj.is_object())
            .unwrap_or(raw);
        let slug = primitive(&comic["path_word"]);
        let name = primitive(&comic["name"]);
        if slug.is_empty() || name.is_empty() {
            continue;
        }
        count += 1;
        if hot {
            put_int(
                out,
                i32::from(is_locked(&raw["is_lock"]) || is_locked(&comic["is_lock"])),
            );
        }
        put_text(out, &primitive(&comic["cover"]));
        put_text(out, &slug);
        put_text(out, &name);
        put_text(out, &primitive(&comic["datetime_updated"]));
        let (author_id, author_name) = comic["author"]
            .as_array()
            .and_then(|authors| authors.iter().find_map(credited))
            .unwrap_or_default();
        put_text(out, &author_id);
        put_text(out, &author_name);
        let (badge, direction) = rank(
            number(&raw["sort"]).unwrap_or(-1),
            number(&raw["sort_last"]).unwrap_or(-1),
        );
        put_text(out, &badge);
        put_text(out, direction);
        let views = primitive(&comic["popular"])
            .parse::<i64>()
            .unwrap_or_default()
            .max(0);
        out.extend(views.to_be_bytes());
        let mut seen = HashSet::new();
        let start = out.len();
        put_int(out, 0);
        for key in ["theme", "females", "males"] {
            if let Some(values) = comic[key].as_array() {
                for (id, label) in values.iter().filter_map(credited) {
                    if seen.insert(id.clone()) {
                        put_text(out, &id);
                        put_text(out, &label);
                    }
                }
            }
        }
        out[start..start + 4].copy_from_slice(&(seen.len() as i32).to_be_bytes());
        if out.len() > crate::MAX_BYTES {
            return None;
        }
    }
    Some(count)
}

#[test]
fn home_accepts_object_and_array_shelves_without_mixing_sites() {
    let body = br#"{"code":200,"results":{
        "banners":[{"name":"direct","path_word":"x","is_lock":"TRUE"}],
        "recComics":{"list":[{"comic":{"name":"copy","path_word":"y"}}]},
        "newComics":[{"comic":{"name":"new","path_word":"n"}}]
    }}"#;
    let check = |op, counts: [i32; 5]| {
        let bytes = super::run(op, body).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(200));
        for n in counts {
            assert_eq!(r.int(), Some(n));
            for _ in 0..n {
                if op == 330 {
                    assert_eq!(r.int(), Some(1));
                }
                for _ in 0..8 {
                    r.text().unwrap();
                }
                assert_eq!(r.long(), Some(0));
                assert_eq!(r.int(), Some(0));
            }
        }
        r.finish().unwrap();
    };
    check(329, [0, 1, 0, 1, 0]);
    check(330, [1, 0, 0, 0, 0]);
}

#[test]
fn copy_home_filters_non_comic_banners_without_losing_the_update_position() {
    let body = br#"{"results":{
        "banners":[{"type":2,"comic":{"name":"ad","path_word":"skip"}},
                   {"type":"1","comic":{"name":"yes","path_word":"keep"}}],
        "newComics":{"list":[null,{"comic":{"name":"new","path_word":"n"}}]}
    }}"#;
    let bytes = super::run(329, body).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.int(), Some(200));
    for (index, count) in [1, 0, 0, 1, 0].into_iter().enumerate() {
        assert_eq!(r.int(), Some(count));
        if count > 0 {
            assert_eq!(r.text(), Some(""));
            assert_eq!(r.text(), Some(if index == 0 { "keep" } else { "n" }));
            for _ in 0..6 {
                r.text().unwrap();
            }
            assert_eq!(r.long(), Some(0));
            assert_eq!(r.int(), Some(0));
        }
    }
    assert_eq!(r.int(), Some(2));
    r.finish().unwrap();
}

#[test]
fn public_lists_distinguish_rejection_empty_and_negative_api_codes() {
    for op in [328, 398] {
        for body in [
            "",
            "<html>",
            "{",
            "[]",
            "{}",
            r#"{"code":"bad"}"#,
            r#"{"results":{"rows":[]}}"#,
            r#"{"results":{"list":{}}}"#,
        ] {
            assert_eq!(
                super::run(op, body.as_bytes()).unwrap(),
                (-1_i32).to_be_bytes()
            );
        }
        let bytes = super::run(op, br#"{"results":{"list":[]}}"#).unwrap();
        let mut r = Reader(&bytes);
        for n in [200, 0, 0, 0] {
            assert_eq!(r.int(), Some(n));
        }
        r.finish().unwrap();
        let bytes = super::run(op, br#"{"code":-1,"message":"denied"}"#).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(-1));
        assert_eq!(r.text(), Some("denied"));
        r.finish().unwrap();
    }
    for op in [329, 330] {
        for body in ["<html>", "{}", r#"{"code":"invalid"}"#] {
            assert_eq!(
                super::run(op, body.as_bytes()),
                Some((-1_i32).to_be_bytes().to_vec())
            );
        }
        let api_error = super::run(op, br#"{"code":-1,"message":"denied"}"#).unwrap();
        let mut r = Reader(&api_error);
        assert_eq!((r.int(), r.text()), (Some(-1), Some("denied")));
    }
}

#[test]
fn hot_list_lock_uses_wrapper_or_comic() {
    let body = br#"{"results":{"list":[{"comic":{"name":"a","path_word":"b","is_lock":1}}]}}"#;
    let bytes = super::run(328, body).unwrap();
    let mut r = Reader(&bytes);
    for n in [200, 0, 0, 1, 1] {
        assert_eq!(r.int(), Some(n));
    }
    assert_eq!(r.text(), Some(""));
    assert_eq!(r.text(), Some("b"));
}

#[test]
fn whole_feed_preserves_wrappers_ranking_and_tag_precedence() {
    let input = br#"{"code":"200","results":{"total":27,"offset":"3","list":[null,{"sort":2,"sort_last":6,"comic":{"name":"Title","path_word":"book","cover":"image","popular":7800000000,"author":[{},{"name":"A"}],"theme":[{"path_word":"id","name":"first"}],"males":[{"path_word":"id","name":"duplicate"}]}}]}}"#;
    let bytes = super::run(398, input).unwrap();
    let mut r = Reader(&bytes);
    for n in [200, 1, 27, 1, 3, 2] {
        assert_eq!(r.int(), Some(n));
    }
    for s in ["image", "book", "Title", "", "A", "A", "↑ 4 位", "上升"] {
        assert_eq!(r.text(), Some(s));
    }
    assert_eq!(r.long(), Some(7800000000));
    assert_eq!(r.int(), Some(1));
    assert_eq!(r.text(), Some("id"));
    assert_eq!(r.text(), Some("first"));
    r.finish().unwrap();
    assert!(feed(br#"{"results":{"list":[]}}"#, false, false).is_some());

    let error = feed(br#"{"code":401,"message":"expired"}"#, false, false).unwrap();
    let mut r = Reader(&error);
    assert_eq!(r.int(), Some(401));
    assert_eq!(r.text(), Some("expired"));
    r.finish().unwrap();
}
fn rank(now: i32, previous: i32) -> (String, &'static str) {
    if now <= 0 || previous < 0 {
        return (String::new(), "");
    }
    match previous - now {
        _ if previous == 0 => ("新上榜".into(), "新上榜"),
        n if n > 0 => (format!("↑ {n} 位"), "上升"),
        n if n < 0 => (format!("↓ {} 位", -n), "下降"),
        _ => ("持平".into(), "持平"),
    }
}

fn write_authors(out: &mut Vec<u8>, comic: &Value) {
    let authors: Vec<(String, String)> = comic["author"]
        .as_array()
        .map(|entries| entries.iter().filter_map(credited).collect())
        .unwrap_or_default();
    put_int(out, authors.len() as i32);
    for (id, name) in authors {
        put_text(out, &id);
        put_text(out, &name);
    }
}

fn write_tags(out: &mut Vec<u8>, comic: &Value) {
    let mut tags = Vec::new();
    let mut seen = HashSet::new();
    for key in ["theme", "females", "males"] {
        if let Some(values) = comic[key].as_array() {
            for (id, name) in values.iter().filter_map(credited) {
                if seen.insert(id.clone()) {
                    tags.push((id, name));
                }
            }
        }
    }
    put_int(out, tags.len() as i32);
    for (id, name) in tags {
        put_text(out, &id);
        put_text(out, &name);
    }
}

/// Raw JSON comic object -> metadata frame. The host sends the object as-is.
pub(super) fn metadata(input: &[u8]) -> Option<Vec<u8>> {
    let comic: Value = serde_json::from_slice(input).ok()?;
    if !comic.is_object() {
        return None;
    }
    let region = primitive(&comic["region"]["display"]);
    let status = primitive(&comic["status"]["display"]);
    let restriction = primitive(&comic["restrict"]["display"]);
    let raw_alias = primitive(&comic["alias"]);
    let alias = (!raw_alias.is_empty()).then(|| clean(&raw_alias));
    let brief = clean(&primitive(&comic["brief"]));
    let mut description = [region.as_str(), status.as_str(), restriction.as_str()]
        .into_iter()
        .filter(|s| !s.is_empty())
        .collect::<Vec<_>>()
        .join(" · ");
    if let Some(alias) = alias {
        if !description.is_empty() {
            description.push('\n');
        }
        description.push_str("别名：");
        description.push_str(&alias);
    }
    if !brief.is_empty() {
        if !description.is_empty() {
            description.push_str("\n\n");
        }
        description.push_str(&brief);
    }
    let mut out = Vec::new();
    put_text(&mut out, &description);
    put_text(&mut out, &region);
    put_text(&mut out, &status);
    for value in [
        primitive(&comic["datetime_updated"]),
        primitive(&comic["uuid"]),
        primitive(&comic["last_chapter"]["name"]),
    ] {
        put_text(&mut out, &value);
    }
    out.extend(
        primitive(&comic["popular"])
            .parse::<i64>()
            .unwrap_or_default()
            .max(0)
            .to_be_bytes(),
    );
    write_authors(&mut out, &comic);
    write_tags(&mut out, &comic);
    Some(out)
}

/// Raw JSON row array -> summary frame, sharing the feed row projection.
pub(super) fn summaries(input: &[u8]) -> Option<Vec<u8>> {
    let rows: Value = serde_json::from_slice(input).ok()?;
    let rows = rows.as_array()?;
    let mut out = Vec::new();
    write_rows(&mut out, rows, true, false)?;
    Some(out)
}

pub(super) fn chapters(input: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(input);
    let offset = r.int()?;
    let page_size = r.int()?;
    let previous_total = r.int()?;
    let reported_total = r.int()?;
    let body = r.text()?;
    r.finish()?;
    Some(
        chapter_page(body, offset, page_size, previous_total.max(reported_total))
            .unwrap_or_default(),
    )
}

fn chapter_page(body: &str, offset: i32, page_size: i32, total: i32) -> Option<Vec<u8>> {
    let rows: Value = serde_json::from_str(body).ok()?;
    let rows = rows.as_array()?;
    let count = rows.len();
    let next = offset.checked_add(i32::try_from(count).ok()?)?;
    let done = if total >= 0 {
        next >= total
    } else {
        count < usize::try_from(page_size).ok()?
    };
    let mut out = Vec::new();
    put_int(&mut out, total);
    put_int(&mut out, next);
    put_int(&mut out, i32::from(done));
    let mut unique = HashSet::new();
    for row in rows {
        let id = primitive(&row["uuid"]);
        let name = primitive(&row["name"]);
        let created = primitive(&row["datetime_created"]);
        if id.is_empty() {
            return None;
        }
        if unique.insert(id.clone()) {
            put_text(&mut out, &id);
            put_text(&mut out, if name.is_empty() { &id } else { &name });
            put_text(&mut out, &created);
            put_int(&mut out, i32::from(is_locked(&row["is_lock"])));
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn rank_first_author_and_tag_deduplication_are_stable() {
        let input = br#"[{"sort":2,"sort_last":5,"comic":{
            "name":" Book ","path_word":" slug ","cover":" https://img.example/c.jpg ",
            "popular":8000000000,"datetime_updated":"date","is_lock":"TRUE",
            "author":[{},{"name":"A"}],
            "theme":[{"name":"Fantasy","path_word":"one"}],
            "females":[{"name":"Other","path_word":"one"}],
            "males":[{"name":"Second"}]}}]"#;
        let bytes = super::run(376, input).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("https://img.example/c.jpg"));
        for field in ["slug", "Book", "date", "A", "A", "↑ 3 位", "上升"] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.long(), Some(8_000_000_000));
        assert_eq!(r.int(), Some(2));
        for field in ["one", "Fantasy", "Second", "Second"] {
            assert_eq!(r.text(), Some(field));
        }
        assert!(r.finish().is_some());
        assert!(super::run(376, br#"{"not":"an array"}"#).is_none());
    }
    #[test]
    fn metadata_reads_the_raw_comic_object_without_a_host_packet() {
        let input = r#"{"alias":" 别名 ","brief":"简介 \u200b 文本","region":{"display":"地区"},
            "status":{"display":"完结"},"restrict":"非对象","datetime_updated":"2026-12-08",
            "uuid":"u-1","last_chapter":{"name":"最终话"},"popular":7000000000,
            "author":[{"name":"甲","path_word":"a1"},{"name":""},{"name":"乙"}],
            "theme":[{"name":"奇幻","path_word":"qihuan"}],
            "females":[{"name":"后","path_word":"qihuan"}],
            "males":[{"name":"男"}]}"#;
        let bytes = super::run(381, input.as_bytes()).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some("地区 · 完结\n别名：别名\n\n简介 文本"));
        for field in ["地区", "完结", "2026-12-08", "u-1", "最终话"] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.long(), Some(7_000_000_000));
        assert_eq!(r.int(), Some(2));
        for field in ["a1", "甲", "乙", "乙"] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.int(), Some(2));
        for field in ["qihuan", "奇幻", "男", "男"] {
            assert_eq!(r.text(), Some(field));
        }
        assert!(r.finish().is_some());
        assert!(super::run(381, b"[]").is_none());
    }
    #[test]
    fn chapters_use_raw_count_keep_prior_total_and_first_title() {
        let rows = r#"[{"uuid":" 42 ","name":"","datetime_created":" date ","is_lock":1},
            {"uuid":"42","name":"Second"},{"uuid":"43","name":"Third"}]"#;
        let mut input = Vec::new();
        for n in [10, 100, 20, -1] {
            put_int(&mut input, n);
        }
        put_text(&mut input, rows);
        let bytes = chapters(&input).unwrap();
        let mut r = Reader(&bytes);
        for n in [20, 13, 0] {
            assert_eq!(r.int(), Some(n));
        }
        // Duplicate uuid "42" is dropped; a blank title falls back to the uuid.
        for s in ["42", "42", "date"] {
            assert_eq!(r.text(), Some(s));
        }
        assert_eq!(r.int(), Some(1));
        for s in ["43", "Third", ""] {
            assert_eq!(r.text(), Some(s));
        }
        assert_eq!(r.int(), Some(0));
        assert!(r.finish().is_some());
        let mut missing_id = Vec::new();
        for n in [0, 100, -1, -1] {
            put_int(&mut missing_id, n);
        }
        put_text(&mut missing_id, r#"[{"name":"no id"}]"#);
        assert_eq!(chapters(&missing_id), Some(Vec::new()));
    }
}
