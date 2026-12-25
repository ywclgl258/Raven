use super::*;
use crate::dom::document;
use reqwest::Url;
use scraper::{ElementRef, Html, Selector};
use serde_json::Value;
use std::collections::HashSet;

static POSTER: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"\['comic',\s*'([^']+)'").unwrap());
static SLOT: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"send_app_msg\('call_page',\s*\['chapter',\s*'[^']+',\s*([0-9]+),\s*([0-9]+)\]\)")
        .unwrap()
});
static DATE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"\d{4}[-/]\d{1,2}[-/]\d{1,2}").unwrap());

// Chapters repeat the seam image at the start of a following segment.
// Returning segment-local offsets preserves reload links for all subsequent pages.
pub(super) fn stitch(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut seen = HashSet::new();
    let mut out = vec![0; 4];
    for segment in 0..r.count()? {
        let size = r.count()?;
        if size == 0 {
            return None;
        }
        for offset in 0..size {
            let url = r.text()?;
            if url.is_empty() {
                return None;
            }
            if seen.insert(url) {
                put_int(&mut out, segment as i32);
                put_int(&mut out, offset as i32);
            }
        }
    }
    r.finish()?;
    out[..4].copy_from_slice(&(seen.len() as i32).to_be_bytes());
    (!seen.is_empty()).then_some(out)
}

#[test]
fn stitch_keeps_first_occurrence_with_original_reload_coordinates() {
    let mut data = Vec::new();
    put_int(&mut data, 3);
    for urls in [["one", "two"], ["two", "three"], ["one", "four"]] {
        put_int(&mut data, 2);
        for url in urls {
            put_text(&mut data, url);
        }
    }
    let bytes = super::run(327, &data).unwrap();
    let mut r = Reader(&bytes);
    for value in [4, 0, 0, 0, 1, 1, 1, 2, 1] {
        assert_eq!(r.int(), Some(value));
    }
    assert!(r.finish().is_some());
    data.pop();
    assert!(super::run(327, &data).is_none());
}

fn amp(input: &[u8]) -> Option<Vec<u8>> {
    use super::catalog::{field, primitive};
    let root: Value = serde_json::from_slice(input).ok()?;
    let rows = root["items"].as_array()?;
    let mut out = Vec::new();
    put_int(
        &mut out,
        match root.get("next") {
            None => -1,
            Some(n) => (!primitive(n).is_empty()).into(),
        },
    );
    let before = out.len();
    for row in rows {
        let id = field(row, &["comic_id"]);
        let name = field(row, &["name"]);
        if id.is_empty() || name.is_empty() {
            continue;
        }
        for s in [
            id,
            name,
            field(row, &["topic_img"]),
            field(row, &["author"]),
            field(row, &["update_time", "updated_at"]),
            field(row, &["region_name"]),
        ] {
            put_text(&mut out, &s);
        }
        let tags = row["type_names"]
            .as_array()
            .map(Vec::as_slice)
            .unwrap_or_default();
        put_int(&mut out, tags.len() as i32);
        for tag in tags {
            put_text(&mut out, &primitive(tag));
        }
    }
    if !rows.is_empty() && out.len() == before {
        return None;
    }
    Some(out)
}

fn card_list(doc: &Html, out: &mut Vec<u8>) -> Option<()> {
    let card = Selector::parse("div.comics-card").ok()?;
    let title = Selector::parse(".comics-card__title").ok()?;
    let poster = Selector::parse(".comics-card__poster").ok()?;
    let image = Selector::parse("amp-img,img").ok()?;
    let tag = Selector::parse("small.tags,.tags span").ok()?;
    let mut posters = HashSet::new();
    for row in doc.select(&card) {
        let Some(heading) = row.select(&title).next() else {
            continue;
        };
        let name = inline_text(heading)?;
        if name.is_empty() || name.contains("{{") {
            continue;
        }
        let Some(link) = row.select(&poster).next() else {
            continue;
        };
        if !posters.insert(link.id()) {
            continue;
        }
        let href = match link.attr("href").filter(|s| !s.trim().is_empty()) {
            Some(value) => value.to_owned(),
            None => match link.attr("onclick").and_then(|s| POSTER.captures(s)) {
                Some(m) => format!("/comic/{}", &m[1]),
                None => continue,
            },
        };
        let cover = row
            .select(&image)
            .next()
            .and_then(|img| {
                img.attr("data-src")
                    .filter(|s| !s.trim().is_empty())
                    .or_else(|| img.attr("src"))
            })
            .unwrap_or_default();
        put_text(out, &href);
        put_text(out, &name);
        put_text(out, cover);
        let tags = row
            .select(&tag)
            .map(inline_text)
            .collect::<Option<Vec<_>>>()?;
        put_int(out, tags.len() as i32);
        for t in tags {
            put_text(out, &t);
        }
        if out.len() > crate::MAX_BYTES {
            return None;
        }
    }
    Some(())
}

