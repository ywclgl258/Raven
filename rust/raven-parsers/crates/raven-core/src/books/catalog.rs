//! Parse complete, public list responses before Kotlin builds a JSON tree.
//! For 351, 352, 354 and 385 a zero-byte frame rejects the response. Valid results always have a header.
use super::*;
use serde_json::{json, Value};
use std::collections::HashSet;

pub(super) fn primitive(value: &Value) -> String {
    match value {
        Value::String(s) => s.trim().to_owned(),
        Value::Bool(b) => b.to_string(),
        Value::Number(n) => n.to_string(),
        _ => String::new(),
    }
}

pub(super) fn field(row: &Value, names: &[&str]) -> String {
    names
        .iter()
        .filter_map(|n| row.get(n))
        .map(primitive)
        .find(|s| !s.is_empty())
        .unwrap_or_default()
}

fn number(value: &Value) -> Option<i64> {
    value.as_i64().or_else(|| value.as_str()?.parse().ok())
}

fn int(value: &Value) -> Option<i32> {
    number(value)?.try_into().ok()
}

fn positive(out: &mut Vec<u8>, value: Option<i64>) {
    out.extend_from_slice(&value.unwrap_or_default().max(0).to_be_bytes());
}

fn manwa_payload(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let section = r.text()?;
    let popular = r.int()? != 0 || section == "popular";
    let page = r.int()?;
    let size = r.int()?;
    let tag = r.text()?;
    r.finish()?;
    let status = match section {
        "ongoing" => 1,
        "completed" => 2,
        _ => 0,
    };
    let area = match section {
        "area_kr" => 1,
        "area_jp" => 2,
        "area_cn" => 3,
        _ => 0,
    };
    let body = json!({
        "page":{"page":page,"pageSize":size},
        "category":"comic","sort":if popular {1} else {2},
        "comic":{"status":status,"areaId":area,"tag":tag,"typeId":1,"level":0,"day":0},
        "video":{},"novel":{}
    });
    let mut out = Vec::new();
    put_int(
        &mut out,
        (popular || status != 0 || area != 0 || !tag.trim().is_empty()).into(),
    );
    put_text(&mut out, &body.to_string());
    Some(out)
}

fn manwa_status(row: &Value) -> String {
    match int(&row["status"]) {
        Some(1) => "连载中".to_owned(),
        Some(2) => "已完结".to_owned(),
        _ => field(row, &["status"]),
    }
}

fn manwa_cards(data: &Value, search: bool) -> Option<Vec<u8>> {
    if !data.is_object() {
        return None;
    }
    let mut out = Vec::new();
    let total = int(&data["total"]).unwrap_or(-1);
    if total < 0 && !data["total"].is_null() {
        return None;
    }
    put_int(&mut out, total);
    write_manwa_cards(data.get("list")?.as_array()?, search, &mut out);
    Some(out)
}

fn write_manwa_cards(rows: &[Value], search: bool, out: &mut Vec<u8>) {
    for row in rows {
        if !row.is_object() {
            continue;
        }
        let title = field(row, &["title"]);
        if title.is_empty() {
            continue;
        }
        let id = int(&row["id"]).map(|id| id.to_string()).unwrap_or_default();
        let path = field(row, &["url"]);
        if id.is_empty() && path.is_empty() {
            continue;
        }
        let cover = if search {
            field(row, &["cover", "pic"])
        } else {
            field(row, &["pic", "cover"])
        };
        for value in [
            id,
            path,
            title,
            cover,
            field(row, &["author"]),
            field(row, &["tags"]),
            manwa_status(row),
        ] {
            put_text(out, &value);
        }
        if !search {
            put_text(
                out,
                &field(row, &["updateTime", "updatedAt", "lastUpdateTime"]),
            );
            positive(out, number(&row["tHits"]));
            positive(out, number(&row["collection"]));
        }
    }
}

pub(super) use crate::sites::clean_text as clean;

