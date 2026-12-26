//! Comic catalog, search, and novel parsing. EPUB uses a local ZIP index.
use crate::{
    put_int, put_text,
    wire::{indices, Reader},
};
use regex::Regex;
use std::sync::LazyLock;
mod baozi;
mod catalog;
mod chapters;
mod copy_feed;
mod copy_hot;
mod copy_novel;
mod eh;
#[cfg(not(target_arch = "wasm32"))]
pub(crate) mod epub;
mod feeds;
mod guazi;
mod hipmh_work;
mod hitomi_info;
mod jm_chapter;
mod jm_feed;
mod linovelib_nav;
mod local;
mod nhentai;
mod query;
mod wnacg;

pub fn run(kind: i32, input: &[u8]) -> Option<Vec<u8>> {
    match kind {
        300 => group_volume(input),
        301 => paragraphs(Reader(input)),
        302 => image_order(input),
        303..=306 => chapters::run(kind, Reader(input)),
        307 => eh::page_image(Reader(input)),
        308 => eh::favorite_form(Reader(input)),
        309 => eh::favorite_folders(Reader(input)),
        310 | 311 => query::combine(kind == 311, Reader(input)),
        312 => crate::hitomi::routing(std::str::from_utf8(input).ok()?),
        313 => crate::hitomi::terms(Reader(input)),
        314 => feeds::jmcomic(Reader(input)),
        315 => feeds::wnacg(Reader(input)),
        316 => crate::linovelib::fragment(input),
        317 => crate::linovelib::ranking(Reader(input)),
        320 => crate::linovelib::detail(input),
        321 => wnacg::cards(input),
        322 => copy_novel::volume(input),
        323 => copy_novel::line_index(input),
        324 => wnacg::legacy(input),
        325 => crate::linovelib::top_request(Reader(input)),
        326 => copy_novel::requests(Reader(input)),
        327 => baozi::stitch(Reader(input)),
        328 => copy_hot::feed(input, true, false),
        329 | 330 => copy_hot::feed(input, kind == 330, true),
        331 => hitomi_info::pages(Reader(input)),
        332 => linovelib_nav::step(Reader(input)),
        333 => copy_feed::configuration(input),
        334 => copy_novel::selected_chapter(Reader(input)),
        335 => copy_feed::next_offset(Reader(input)),
        336 => hipmh_work::random_count(input),
        337 => copy_hot::topics(input, false),
        338 => hipmh_work::explore(input),
        339 => copy_hot::topics(input, true),
        340 | 342 => local::txt(input, kind == 340),
        341 | 343 => local::html(input, kind == 341),
        350..=356 => catalog::run(kind, input),
        357..=360 => baozi::run(kind, input),
        361 | 362 => copy_novel::catalog(input, kind == 362),
        363 => guazi::listing(Reader(input)),
        364 => guazi::chapters(input),
        365 => guazi::chapter_page(input),
        366 | 367 => nhentai::parse(input, kind == 367),
        368 => hitomi_info::gallery(input),
        369 => wnacg::detail(input),
        370 => wnacg::slides(input),
        371 => hipmh_work::parse(input),
        372 => jm_feed::listing(Reader(input)),
        373 => eh::listing(Reader(input)),
        374 => eh::taxonomy(Reader(input)),
        375 => eh::previews(Reader(input)),
        376 => copy_hot::summaries(input),
        377 => copy_hot::chapters(input),
        378 => jm_feed::album(Reader(input)),
        379 => copy_novel::book(Reader(input)),
        380 => copy_feed::browse(Reader(input)),
        381 => copy_hot::metadata(input),
        382 => copy_feed::search(Reader(input)),
        383 => query::gallery_route(Reader(input)),
        384 => eh::detail(Reader(input)),
        385 | 386 => catalog::run(kind, input),
        387 => guazi::detail(input),
        388 => feeds::guazi(Reader(input)),
        389 => query::nhentai_route(Reader(input)),
        390 => feeds::hipmh(Reader(input)),
        391 => hipmh_work::archive(Reader(input)),
        392 => catalog::manwa_html(Reader(input)),
        393 => eh::comments(Reader(input)),
        394 => nhentai::comments(Reader(input)),
        395 => jm_chapter::parse(input),
        396 => jm_feed::album_page(Reader(input)),
        397 => copy_feed::host_order(Reader(input)),
        398 => copy_hot::feed(input, false, false),
        399 => copy_novel::search_page(Reader(input)),
        _ => None,
    }
}

use crate::dom::rich_text as inline_text;

fn chapter_label<'a>(name: &'a str, volume: &str) -> &'a str {
    let title = name.trim();
    if !volume.is_empty() {
        if let Some(rest) = title.strip_prefix(volume) {
            if rest.starts_with(|c: char| c.is_whitespace() || matches!(c, '·' | '・' | '：' | ':'))
            {
                return rest.trim();
            }
        }
    }
    title
}

