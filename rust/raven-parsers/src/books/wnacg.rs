use super::*;
use crate::dom::{balanced, document, whole_text};
use scraper::{ElementRef, Selector};

static COUNT: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"([0-9][0-9,]*)\s*[張张][圖图]片").unwrap());
static DATE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"\d{4}-\d{2}-\d{2}").unwrap());

// Send hrefs back as untrusted strings. The site plugin validates their
// origin and resolves them against the requested URL before building items.
pub fn cards(input: &[u8]) -> Option<Vec<u8>> {
    let mut input = Reader(input);
    let search = input.int()? != 0;
    let tag = input.int()? != 0;
    let markers = input.strings()?;
    let html = input.text()?;
    input.finish()?;
    let doc = document(html)?;
    let mut max_page = 0;
    for page in doc.select(&Selector::parse(".paginator a, .paginator span.thispage").ok()?) {
        let text = inline_text(page)?;
        if !text.is_ascii() && text.contains(char::is_numeric) {
            return None;
        }
        if let Ok(n) = text.parse::<i32>() {
            max_page = max_page.max(n);
        }
    }
    let mut out = Vec::new();
    put_int(&mut out, max_page);
    let next = Selector::parse("span.thispage + a[href]").ok()?;
    let links: Vec<_> = doc.select(&next).collect();
    put_int(&mut out, links.len() as i32);
    for link in links {
        put_text(&mut out, link.attr("href")?);
    }
    let start = out.len();
    append_cards(&doc, &mut out)?;
    if out.len() == start {
        // An unrecognised or broken gallery isn't evidence of a zero-result search.
        if doc
            .select(&Selector::parse(".gallary_item").ok()?)
            .next()
            .is_some()
        {
            return None;
        }
        let mut zero = false;
        if search {
            // The first number is the hit count. The following bold number
            // is the size of the complete site catalog, even for zero hits.
            for total in doc.select(&Selector::parse("#bodywrap .result > b").ok()?) {
                if let Ok(value) = inline_text(total)?.replace(',', "").trim().parse::<i64>() {
                    if value != 0 {
                        return None;
                    }
                    zero = true;
                    break;
                }
            }
        }
        let tag_shell = tag
            && doc
                .select(&Selector::parse("#bodywrap .paginator, #bodywrap .gallary_wrap").ok()?)
                .next()
                .is_some();
        if !zero && !tag_shell {
            let body = inline_text(doc.select(&Selector::parse("body").ok()?).next()?)?;
            if !markers
                .iter()
                .any(|marker| !marker.is_empty() && body.contains(marker))
            {
                return None;
            }
        }
    }
    Some(out)
}

fn append_cards(doc: &scraper::Html, out: &mut Vec<u8>) -> Option<()> {
    let selector = Selector::parse(".gallary_item").ok()?;
    let title = Selector::parse(".title > a[href]").ok()?;
    let image = Selector::parse("img").ok()?;
    let details = Selector::parse(".info_col").ok()?;
    let picture = Selector::parse(".pic_box").ok()?;
    let tags = Selector::parse(".sr_tags").ok()?;
    for card in doc.select(&selector) {
        if card
            .ancestors()
            .filter_map(ElementRef::wrap)
            .any(|node| selector.matches(&node))
        {
            return None;
        }
        let Some(link) = card.select(&title).next() else {
            continue;
        };
        let text = inline_text(link)?;
        let name = if text.is_empty() {
            link.attr("title").unwrap_or_default()
        } else {
            &text
        };
        let cover = card
            .select(&image)
            .next()
            .and_then(|node| node.attr("src"))
            .unwrap_or_default();
        let info = match card.select(&details).next() {
            Some(item) => inline_text(item)?,
            None => String::new(),
        };
        let pages = COUNT
            .captures(&info)
            .and_then(|m| m[1].replace(',', "").parse::<i32>().ok())
            .unwrap_or(-1);
        let date = DATE.find(&info).map(|m| m.as_str()).unwrap_or_default();
        let mut labels = String::new();
        if let Some(container) = card.select(&picture).next() {
            for tag in std::iter::once(container)
                .filter(|el| tags.matches(el))
                .chain(container.select(&tags))
            {
                labels.push_str(&inline_text(tag)?);
                labels.push(' ');
            }
        }
        for field in [link.attr("href")?, name, cover, date, &labels] {
            put_text(out, field);
        }
        put_int(out, pages);
    }
    Some(())
}