fn manwa_detail(data: &Value) -> Option<Vec<u8>> {
    data.as_object()?;
    let mut out = Vec::new();
    let status = manwa_status(data);
    let views = number(&data["tHits"]).filter(|n| *n > 0);
    let likes = number(&data["collection"]).filter(|n| *n > 0);
    let status = clean(&status);
    let stats = [
        (!status.is_empty()).then_some(status.clone()),
        views.map(|v| format!("阅读 {v}")),
        likes.map(|v| format!("收藏 {v}")),
    ]
    .into_iter()
    .flatten()
    .collect::<Vec<_>>()
    .join(" · ");
    let alias = clean(&field(data, &["alias"]));
    let intro = clean(&field(data, &["intro", "description"]));
    let mut description = stats;
    if !alias.is_empty() {
        if !description.is_empty() {
            description.push('\n');
        }
        description.push_str("别名：");
        description.push_str(&alias);
    }
    if !intro.is_empty() {
        if !description.is_empty() {
            description.push_str("\n\n");
        }
        description.push_str(&intro);
    }
    for value in [
        field(data, &["title"]),
        field(data, &["cover", "pic"]),
        status,
        field(data, &["updateTime", "updatedAt", "lastUpdateTime"]),
        description,
    ] {
        put_text(&mut out, &value);
    }
    positive(&mut out, views);
    positive(&mut out, likes);
    let author = field(data, &["author"]);
    let authors = author
        .split([',', '、', '/'])
        .map(clean)
        .filter(|s| !s.is_empty())
        .collect::<Vec<_>>();
    put_int(&mut out, authors.len() as i32);
    for author in authors {
        put_text(&mut out, &author);
    }
    let labels = field(data, &["tags"]);
    let mut seen = HashSet::new();
    let tags = labels
        .split([',', '，', ' '])
        .map(clean)
        .filter(|s| !s.is_empty() && seen.insert(s.clone()))
        .collect::<Vec<_>>();
    put_int(&mut out, tags.len() as i32);
    for tag in tags {
        put_text(&mut out, &tag);
    }
    if let Some(related) = ["recommends", "related", "guessYouLike"]
        .iter()
        .find_map(|key| data.get(*key)?.as_array())
    {
        write_manwa_cards(related, false, &mut out);
    }
    Some(out)
}