// Preserve the original row index for deep links and retain the first row's
// title even if its illustration is rejected. Unknown rows break image groups.
// The raw volume JSON is read here so the host no longer extracts entry fields.
pub(super) fn volume_groups(
    volume: &serde_json::Value,
    mut emit: impl FnMut(i32, &str, &[String]),
) -> Option<()> {
    let id = catalog::primitive(&volume["id"]);
    let cleaned = crate::sites::clean_text(&catalog::primitive(&volume["name"]));
    let name = if cleaned.is_empty() {
        format!("第 {id} 卷")
    } else {
        cleaned
    };
    let entries: Vec<(i32, String, String)> = volume["contents"]
        .as_array()
        .map(|contents| {
            contents
                .iter()
                .map(|entry| {
                    (
                        catalog::primitive(&entry["content_type"])
                            .parse::<i32>()
                            .unwrap_or(0),
                        crate::sites::clean_text(&catalog::primitive(&entry["name"])),
                        catalog::primitive(&entry["content"]),
                    )
                })
                .collect()
        })
        .unwrap_or_default();
    let mut i = 0;
    let mut ordinal = 0;
    while i < entries.len() {
        let start = i;
        let (kind, raw, _) = &entries[i];
        let title = chapter_label(raw, &name);
        if *kind == 1 {
            ordinal += 1;
            if title.is_empty() {
                emit(i as i32, &format!("第{ordinal}章"), &[]);
            } else {
                emit(i as i32, title, &[]);
            }
            i += 1;
        } else if *kind == 2 {
            let mut urls = Vec::new();
            while i < entries.len() && entries[i].0 == 2 {
                let url = entries[i].2.trim();
                if url
                    .get(..7)
                    .is_some_and(|s| s.eq_ignore_ascii_case("http://"))
                {
                    urls.push(format!("https://{}", &url[7..]));
                } else if url.starts_with("https://") {
                    urls.push(url.to_owned());
                }
                i += 1;
            }
            if urls.is_empty() {
                continue;
            }
            if urls.len() == 1 {
                emit(
                    start as i32,
                    if title.is_empty() { "插图" } else { title },
                    &urls,
                );
            } else {
                emit(start as i32, &format!("插图 ({}P)", urls.len()), &urls);
            }
        } else {
            i += 1;
        }
    }
    Some(())
}

fn write_group(out: &mut Vec<u8>, index: i32, title: &str, urls: &[String]) {
    put_int(out, index);
    put_int(out, urls.len() as i32);
    put_text(out, title);
    for url in urls {
        put_text(out, url);
    }
}

fn group_volume(input: &[u8]) -> Option<Vec<u8>> {
    let volume: serde_json::Value = serde_json::from_slice(input).ok()?;
    let mut out = Vec::new();
    volume_groups(&volume, |index, title, urls| {
        write_group(&mut out, index, title, urls)
    })?;
    Some(out)
}

static ENTITY: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"&#(?:([0-9]+)|[xX]([0-9a-fA-F]+));").unwrap());

fn paragraphs(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    for _ in 0..r.count()? {
        let text = r.text()?;
        if !text.contains("&#") {
            if !text.trim().is_empty() {
                put_text(&mut out, text);
            }
            continue;
        }
        let decoded = ENTITY.replace_all(text, |m: &regex::Captures<'_>| {
            let code = match m.get(1) {
                Some(d) => d.as_str().parse::<u32>().ok(),
                None => u32::from_str_radix(&m[2], 16).ok(),
            };
            code.filter(|n| *n >= 0x20 && !matches!(n, 0x7f..=0x9f | 0x2028 | 0x2029))
                .and_then(char::from_u32)
                .map(|c| c.to_string())
                .unwrap_or_else(|| m[0].to_owned())
        });
        if !decoded.trim().is_empty() {
            put_text(&mut out, &decoded);
        }
    }
    r.finish()?;
    Some(out)
}

// Both CopyManga and Relamanhua supply source -> target page permutations. The raw
// chapter JSON is read here so the host no longer extracts `contents[].url` and `words`.
fn primitive_int(value: &serde_json::Value) -> Option<i32> {
    match value {
        serde_json::Value::Number(n) => n.as_i64().and_then(|v| i32::try_from(v).ok()),
        serde_json::Value::String(s) => s.parse::<i32>().ok(),
        _ => None,
    }
}

