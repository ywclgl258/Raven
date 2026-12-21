use super::*;
use crate::dom::document;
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
    for row in doc.select(&card) {
        if row
            .ancestors()
            .filter_map(ElementRef::wrap)
            .any(|el| card.matches(&el))
        {
            return None;
        }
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
    }
    Some(())
}

// Restrict the fast path to ordinary numeric slots. Any unusual URL is
// reinterpreted by ComicUrl along with the entire document on the host.
fn slot(href: &str) -> Option<String> {
    if href.len() > 3800
        || !href.starts_with('/')
        || href.starts_with("//")
        || href.contains(['#', '%', '\\'])
        || href.contains(char::is_whitespace)
    {
        return None;
    }
    let (group, number) = if let Some((_, query)) = href.split_once('?') {
        let parts = form_urlencoded::parse(query.as_bytes()).collect::<Vec<_>>();
        let arg = |key: &str| {
            parts
                .iter()
                .find(|(name, _)| name == key)
                .map(|(_, v)| v.as_ref())
        };
        if arg("comic_id")?.trim().is_empty() {
            return None;
        }
        (
            arg("section_slot")?.to_owned(),
            arg("chapter_slot")?.to_owned(),
        )
    } else {
        let (_, rest) = href.split_once("/chapter/")?;
        let (id, file) = rest.split_once('/')?;
        if id.trim().is_empty() || file.contains('/') {
            return None;
        }
        let mut parts = file.split('.').next()?.split('_');
        (parts.next()?.to_owned(), parts.next()?.to_owned())
    };
    group.parse::<u32>().ok()?;
    number.parse::<u32>().ok()?;
    Some(format!("{group}_{number}"))
}

fn chapter_list(doc: &Html, out: &mut Vec<u8>) -> Option<()> {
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
    for item in doc.select(&selector) {
        if item
            .ancestors()
            .filter_map(ElementRef::wrap)
            .any(|el| selector.matches(&el))
        {
            return None;
        }
        let anchor = if link.matches(&item) {
            Some(item)
        } else {
            item.select(&link).next()
        };
        let href = anchor
            .and_then(|a| a.attr("href"))
            .filter(|s| !s.trim().is_empty());
        let key = if let Some(value) = href {
            slot(value)?
        } else {
            let onclick = item.attr("onclick").or_else(|| {
                item.select(&clicked)
                    .next()
                    .and_then(|el| el.attr("onclick"))
            })?;
            let m = SLOT.captures(onclick)?;
            format!("{}_{}", &m[1], &m[2])
        };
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
        return None;
    }
    chapters.sort_by_key(|(key, _)| super::chapters::slot_key(key));
    put_int(out, chapters.len() as i32);
    for (key, label) in chapters {
        put_text(out, &key);
        put_text(out, &label);
    }
    Some(())
}

fn detail(doc: &Html, out: &mut Vec<u8>) -> Option<()> {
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
    let cover=single("div.pure-g div > amp-img[src],.comics-detail__info amp-img[src],.comics-detail__info img[src]").and_then(|el|el.attr("src")).unwrap_or_else(||meta(r#"meta[property="og:image"]"#));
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
        if content.trim().is_empty() {
            continue;
        }
        let config: Value = serde_json::from_str(&content).ok()?;
        add(&super::catalog::primitive(&config["url"]));
    }
    for el in doc.select(&Selector::parse("div.chapter-img img.comic-contain__item,.comic-contain img,amp-img.comic-contain__item").ok()?){
        add(el.attr("data-src").filter(|s|!s.trim().is_empty()).or_else(||el.attr("src")).unwrap_or_default());
    }
    (!seen.is_empty()).then_some(out)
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
        detail(&doc, &mut out)?;
    }
    card_list(&doc, &mut out)?;
    (!out.is_empty()).then_some(out)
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
        assert!(run(359, b"<html></html>").is_none());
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