pub(super) fn manwa_html(mut input: Reader<'_>) -> Option<Vec<u8>> {
    use crate::dom::css;
    use scraper::ElementRef;
    let next = input.int()?.checked_add(1)?;
    let doc = crate::dom::document(input.text()?)?;
    input.finish()?;
    let next_marker = format!("page={next}");
    let has_more = doc
        .select(css!(r#"a[href*="page=" i], li.next:not(.disabled)"#))
        .any(|el| {
            el.value().name().eq_ignore_ascii_case("li")
                || el
                    .attr("href")
                    .is_some_and(|href| href.to_ascii_lowercase().contains(&next_marker))
        });
    let image = css!("img");
    let heading = css!("h3, h4, p, .title, .name");
    let mut out = Vec::new();
    put_int(&mut out, has_more.into());
    // An image may be adjacent to a title link. Avoid rescanning one parent for every link.
    let mut adjacent = std::collections::HashMap::new();
    for anchor in doc.select(css!(r#"a[href*="/comic/" i]"#)) {
        let img = anchor.select(image).next().or_else(|| {
            let parent = anchor.parent().and_then(ElementRef::wrap)?;
            *adjacent
                .entry(parent.id())
                .or_insert_with(|| parent.select(image).next())
        });
        let cover = img
            .and_then(|node| {
                ["data-src", "data-original", "src"]
                    .iter()
                    .find_map(|key| node.attr(key).filter(|s| !s.trim().is_empty()))
            })
            .unwrap_or_default();
        let title = match anchor.attr("title").filter(|s| !s.trim().is_empty()) {
            Some(s) => s.to_owned(),
            None => inline_text(if heading.matches(&anchor) {
                anchor
            } else {
                anchor.select(heading).next().unwrap_or(anchor)
            })?,
        };
        put_text(&mut out, anchor.attr("href")?);
        put_text(&mut out, &title);
        put_text(&mut out, cover);
        if out.len() > crate::MAX_BYTES {
            return None;
        }
    }
    Some(out)
}

fn manwa_images(data: &Value) -> Option<Vec<u8>> {
    data.as_object()?;
    let mut out = Vec::new();
    put_int(
        &mut out,
        int(&data["pagination"]["totalPages"]).unwrap_or(1),
    );
    if let Some(images) = data["images"].as_array() {
        for image in images {
            let url = field(image, &["url"]);
            if url.is_empty() {
                // Never expose a partial chapter to the cache; preserve the
                // page count while asking the host to retry the entire page.
                out.truncate(4);
                break;
            }
            put_text(&mut out, &url);
        }
    }
    Some(out)
}

fn manwa_chapters(data: &Value) -> Option<Vec<u8>> {
    let list = data
        .as_array()
        .or_else(|| data["list"].as_array())
        .or_else(|| data["chapters"].as_array())?;
    let mut chapters = Vec::new();
    for row in list {
        if !row.is_object() {
            continue;
        }
        let id = int(&row["id"])
            .map(|n| n.to_string())
            .unwrap_or_else(|| field(row, &["id"]));
        if id.is_empty() {
            continue;
        }
        let name = field(row, &["title", "name"]);
        let sort = field(row, &["sortId"]);
        let order = if sort.is_empty() {
            f64::MAX
        } else {
            let value = sort.parse::<f64>().ok()?;
            if !value.is_finite() {
                return None;
            }
            value
        };
        let date = field(row, &["createTime", "updateTime", "updatedAt"]);
        chapters.push((id, name, order, date));
    }
    chapters.sort_by(|a, b| a.2.total_cmp(&b.2));
    let mut ids = HashSet::new();
    let mut out = Vec::new();
    for (id, name, order, date) in &chapters {
        if !ids.insert(id) {
            continue;
        }
        put_text(&mut out, id);
        if name.is_empty() {
            put_text(&mut out, &format!("章节 {id}"));
        } else {
            put_text(&mut out, name);
        }
        out.extend_from_slice(&order.to_be_bytes());
        put_text(&mut out, date);
    }
    Some(out)
}

fn hip_author(row: &Value, out: &mut Vec<u8>) {
    let raw = ["author", "authors", "author_names"]
        .iter()
        .find_map(|name| row.get(name));
    let names = match raw {
        Some(Value::Array(names)) => names.as_slice(),
        Some(value) => std::slice::from_ref(value),
        None => &[],
    };
    put_int(out, names.len() as i32);
    for name in names {
        let name = if name.is_object() {
            field(name, &["name"])
        } else {
            primitive(name)
        };
        put_text(out, &name);
    }
}

fn hip_tags(row: &Value, out: &mut Vec<u8>) {
    let index = out.len();
    let mut n = 0i32;
    put_int(out, 0);
    let mut push = |key: &str, name: &str| {
        let name = name.trim();
        if name.is_empty() {
            return;
        }
        put_text(out, if key.is_empty() { name } else { key.trim() });
        put_text(out, name);
        n += 1;
    };
    for key in ["tags", "genres", "categories", "category", "themes"] {
        match &row[key] {
            Value::Array(list) => {
                for tag in list {
                    if tag.is_object() {
                        push(
                            &field(tag, &["slug", "path_word"]),
                            &field(tag, &["name", "title", "label"]),
                        );
                    } else {
                        let name = primitive(tag);
                        push(&name, &name);
                    }
                }
            }
            value => {
                for token in primitive(value).split([',', '，', '/', '|']) {
                    push(token, token);
                }
            }
        }
    }
    out[index..index + 4].copy_from_slice(&n.to_be_bytes());
}

fn hip_cards(kind: i32, data: &Value) -> Option<Vec<u8>> {
    let search = kind == 355;
    let list = if search {
        data["data"]
            .as_array()
            .or_else(|| data["items"].as_array())?
    } else {
        data["items"].as_array()?
    };
    let mut out = Vec::new();
    for key in ["page", "total_pages", "total"] {
        let n = int(&data[key]).unwrap_or(-1);
        if n < 0 && !data[key].is_null() {
            return None;
        }
        put_int(&mut out, n);
    }
    put_int(
        &mut out,
        match primitive(&data["has_more"]).as_str() {
            "true" => 1,
            "false" => 0,
            _ => -1,
        },
    );
    put_int(&mut out, list.len() as i32);
    for row in list {
        if !row.is_object() {
            continue;
        }
        let mid = if search {
            field(row, &["id", "mid"])
        } else {
            field(row, &["mid"])
        };
        let title = field(row, &["title"]);
        if mid.is_empty() || title.is_empty() {
            continue;
        }
        for value in [
            mid,
            title,
            field(row, &["vertical_image_url", "cover_image_url", "cover_url"]),
            field(row, &["updated_at", "last_update"]),
        ] {
            put_text(&mut out, &value);
        }
        positive(
            &mut out,
            number(&row["views"]).or_else(|| number(&row["stats"]["views"])),
        );
        positive(&mut out, number(&row["stats"]["likes"]));
        hip_author(row, &mut out);
        hip_tags(row, &mut out);
    }
    Some(out)
}

pub fn run(kind: i32, input: &[u8]) -> Option<Vec<u8>> {
    if kind == 350 {
        return manwa_payload(Reader(input));
    }
    let result = parse_response(kind, input);
    match kind {
        351 | 352 | 354 | 385 => Some(result.unwrap_or_default()),
        _ => result,
    }
}

fn parse_response(kind: i32, input: &[u8]) -> Option<Vec<u8>> {
    let root: Value = serde_json::from_slice(input).ok()?;
    if !root["code"].is_null() && int(&root["code"]) != Some(200) {
        return None;
    }
    let data = root.get("data")?;
    match kind {
        351 | 352 => manwa_cards(data, kind == 352),
        353 => manwa_chapters(data),
        354..=356 => hip_cards(kind, data),
        385 => manwa_detail(data),
        386 => manwa_images(data),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn category_payload_escapes_tags_without_switching_filters() {
        let mut data = Vec::new();
        put_text(&mut data, "area_jp");
        for n in [0, 3, 20] {
            put_int(&mut data, n);
        }
        put_text(&mut data, "x\"y");
        let bytes = run(350, &data).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(1));
        let body: Value = serde_json::from_str(r.text().unwrap()).unwrap();
        assert_eq!(body["page"]["page"], 3);
        assert_eq!(body["comic"]["areaId"], 2);
        assert_eq!(body["comic"]["tag"], "x\"y");
    }

    #[test]
    fn category_and_search_cover_precedence() {
        let data=br#"{"code":"200","data":{"total":21,"list":[null,{"title":"title","id":2,"pic":"pic","cover":"cover","status":1,"tHits":"123"}]}}"#;
        for (op, cover) in [(351, "pic"), (352, "cover")] {
            let bytes = run(op, data).unwrap();
            let mut r = Reader(&bytes);
            assert_eq!(r.int(), Some(21));
            for value in ["2", "", "title", cover, "", "", "连载中"] {
                assert_eq!(r.text(), Some(value));
            }
            if op == 351 {
                assert_eq!(r.text(), Some(""));
                assert_eq!(r.long(), Some(123));
                assert_eq!(r.long(), Some(0));
            }
            assert_eq!(r.finish(), Some(()));
        }
        assert_eq!(
            run(351, br#"{"code":403,"data":{"list":[]}}"#),
            Some(Vec::new())
        );
    }

    #[test]
    fn manwa_html_uses_sibling_image_and_next_page() {
        let mut req = Vec::new();
        put_int(&mut req, 1);
        put_text(
            &mut req,
            r#"<div><img data-original="/img"><a href="/comic/11"><h3>Test</h3></a></div><a href="?page=2">Next</a>"#,
        );
        let bytes = manwa_html(Reader(&req)).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(1));
        for value in ["/comic/11", "Test", "/img"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn manwa_detail_and_pages_reject_errors_and_never_publish_partial_lists() {
        for body in ["<html>", r#"{"code":403,"data":{}}"#, r#"{"data":[]}"#] {
            for op in [351, 352, 354, 385] {
                assert_eq!(run(op, body.as_bytes()), Some(Vec::new()));
            }
            assert!(run(386, body.as_bytes()).is_none());
        }
        let rows = run(
            386,
            br#"{"data":{"images":[{"url":"first"},{"url":"second"}]}}"#,
        )
        .unwrap();
        let mut r = Reader(&rows);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("first"));
        assert_eq!(r.text(), Some("second"));
        assert_eq!(r.finish(), Some(()));
        let rows = run(
            386,
            br#"{"data":{"images":[{"url":"first"},{}],"pagination":{"totalPages":3}}}"#,
        )
        .unwrap();
        assert_eq!(rows, 3_i32.to_be_bytes());
    }

    #[test]
    fn serial_chapters_sort_before_removing_duplicates() {
        let bytes=run(353,br#"{"data":{"chapters":[{"id":12,"sortId":2},{"id":"12","sortId":1,"name":"winner"},{"id":"X"}]}}"#).unwrap();
        let mut r = Reader(&bytes);
        for (id, name, order) in [("12", "winner", 1.0), ("X", "章节 X", f64::MAX)] {
            assert_eq!(r.text(), Some(id));
            assert_eq!(r.text(), Some(name));
            assert_eq!(r.long(), Some(order.to_bits() as i64));
            assert_eq!(r.text(), Some(""));
        }
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn hip_search_preserves_mixed_tags_authors_and_paging() {
        let bytes=run(355,br#"{"data":{"data":[{"id":"new","mid":"old","title":"t","stats":{"views":2,"likes":3},"authors":["",{"name":"a"}],"tags":[{"slug":"s","label":"z"}],"themes":"a|b"}],"has_more":true}}"#).unwrap();
        let mut r = Reader(&bytes);
        for n in [-1, -1, -1, 1, 1] {
            assert_eq!(r.int(), Some(n));
        }
        for s in ["new", "t", "", ""] {
            assert_eq!(r.text(), Some(s));
        }
        assert_eq!(r.long(), Some(2));
        assert_eq!(r.long(), Some(3));
        assert_eq!(r.int(), Some(2));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.text(), Some("a"));
        assert_eq!(r.int(), Some(3));
        for s in ["s", "z", "a", "a", "b", "b"] {
            assert_eq!(r.text(), Some(s));
        }
        assert_eq!(r.finish(), Some(()));
        assert_eq!(run(354, br#"{"data":{"page":2}}"#), Some(Vec::new()));
    }
}