pub(super) fn detail(input: &[u8]) -> Option<Vec<u8>> {
    let doc = document(std::str::from_utf8(input).ok()?)?;
    if doc
        .select(&Selector::parse("base[href]").ok()?)
        .next()
        .is_some()
    {
        return None;
    }
    let title = inline_text(doc.select(&Selector::parse("h2").ok()?).next()?)?;
    if title.is_empty() {
        return None;
    }
    let uploader = doc
        .select(&Selector::parse(".uwuinfo p").ok()?)
        .next()
        .map_or_else(|| Some(String::new()), inline_text)?;
    let cover = doc
        .select(&Selector::parse(".uwthumb img").ok()?)
        .next()
        .and_then(|el| el.attr("src"))
        .unwrap_or_default();
    let mut category = String::new();
    let mut count = None;
    let mut date = String::new();
    let mut description = None;
    for label in doc.select(&Selector::parse(".uwconn label").ok()?) {
        let text = inline_text(label)?;
        if text.contains('\u{feff}') {
            return None;
        }
        if category.is_empty() && (text.starts_with("分類：") || text.starts_with("分类：")) {
            category = text.split_once('：')?.1.trim().to_owned();
            if category.is_empty() {
                return None;
            }
        }
        if count.is_none() && (text.starts_with("頁數：") || text.starts_with("页数：")) {
            let field = text.split_once('：')?.1.trim();
            count = Some(
                field
                    .split(|c: char| !c.is_ascii_digit() && c != ',')
                    .next()?
                    .replace(',', "")
                    .parse::<i32>()
                    .ok()?,
            );
        }
        if date.is_empty() {
            date = DATE
                .find(&text)
                .map(|m| m.as_str().to_owned())
                .unwrap_or_default();
        }
    }
    for p in doc.select(&Selector::parse(".uwconn p").ok()?) {
        let text = inline_text(p)?;
        if date.is_empty() {
            date = DATE
                .find(&text)
                .map(|m| m.as_str().to_owned())
                .unwrap_or_default();
        }
        if description.is_none() && (text.starts_with("簡介：") || text.starts_with("简介："))
        {
            let whole = whole_text(p)?;
            description = Some(
                whole
                    .trim()
                    .trim_start_matches("簡介：")
                    .trim_start_matches("简介：")
                    .trim()
                    .to_owned(),
            );
        }
    }
    let mut out = Vec::new();
    for field in [
        &title,
        &uploader,
        cover,
        &category,
        &date,
        description.as_deref().unwrap_or_default(),
    ] {
        put_text(&mut out, field);
    }
    put_int(&mut out, count.unwrap_or(-1));
    let slides: Vec<_> = doc
        .select(&Selector::parse("a[href]").ok()?)
        .filter_map(|node| node.attr("href"))
        .filter(|s| s.to_ascii_lowercase().contains("photos-slide-aid-"))
        .collect();
    put_int(&mut out, slides.len() as i32);
    for href in slides {
        put_text(&mut out, href);
    }
    // A series index links to separate chapter albums. Related cards can
    // also contain slide links, so require the chapter list and matching id.
    static CHAPTER: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r"^(?:https://(?:www\.)?wnacg\.com)?/photos-slide-aid-([1-9][0-9]*)-sid-([1-9][0-9]*)\.html$").unwrap()
    });
    let mut chapters = Vec::new();
    let mut seen = std::collections::HashSet::new();
    for link in doc.select(&Selector::parse(".sr_compact a.tagshow[data-chid][href]").ok()?) {
        let Some(caps) = CHAPTER.captures(link.attr("href")?) else {
            continue;
        };
        let aid = caps.get(1)?.as_str();
        let sid = caps.get(2)?.as_str();
        if aid == sid || link.attr("data-chid")? != aid || !seen.insert((aid, sid)) {
            continue;
        }
        let mut label = inline_text(link)?;
        if label.is_empty() {
            label = link.attr("title").unwrap_or_default().trim().to_owned();
        }
        chapters.push((aid, sid, label));
    }
    put_int(&mut out, chapters.len() as i32);
    for (aid, sid, label) in chapters {
        put_text(&mut out, aid);
        put_text(&mut out, sid);
        put_text(&mut out, &label);
    }
    let tags: Vec<_> = doc
        .select(&Selector::parse(".addtags a.tagshow[href]").ok()?)
        .collect();
    put_int(&mut out, tags.len() as i32);
    for node in tags {
        put_text(&mut out, &inline_text(node)?);
        put_text(&mut out, node.attr("href")?);
    }
    append_cards(&doc, &mut out)?;
    Some(out)
}