// Only the path and query identify a chapter, independent of the serving mirror.
fn slot(base: &Url, href: &str) -> Option<String> {
    if href.encode_utf16().count() > 4096 {
        return None;
    }
    let url = base.join(href.trim()).ok()?;
    if !matches!(url.scheme(), "http" | "https")
        || !url.username().is_empty()
        || url.password().is_some()
    {
        return None;
    }
    let arg = |key: &str| {
        url.query_pairs()
            .find(|(name, _)| name == key)
            .map(|(_, value)| value)
            .filter(|value| !value.trim().is_empty())
    };
    if arg("comic_id").is_some() {
        return Some(format!("{}_{}", arg("section_slot")?, arg("chapter_slot")?));
    }
    // Decode each path segment separately, preserving literal '+' and '&'.
    let mut segments = url.path_segments()?.map(|segment| {
        let field = format!("v={}", segment.replace('+', "%2B").replace('&', "%26"));
        form_urlencoded::parse(field.as_bytes())
            .next()
            .map(|(_, s)| s.into_owned())
            .unwrap_or_default()
    });
    segments.find(|segment| segment == "chapter")?;
    if segments.next()?.trim().is_empty() {
        return None;
    }
    let filename = segments.next()?;
    let file = filename.split('.').next()?.trim();
    if file.is_empty() {
        return None;
    }
    Some(file.split('_').take(2).collect::<Vec<_>>().join("_"))
}

fn chapter_list(doc: &Html, out: &mut Vec<u8>) -> Option<bool> {
    let primary =
        Selector::parse("#chapter-items .comics-chapters,#chapters_other_list .comics-chapters")
            .ok()?;
    let selector = if doc.select(&primary).next().is_some() {
        primary
    } else {
        Selector::parse(".comics-chapters").ok()?
    };
    let link = Selector::parse("a[href]").ok()?;
    let clicked = Selector::parse("[onclick]").ok()?;
    let mut chapters = Vec::new();
    let mut seen = HashSet::new();
    let base = Url::parse("https://tw.webmota.com/").ok()?;
    for item in doc.select(&selector) {
        let anchor = if link.matches(&item) {
            Some(item)
        } else {
            item.select(&link).next()
        };
        let href = anchor
            .and_then(|a| a.attr("href"))
            .filter(|s| !s.trim().is_empty());
        let key = if let Some(value) = href {
            slot(&base, value)
        } else {
            let onclick = item.attr("onclick").or_else(|| {
                item.select(&clicked)
                    .next()
                    .and_then(|el| el.attr("onclick"))
            });
            onclick
                .and_then(|s| SLOT.captures(s))
                .map(|m| format!("{}_{}", &m[1], &m[2]))
        };
        let Some(key) = key else { continue };
        if seen.insert(key.clone()) {
            chapters.push((key, inline_text(anchor.unwrap_or(item))?));
        }
    }
    if chapters.is_empty()
        && doc
            .select(&Selector::parse(".empty_chapters_tips").ok()?)
            .next()
            .is_none()
    {
        return Some(false);
    }
    chapters.sort_by_key(|(key, _)| super::chapters::slot_key(key));
    put_int(out, chapters.len() as i32);
    for (key, label) in chapters {
        put_text(out, &key);
        put_text(out, &label);
    }
    Some(true)
}