fn image_order(input: &[u8]) -> Option<Vec<u8>> {
    let chapter: serde_json::Value = serde_json::from_slice(input).ok()?;
    let raw: Vec<String> = chapter["contents"]
        .as_array()
        .map(|entries| {
            entries
                .iter()
                .filter_map(|entry| {
                    let url = catalog::primitive(&entry["url"]);
                    (!url.is_empty()).then_some(url)
                })
                .collect()
        })
        .unwrap_or_default();
    let ordered = match chapter.get("words").and_then(serde_json::Value::as_array) {
        Some(words) if words.len() == raw.len() => {
            let indices: Vec<i32> = words.iter().filter_map(primitive_int).collect();
            let unique: std::collections::HashSet<i32> = indices.iter().copied().collect();
            let valid = indices.len() == raw.len()
                && unique.len() == raw.len()
                && indices.iter().all(|i| *i >= 0 && (*i as usize) < raw.len());
            if valid {
                let mut ordered = vec![String::new(); raw.len()];
                for (index, slot) in indices.into_iter().enumerate() {
                    ordered[slot as usize] = raw[index].clone();
                }
                ordered.into_iter().filter(|url| !url.is_empty()).collect()
            } else {
                raw.clone()
            }
        }
        _ => raw.clone(),
    };
    let mut out = Vec::new();
    put_int(&mut out, ordered.len() as i32);
    for url in ordered {
        put_text(&mut out, &url);
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn packet_decoders_reject_truncated_lengths() {
        for opcode in [
            300, 301, 302, 303, 304, 305, 306, 310, 311, 313, 314, 315, 317,
        ] {
            for bytes in [
                b"\x00\x00\x00\x01".as_slice(),
                b"\x7f\xff\xff\xff",
                b"\xff\xff\xff\xff",
                b"\x00",
            ] {
                assert!(run(opcode, bytes).is_none(), "opcode {opcode}");
            }
        }
    }
    #[test]
    fn volume_keeps_sparse_indices_and_nonrecursive_text() {
        let volume = r#"{"id":"7","name":" 卷一 ","contents":[
            {"name":"卷一 序章","content_type":1},
            {"name":"","content_type":0},
            {"name":"图","content_type":2,"content":"x"},
            {"name":"","content_type":2,"content":"http://img/1"},
            {"name":"","content_type":1}]}"#;
        let bytes = run(300, volume.as_bytes()).unwrap();
        let mut r = Reader(&bytes);
        for (n, title, count) in [(0, "序章", 0), (2, "图", 1), (4, "第2章", 0)] {
            assert_eq!(r.int(), Some(n));
            assert_eq!(r.int(), Some(count));
            assert_eq!(r.text(), Some(title));
            if count > 0 {
                assert_eq!(r.text(), Some("https://img/1"));
            }
        }
        assert_eq!(r.finish(), Some(()));
        // A blank volume name falls back to the id-based title used by the host model.
        let unnamed = r#"{"id":"3","content":[],"contents":[{"name":"","content_type":1}]}"#;
        let bytes = run(300, unnamed.as_bytes()).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("第1章"));
        assert!(run(300, b"not json").is_none());
        let mut data = Vec::new();
        put_int(&mut data, 2);
        put_text(&mut data, " &#x41;&#38;#65; &#xDFFF; &#10;");
        put_text(&mut data, "&#32;");
        let bytes = run(301, &data).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some(" A&#65; &#xDFFF; &#10;"));
        assert_eq!(r.finish(), Some(()));
    }
    #[test]
    fn image_order_requires_complete_permutation() {
        let order = |chapter: &str| run(302, chapter.as_bytes());
        let body = r#"{"contents":[{"url":"c"},{"url":"a"},{"url":"b"}],"words":[2,0,1]}"#;
        let bytes = order(body).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(3));
        for url in ["a", "b", "c"] {
            assert_eq!(r.text(), Some(url));
        }
        assert_eq!(r.finish(), Some(()));
        // Missing, mismatched or repeated slots fall back to the source order.
        for fallback in [
            r#"{"contents":[{"url":"a"},{"url":"b"}],"words":[0,0]}"#,
            r#"{"contents":[{"url":"a"},{"url":"b"}],"words":[1]}"#,
            r#"{"contents":[{"url":"a"},{"url":"b"}]}"#,
            r#"{"contents":[{"url":"a"},{"url":"b"}],"words":["x",0]}"#,
            r#"{"contents":[{"url":"a"},{"url":"b"}],"words":[2,0]}"#,
        ] {
            let bytes = order(fallback).unwrap();
            let mut r = Reader(&bytes);
            assert_eq!(r.int(), Some(2));
            assert_eq!(r.text(), Some("a"));
            assert_eq!(r.text(), Some("b"));
        }
        let empty = order(r#"{"contents":[]}"#).unwrap();
        assert_eq!(empty, 0i32.to_be_bytes());
        assert_eq!(order("not json"), None);
    }
}