/// Legacy reader embeds literal objects in a document.writeln string. Accept
/// only an unambiguous URL literal. Never evaluate a JavaScript expression.
pub(super) fn legacy(input: &[u8]) -> Option<Vec<u8>> {
    static DECLARATION: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"\b(?:var|let|const)\s+imglist\s*=\s*\[").unwrap());
    static FIELD: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r#"(?s)(?:^|,)\s*(?:url|'url'|"url")\s*:\s*(?:fast_img_host\s*\+\s*)?("(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*')|"(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*'"#).unwrap()
    });
    let body = std::str::from_utf8(input).ok()?;
    let written = body.lines().find_map(|line| {
        let quoted = line
            .trim()
            .strip_prefix("document.writeln(")?
            .strip_suffix(");")?;
        (quoted.starts_with('"') && quoted.contains("var imglist") && DECLARATION.is_match(quoted))
            .then_some(quoted)
    });
    let unwrapped;
    let script = if let Some(quoted) = written {
        unwrapped = serde_json::from_str::<String>(quoted).ok()?;
        &unwrapped
    } else {
        body
    };
    let start = DECLARATION.find(script)?.end() - 1;
    let mut array = balanced(&script[start..], b'[', b']')?
        .strip_prefix('[')?
        .strip_suffix(']')?
        .trim();
    let mut pages = Vec::new();
    while !array.is_empty() {
        if !array.starts_with('{') {
            return None;
        }
        let object = balanced(array, b'{', b'}')?;
        let fields = &object[1..object.len() - 1];
        let mut urls = FIELD.captures_iter(fields).filter_map(|caps| caps.get(1));
        let token = urls.next()?;
        let rest = fields[token.end()..].trim_start();
        if urls.next().is_some() || (!rest.is_empty() && !rest.starts_with(',')) {
            return None;
        }
        let raw = token.as_str();
        let url = if raw.starts_with('"') {
            serde_json::from_str::<String>(raw).ok()?
        } else {
            let inner = &raw[1..raw.len() - 1];
            if inner.contains('\\') {
                return None;
            }
            inner.to_owned()
        };
        pages.push(url);
        array = array[object.len()..].trim_start();
        if !array.is_empty() {
            array = array.strip_prefix(',')?.trim_start();
        }
    }
    if pages
        .last()
        .is_some_and(|url| url == "/themes/weitu/images/bg/shoucang.jpg")
    {
        pages.pop();
    }
    let mut out = Vec::new();
    for page in pages {
        put_text(&mut out, &page);
    }
    (!out.is_empty()).then_some(out)
}

#[test]
fn legacy_reader_extracts_only_literal_page_urls() {
    let body = br#"document.writeln("var imglist = [{ url: fast_img_host + \"//a/1.jpg\", caption: \"}]\"}, {'url':'//a/2.jpg'}, {url: \"/themes/weitu/images/bg/shoucang.jpg\"}];");"#;
    let bytes = super::run(324, body).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.text(), Some("//a/1.jpg"));
    assert_eq!(r.text(), Some("//a/2.jpg"));
    assert!(r.finish().is_some());
    for bad in [
        "var imglist = [{url:'a',url:'b'}]",
        "var imglist = [{url:read()}]",
        "var imglist = [{url:'abc'+suffix}]",
        "var imglist = [{url:'/themes/weitu/images/bg/shoucang.jpg'}]",
        "var imglist = [{url:'a'}, {caption:'b'}]",
    ] {
        assert!(legacy(bad.as_bytes()).is_none());
    }
}

pub(super) fn slides(input: &[u8]) -> Option<Vec<u8>> {
    let html = std::str::from_utf8(input).ok()?;
    let (_, payload) = html.split_once("mReader.initData(")?;
    // The surrounding initializer can contain executable expressions. Only
    // deserialize the page array, never evaluate the initializer itself.
    let object = balanced(payload, b'{', b'}')?;
    let (prefix, field) = object.split_once("\"page_url\"")?;
    if !prefix.trim_end().ends_with(['{', ',']) || field.contains("\"page_url\"") {
        return None;
    }
    let value = field.trim_start().strip_prefix(':')?.trim_start();
    if !value.starts_with('[') {
        return None;
    }
    let array = balanced(value, b'[', b']')?;
    if !value[array.len()..].trim_start().starts_with([',', '}']) {
        return None;
    }
    // The reader uses a JavaScript array with an optional final comma.
    // Only strip that delimiter. Preserve commas/brackets inside the URLs.
    let normalized;
    let array = if let Some(prefix) = array.strip_suffix(']')?.trim_end().strip_suffix(',') {
        normalized = format!("{prefix}]");
        &normalized
    } else {
        array
    };
    let mut out = Vec::new();
    for page in serde_json::from_str::<Vec<String>>(array).ok()? {
        put_text(&mut out, &page);
    }
    (!out.is_empty()).then_some(out)
}