fn detail(doc: &Html, out: &mut Vec<u8>) -> Option<bool> {
    let single =
        |css: &str| -> Option<ElementRef<'_>> { doc.select(&Selector::parse(css).ok()?).next() };
    let value = |css: &str| -> Option<String> {
        match single(css) {
            Some(el) => inline_text(el),
            None => Some(String::new()),
        }
    };
    let meta = |css: &str| {
        single(css)
            .and_then(|el| el.attr("content"))
            .unwrap_or_default()
    };
    let cover = single(
        "div.pure-g div > amp-img[src],.comics-detail__info amp-img[src],.comics-detail__info img[src]",
    ).and_then(|el| el.attr("src")).unwrap_or_else(|| meta(r#"meta[property="og:image"]"#));
    put_text(out, &value("h1.comics-detail__title")?);
    put_text(out, meta(r#"meta[property="og:title"]"#));
    put_text(out, cover);
    let authors = doc
        .select(&Selector::parse("h2.comics-detail__author").ok()?)
        .map(inline_text)
        .collect::<Option<Vec<_>>>()?;
    put_text(out, &authors.join(" "));
    let labels = doc
        .select(&Selector::parse("div.tag-list > span.tag").ok()?)
        .map(inline_text)
        .collect::<Option<Vec<_>>>()?;
    put_int(out, labels.len() as i32);
    for label in labels {
        put_text(out, &label);
    }
    let mut date = String::new();
    for el in doc.select(
        &Selector::parse(".comics-detail__info em,.comics-detail__info span,.supporting-text em")
            .ok()?,
    ) {
        if let Some(m) = DATE.find(&inline_text(el)?) {
            date = m.as_str().to_owned();
            break;
        }
    }
    put_text(out, &date);
    put_text(out, &value("p.comics-detail__desc")?);
    chapter_list(doc, out)
}

fn images(doc: &Html) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    let mut next = None;
    for anchor in doc.select(&Selector::parse("div.next_chapter a").ok()?) {
        let title = inline_text(anchor)?;
        if title.contains("下一頁") || title.contains("下一页") {
            next = Some(anchor.attr("href").unwrap_or_default());
            break;
        }
    }
    put_int(&mut out, next.is_some().into());
    if let Some(href) = next {
        put_text(&mut out, href);
    }
    let mut seen = HashSet::new();
    let mut add = |s: &str| {
        let s = s.trim();
        let Some(prefix) = s.get(..4) else {
            return;
        };
        if !prefix.eq_ignore_ascii_case("http")
            || s.to_ascii_lowercase().ends_with("/cover/404.jpg")
        {
            return;
        }
        let url = if s
            .get(..7)
            .is_some_and(|s| s.eq_ignore_ascii_case("http://"))
        {
            format!("https://{}", &s[7..])
        } else {
            s.to_owned()
        };
        if seen.insert(url.clone()) {
            put_text(&mut out, &url);
        }
    };
    for script in doc.select(
        &Selector::parse(
            r#"amp-state[id^="chapter" i][id$="src" i] > script[type="application/json" i]"#,
        )
        .ok()?,
    ) {
        let content = script.text().collect::<String>();
        if let Ok(config) = serde_json::from_str::<Value>(&content) {
            add(&super::catalog::primitive(&config["url"]));
        }
    }
    let images = Selector::parse(
        "div.chapter-img img.comic-contain__item,.comic-contain img,amp-img.comic-contain__item",
    )
    .ok()?;
    for el in doc.select(&images) {
        add(el
            .attr("data-src")
            .filter(|s| !s.trim().is_empty())
            .or_else(|| el.attr("src"))
            .unwrap_or_default());
    }
    Some(out)
}

pub fn run(kind: i32, input: &[u8]) -> Option<Vec<u8>> {
    if kind == 357 {
        return amp(input);
    }
    let doc = document(std::str::from_utf8(input).ok()?)?;
    if kind == 360 {
        return images(&doc);
    }
    let mut out = Vec::new();
    if kind == 359 {
        // A missing directory is distinct from a confirmed zero-chapter work.
        put_int(&mut out, 1);
        if !detail(&doc, &mut out)? {
            return Some(vec![0; 4]);
        }
    }
    card_list(&doc, &mut out)?;
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn amp_distinguishes_an_explicit_end_from_absent_cursor() {
        for (suffix, flag) in [("", -1), (",\"next\":null", 0), (",\"next\":\"/2\"", 1)] {
            let body =
                format!(r#"{{"items":[{{"comic_id":1,"name":"ok","type_names":["A"]}}]{suffix}}}"#);
            let bytes = run(357, body.as_bytes()).unwrap();
            let mut r = Reader(&bytes);
            assert_eq!(r.int(), Some(flag));
            for field in ["1", "ok", "", "", "", ""] {
                assert_eq!(r.text(), Some(field));
            }
            assert_eq!(r.int(), Some(1));
            assert_eq!(r.text(), Some("A"));
            assert_eq!(r.finish(), Some(()));
        }
        assert!(run(357, br#"{"items":[null]}"#).is_none());
    }

    #[test]
    fn detail_orders_and_deduplicates_slots_and_includes_cards() {
        let html = r#"<h1 class="comics-detail__title">标题</h1><div class="tag-list"><span class="tag">連載中</span></div>
          <div id="chapter-items">
          <div class="comics-chapters"><a href="/user/page_direct?comic_id=x&section_slot=1&chapter_slot=10"><span>二</span></a></div>
          <div class="comics-chapters"><a href="/comic/chapter/x/1_2.html">一</a></div>
          <div class="comics-chapters"><a href="/comic/chapter/x/1_2.html">duplicate</a></div>
          </div>
          <div class="comics-card"><a class="comics-card__poster" href="/comic/x"><amp-img src="/1"/></a><h2 class="comics-card__title">作品</h2></div>"#;
        let bytes = run(359, html.as_bytes()).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(1));
        for field in ["标题", "", "", ""] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("連載中"));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.int(), Some(2));
        for field in ["1_2", "一", "1_10", "二", "/comic/x", "作品", "/1"] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn missing_directory_discards_metadata_and_related_cards() {
        for html in [
            "",
            "<html></html>",
            "<h1 class=comics-detail__title>Forest</h1><div class=comics-card></div>",
        ] {
            assert_eq!(run(359, html.as_bytes()), Some(vec![0; 4]));
        }
        assert!(run(359, &[0xff]).is_none());
    }

    #[test]
    fn empty_and_nested_cards_are_complete_frames() {
        assert_eq!(run(358, b"<main></main>"), Some(vec![]));
        let html = br#"<div class="comics-card"><div class="comics-card">
            <a class="comics-card__poster" href="/comic/x"></a>
            <span class="comics-card__title">X</span></div></div>"#;
        let bytes = run(358, html).unwrap();
        let mut r = Reader(&bytes);
        for field in ["/comic/x", "X", ""] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn unusable_rows_require_an_explicit_empty_notice() {
        let html = "<div class=comics-chapters><a href='/broken'>?</a></div>";
        assert_eq!(run(359, html.as_bytes()), Some(vec![0; 4]));
        let html = format!("{html}<div class=empty_chapters_tips>缺少章节</div>");
        let frame = run(359, html.as_bytes()).unwrap();
        // Four metadata strings, tag count, date, description and chapter count.
        assert_eq!(&frame[..4], &1_i32.to_be_bytes());
        assert_eq!(&frame[4..], &[0; 32]);
    }

    #[test]
    fn absolute_and_encoded_chapter_links_share_slot_identity() {
        let html = r#"<a class="comics-chapters" href="https://example.org/comic/chapter/id/1%5F3_2.html?v=1#p">A</a>
            <a class="comics-chapters" href="/page_direct?comic_id=x&amp;section_slot=%31&amp;chapter_slot=3">B</a>
            <a class="comics-chapters" href="/page_direct?comic_id=x&amp;section_slot=%31&amp;chapter_slot=%32">C</a>"#;
        let mut bytes = Vec::new();
        assert_eq!(
            chapter_list(&document(html).unwrap(), &mut bytes),
            Some(true)
        );
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(2));
        for value in ["1_2", "C", "1_3", "A"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn malformed_amp_does_not_hide_dom_images_or_empty_parts() {
        let html = r#"<amp-state id="chapter1Src"><script type="application/json">{bad</script></amp-state>
            <div class="next_chapter"><a href="next.html">下一页</a></div>"#;
        for image in [
            "",
            "<div class=chapter-img><img class=comic-contain__item src='http://img/p'></div>",
        ] {
            let bytes = run(360, format!("{html}{image}").as_bytes()).unwrap();
            let mut r = Reader(&bytes);
            assert_eq!(r.int(), Some(1));
            assert_eq!(r.text(), Some("next.html"));
            if !image.is_empty() {
                assert_eq!(r.text(), Some("https://img/p"));
            }
            assert_eq!(r.finish(), Some(()));
        }
        assert_eq!(run(360, b"<div class=chapter-img></div>"), Some(vec![0; 4]));
    }

    #[test]
    fn reader_preserves_order_and_relative_next_link() {
        let html = r#"<amp-state id="chapter1Src"><script type="application/json">{"url":"http://img/1"}</script></amp-state>
            <div class="comic-contain"><img src="https://img/1"><img data-src="https://img/2"><img src="https://img/cover/404.jpg"></div>
            <div class="next_chapter"><a href="1_2.html"><span>下一頁</span></a></div>"#;
        let bytes = run(360, html.as_bytes()).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(1));
        for value in ["1_2.html", "https://img/1", "https://img/2"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.finish(), Some(()));
    }
}