#[test]
fn metadata_preserves_raw_tags_slides_and_paragraph_breaks() {
    let body = r#"<h2>Gallery</h2><div class="uwconn"><label>分类：漫画</label>
      <label>頁數：1,200 張</label><p>2019-12-09</p><p>简介：First
Second</p></div><div class="addtags"><a class="tagshow" href="/tags">Tags</a></div>
      <a href="/photos-slide-aid-2.html">Slides</a>
      <div class="sr_compact">
      <a class="tagshow" data-chid="5" href="/photos-slide-aid-5-sid-2.html">第<b>一</b>章</a>
      <a class="tagshow" data-chid="6" href="/photos-slide-aid-7-sid-2.html">Wrong</a>
      <a class="tagshow" data-chid="8" href="https://foreign.invalid/photos-slide-aid-8-sid-2.html">Offsite</a>
      </div>"#;
    let bytes = detail(body.as_bytes()).unwrap();
    let mut r = Reader(&bytes);
    for text in ["Gallery", "", "", "漫画", "2019-12-09", "First\nSecond"] {
        assert_eq!(r.text(), Some(text));
    }
    assert_eq!(r.int(), Some(1200));
    assert_eq!(r.strings().unwrap().len(), 4);
    assert_eq!(r.int(), Some(1));
    for text in ["5", "2", "第一章"] {
        assert_eq!(r.text(), Some(text));
    }
    assert_eq!(r.int(), Some(1));
    assert_eq!(r.text(), Some("Tags"));
    assert_eq!(r.text(), Some("/tags"));
    assert!(r.finish().is_some());
    let bytes =
        slides(br#"<script>mReader.initData({"page_url":["\/a","//b"]});</script>"#).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.text(), Some("/a"));
    assert_eq!(r.text(), Some("//b"));
    assert!(r.finish().is_some());
    let script = br#"mReader.initData({"extra":f('}'),"page_url":["a]b","c", ],"more":g()})"#;
    let bytes = slides(script).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.text(), Some("a]b"));
    assert_eq!(r.text(), Some("c"));
    assert!(r.finish().is_some());
    for bad in [
        r#"mReader.initData({"page_url":f(["a"])})"#,
        r#"mReader.initData({"page_url":["a"] + b})"#,
        r#"mReader.initData({"page_url":["a"]"#,
        r#"mReader.initData({"page_url":["a"],"page_url":["b"]})"#,
        r#"mReader.initData({"page_url":[null]})"#,
    ] {
        assert!(slides(bad.as_bytes()).is_none());
    }
}

#[cfg(test)]
fn feed(html: &str, search: bool, tag: bool) -> Option<Vec<u8>> {
    let mut request = Vec::new();
    put_int(&mut request, search.into());
    put_int(&mut request, tag.into());
    put_int(&mut request, 1);
    put_text(&mut request, "沒有找到");
    put_text(&mut request, html);
    cards(&request)
}

#[test]
fn confirmed_empty_search_and_tag_are_distinct_from_broken_pages() {
    let zero = r#"<div id="bodywrap"><p class="result"><b>0</b> / <b>123,456</b></p></div>"#;
    let shell = r#"<div id="bodywrap"><div class="paginator"></div></div>"#;
    assert_eq!(feed(zero, true, false), Some(vec![0; 8]));
    assert_eq!(feed(shell, false, true), Some(vec![0; 8]));
    assert_eq!(
        feed("<p>沒有<span>找到</span></p>", true, false),
        Some(vec![0; 8])
    );
    assert!(feed(zero, false, false).is_none());
    assert!(feed(shell, true, false).is_none());
    assert!(feed(&zero.replace(">0<", ">4<"), true, false).is_none());
    assert!(feed(
        &format!("{zero}<div class='gallary_item'></div>"),
        true,
        false
    )
    .is_none());
    assert!(feed("<script>沒有找到</script><p>verify</p>", true, false).is_none());
    assert!(feed("<div id=bodywrap>verify</div>", false, true).is_none());
}

#[test]
fn page_cards_keep_localized_labels_and_raw_hrefs() {
    let html = r#"<div class="gallary_item">
       <div class="pic_box"><span class="sr_tags"><span class="sr_ctag">合集</span>連載中</span><img src="//cover/path.jpg"></div>
       <div class="title"><a href="/aid" title="title"></a></div>
       <div class="info_col">1,024張圖片，創建於2026-01-01</div></div>
       <div class="paginator"><span class="thispage">1</span><a href="/2">2</a><a href="/8">8</a></div>"#;
    let bytes = feed(html, false, false).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.int(), Some(8));
    assert_eq!(r.int(), Some(1));
    for field in [
        "/2",
        "/aid",
        "title",
        "//cover/path.jpg",
        "2026-01-01",
        "合集連載中 ",
    ] {
        assert_eq!(r.text(), Some(field));
    }
    assert_eq!(r.int(), Some(1024));
    assert_eq!(r.finish(), Some(()));
    assert_eq!(feed("<div>no results</div>", true, false), None);
}
