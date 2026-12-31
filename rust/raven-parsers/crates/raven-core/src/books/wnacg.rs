use super::*;
use crate::dom::{balanced, css, document, whole_text};
use scraper::ElementRef;

static COUNT: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"([0-9][0-9,]*)\s*[張张][圖图]片").unwrap());
static DATE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"\d{4}-\d{2}-\d{2}").unwrap());

// Kotlin's integer parsers accept decimal digits from other scripts.
fn decimal(text: &str) -> Option<i64> {
    if text.is_ascii() {
        return text.parse().ok();
    }
    static DIGIT: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"^\p{Nd}$").unwrap());
    let mut normalized = String::new();
    for ch in text.chars() {
        if ch.is_ascii() {
            normalized.push(ch);
            continue;
        }
        let is_digit = |c: char| DIGIT.is_match(c.encode_utf8(&mut [0; 4]));
        if !is_digit(ch) || ch.len_utf16() != 1 {
            return None;
        }
        // Unicode decimal digits are allocated in contiguous sets of ten.
        let offset = (0..ch as u32)
            .rev()
            .map_while(char::from_u32)
            .take_while(|&c| is_digit(c))
            .count();
        normalized.push(char::from(b'0' + (offset % 10) as u8));
    }
    normalized.parse().ok()
}

// Send hrefs back as untrusted strings. The site plugin validates their
// origin and resolves them against the requested URL before building items.
pub fn cards(input: &[u8]) -> Option<Vec<u8>> {
    let mut input = Reader(input);
    let search = input.int()? != 0;
    let tag = input.int()? != 0;
    let markers = input.strings()?;
    let html = input.text()?;
    input.finish()?;
    // Negative page numbers cannot occur in a valid listing. Keep the
    // ordinary pagination header for confirmed empty searches and tags.
    Some(card_page(html, search, tag, &markers).unwrap_or_else(|| (-1_i32).to_be_bytes().to_vec()))
}

fn card_page(html: &str, search: bool, tag: bool, markers: &[&str]) -> Option<Vec<u8>> {
    let doc = document(html)?;
    let mut max_page = 0;
    for page in doc.select(css!(".paginator a, .paginator span.thispage")) {
        let text = inline_text(page)?;
        if let Some(n) = decimal(&text).and_then(|value| i32::try_from(value).ok()) {
            max_page = max_page.max(n);
        }
    }
    let mut out = Vec::new();
    put_int(&mut out, max_page);
    let links: Vec<_> = doc.select(css!("span.thispage + a[href]")).collect();
    put_int(&mut out, links.len() as i32);
    for link in links {
        put_text(&mut out, link.attr("href")?);
    }
    let start = out.len();
    append_cards(&doc, &mut out)?;
    if out.len() == start {
        // An unrecognised or broken gallery isn't evidence of a zero-result search.
        if doc.select(css!(".gallary_item")).next().is_some() {
            return None;
        }
        let mut zero = false;
        if search {
            // The first number is the hit count. The following bold number
            // is the size of the complete site catalog, even for zero hits.
            for total in doc.select(css!("#bodywrap .result > b")) {
                if let Some(value) = decimal(inline_text(total)?.replace(',', "").trim()) {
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
                .select(css!("#bodywrap .paginator, #bodywrap .gallary_wrap"))
                .next()
                .is_some();
        if !zero && !tag_shell {
            let body = inline_text(doc.select(css!("body")).next()?)?;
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
    let selector = css!(".gallary_item");
    let title = css!(".title > a[href]");
    let image = css!("img");
    let details = css!(".info_col");
    let picture = css!(".pic_box");
    let tags = css!(".sr_tags");
    for card in doc.select(selector) {
        // A nested gallery owns its fields even if its parent is incomplete.
        let own = |el: &ElementRef<'_>| {
            el.ancestors()
                .filter_map(ElementRef::wrap)
                .find(|node| selector.matches(node))
                == Some(card)
        };
        let Some(link) = card.select(title).find(own) else {
            continue;
        };
        let text = inline_text(link)?;
        let name = if text.is_empty() {
            link.attr("title").unwrap_or_default()
        } else {
            &text
        };
        let cover = card
            .select(image)
            .find(own)
            .and_then(|node| node.attr("src"))
            .unwrap_or_default();
        let info = match card.select(details).find(own) {
            Some(item) => inline_text(item)?,
            None => String::new(),
        };
        let pages = COUNT
            .captures(&info)
            .and_then(|m| m[1].replace(',', "").parse::<i32>().ok())
            .unwrap_or(-1);
        let date = DATE.find(&info).map(|m| m.as_str()).unwrap_or_default();
        let mut labels = String::new();
        if let Some(container) = card.select(picture).find(own) {
            for tag in std::iter::once(container)
                .filter(|el| tags.matches(el))
                .chain(container.select(tags).filter(own))
            {
                labels.push_str(&inline_text(tag)?);
                labels.push(' ');
            }
        }
        for field in [link.attr("href")?, name, cover, date, &labels] {
            put_text(out, field);
        }
        put_int(out, pages);
        if out.len() > crate::MAX_BYTES {
            return None;
        }
    }
    Some(())
}

pub(super) fn detail(input: &[u8]) -> Option<Vec<u8>> {
    let doc = document(std::str::from_utf8(input).ok()?)?;
    let title = catalog::clean(&inline_text(doc.select(css!("h2")).next()?)?);
    if title.is_empty() {
        return None;
    }
    let uploader = doc
        .select(css!(".uwuinfo p"))
        .next()
        .map_or_else(|| Some(String::new()), inline_text)?;
    let cover = doc
        .select(css!(".uwthumb img"))
        .next()
        .and_then(|el| el.attr("src"))
        .unwrap_or_default();
    let mut category = None;
    let mut count = None;
    let mut date = String::new();
    let mut description = None;
    for label in doc.select(css!(".uwconn label")) {
        let text = catalog::clean(&inline_text(label)?);
        if category.is_none() && (text.starts_with("分類：") || text.starts_with("分类：")) {
            category = Some(text.split_once('：')?.1.trim().to_owned());
        }
        if count.is_none() && (text.starts_with("頁數：") || text.starts_with("页数：")) {
            let field = text.split_once('：')?.1.trim();
            let digits = field
                .split(|c: char| !c.is_ascii_digit() && c != ',')
                .next()?;
            count = Some(if field.starts_with(|c: char| c.is_ascii_digit()) {
                digits.replace(',', "").parse::<i32>().unwrap_or(-1)
            } else {
                -1
            });
        }
        if date.is_empty() {
            date = DATE
                .find(&text)
                .map(|m| m.as_str().to_owned())
                .unwrap_or_default();
        }
    }
    for p in doc.select(css!(".uwconn p")) {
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
        category.as_deref().unwrap_or_default(),
        &date,
        description.as_deref().unwrap_or_default(),
    ] {
        put_text(&mut out, field);
    }
    put_int(&mut out, count.unwrap_or(-1));
    let slides: Vec<_> = doc
        .select(css!("a[href]"))
        .filter_map(|node| node.attr("href"))
        .filter(|s| s.to_ascii_lowercase().contains("photos-slide-aid-"))
        .collect();
    // Only slide hrefs used Document.absUrl in the original reader.
    if let Some(base) = doc.select(css!("base[href]")).next() {
        put_int(&mut out, -1);
        put_text(&mut out, base.attr("href")?);
    }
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
    for link in doc.select(css!(".sr_compact a.tagshow[data-chid][href]")) {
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
    let tags: Vec<_> = doc.select(css!(".addtags a.tagshow[href]")).collect();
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
    Some(legacy_pages(input).unwrap_or_default())
}

fn legacy_pages(input: &[u8]) -> Option<Vec<u8>> {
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
        "<html>",
        "var imglist = []",
        "var imglist = [{url:'a',url:'b'}]",
        "var imglist = [{url:read()}]",
        "var imglist = [{url:'abc'+suffix}]",
        "var imglist = [{url:'/themes/weitu/images/bg/shoucang.jpg'}]",
        "var imglist = [{url:'a'}, {caption:'b'}]",
    ] {
        assert_eq!(legacy(bad.as_bytes()), Some(Vec::new()));
    }
}

enum SlideError {
    MissingData = -1,
    MissingArray = -2,
    InvalidArray = -3,
}

pub(super) fn slides(input: &[u8]) -> Option<Vec<u8>> {
    let html = std::str::from_utf8(input).ok()?;
    let mut out = Vec::new();
    match slide_pages(html) {
        Ok(pages) => {
            put_int(&mut out, pages.len() as i32);
            for page in pages {
                put_text(&mut out, &page);
            }
        }
        Err(error) => put_int(&mut out, error as i32),
    }
    Some(out)
}

fn fnv32(input: &str) -> u32 {
    let mut h = 2166136261u32;
    for b in input.bytes() {
        h ^= b as u32;
        h = h.wrapping_mul(16777619);
    }
    h
}

fn decode_wnacg_path(b64: &str, k1: u32, idx: u32) -> Option<String> {
    use base64::Engine as _;
    let mut bytes = base64::engine::general_purpose::STANDARD.decode(b64).ok()?;
    let mut x = k1 ^ idx.wrapping_mul(2654435761);
    if x == 0 {
        x = 0x9E3779B9;
    }
    for byte in &mut bytes {
        x ^= x << 13;
        x ^= x >> 17;
        x ^= x << 5;
        *byte ^= (x & 0xFF) as u8;
    }
    String::from_utf8(bytes).ok()
}

fn strip_trailing_comma(array: &str) -> String {
    if let Some(prefix) = array[..array.len() - 1].trim_end().strip_suffix(',') {
        format!("{prefix}]")
    } else {
        array.to_owned()
    }
}

fn json_array_field(object: &str, key: &str) -> Option<String> {
    let needle = format!("\"{key}\"");
    let (prefix, field) = object.split_once(&needle)?;
    if !prefix.trim_end().ends_with(['{', ',']) {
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
    Some(strip_trailing_comma(array))
}

fn json_string_field(object: &str, key: &str) -> Option<String> {
    let needle = format!("\"{key}\"");
    let (prefix, field) = object.split_once(&needle)?;
    if !prefix.trim_end().ends_with(['{', ',']) {
        return None;
    }
    let value = field.trim_start().strip_prefix(':')?.trim_start();
    if !value.starts_with('"') {
        return None;
    }
    let mut escaped = false;
    let mut end = None;
    for (idx, ch) in value.char_indices().skip(1) {
        if escaped {
            escaped = false;
        } else if ch == '\\' {
            escaped = true;
        } else if ch == '"' {
            end = Some(idx + 1);
            break;
        }
    }
    let end = end?;
    if !value[end..].trim_start().starts_with([',', '}']) {
        return None;
    }
    serde_json::from_str(&value[..end]).ok()
}

fn slide_pages(html: &str) -> Result<Vec<String>, SlideError> {
    use SlideError::*;
    let (_, payload) = html.split_once("mReader.initData(").ok_or(MissingData)?;
    // The surrounding initializer can contain executable expressions. Only
    // deserialize the page array, never evaluate the initializer itself.
    let object = balanced(payload, b'{', b'}').ok_or(MissingData)?;
    let (prefix, field) = object.split_once("\"page_url\"").ok_or(MissingArray)?;
    if !prefix.trim_end().ends_with(['{', ',']) || field.contains("\"page_url\"") {
        return Err(InvalidArray);
    }
    let value = field
        .trim_start()
        .strip_prefix(':')
        .ok_or(MissingArray)?
        .trim_start();
    if !value.starts_with('[') {
        return Err(MissingArray);
    }
    let array = balanced(value, b'[', b']').ok_or(MissingArray)?;
    if !value[array.len()..].trim_start().starts_with([',', '}']) {
        return Err(InvalidArray);
    }
    // The reader uses a JavaScript array with an optional final comma.
    // Only strip that delimiter. Preserve commas/brackets inside the URLs.
    let array = strip_trailing_comma(array);
    let mut pages: Vec<String> = serde_json::from_str(&array).map_err(|_| InvalidArray)?;

    // Decode anti-mirror encrypted continuation pages when h_sig matches wnacg.com.
    const HOST: &str = "wnacg.com";
    const SALT_A: &str = "rM9#kL2$vP7!qX4";
    const SALT_B: &str = "wN5@cG8^tB3&zH6";
    if let (Some(h_sig), Some(h_map_json), Some(p_enc_json)) = (
        json_string_field(object, "h_sig"),
        json_array_field(object, "h_map"),
        json_array_field(object, "p_enc"),
    ) {
        let expected_sig = format!("{:08x}", fnv32(&format!("{HOST}|{SALT_B}")));
        if h_sig == expected_sig {
            let h_map: Vec<String> = serde_json::from_str(&h_map_json).map_err(|_| InvalidArray)?;
            let p_enc: Vec<(usize, String)> =
                serde_json::from_str(&p_enc_json).map_err(|_| InvalidArray)?;
            let k1 = fnv32(&format!("{HOST}|{SALT_A}"));
            let base_len = pages.len();
            for (j, (h_idx, b64)) in p_enc.into_iter().enumerate() {
                let host_prefix = h_map.get(h_idx).ok_or(InvalidArray)?;
                let idx = u32::try_from(base_len + j).map_err(|_| InvalidArray)?;
                let path = decode_wnacg_path(&b64, k1, idx).ok_or(InvalidArray)?;
                pages.push(format!("{host_prefix}{path}"));
            }
        }
    }
    Ok(pages)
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
    assert_eq!(r.int(), Some(2));
    assert_eq!(r.text(), Some("/a"));
    assert_eq!(r.text(), Some("//b"));
    assert!(r.finish().is_some());
    let script = br#"mReader.initData({"extra":f('}'),"page_url":["a]b","c", ],"more":g()})"#;
    let bytes = slides(script).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.int(), Some(2));
    assert_eq!(r.text(), Some("a]b"));
    assert_eq!(r.text(), Some("c"));
    assert!(r.finish().is_some());
}

#[test]
fn slide_count_distinguishes_empty_data_from_reader_errors() {
    for (body, status) in [
        (r#"mReader.initData({"page_url":[]})"#, 0_i32),
        ("", -1),
        (r#"mReader.initData({"page_url":["a"]"#, -1),
        (r#"mReader.initData({"thumb":["a"]})"#, -2),
        (r#"mReader.initData({"page_url":f(["a"])})"#, -2),
        (r#"mReader.initData({"page_url":["a"] + b})"#, -3),
        (
            r#"mReader.initData({"page_url":["a"],"page_url":["b"]})"#,
            -3,
        ),
        (r#"mReader.initData({"page_url":[null]})"#, -3),
        (r#"mReader.initData({"page_url":[false]})"#, -3),
    ] {
        assert_eq!(slides(body.as_bytes()), Some(status.to_be_bytes().to_vec()));
    }
    assert!(slides(&[0xff]).is_none());
}

#[test]
fn slide_pages_decode_p_enc_when_h_sig_matches_and_preserve_preview_on_mismatch() {
    use base64::Engine as _;
    let k1 = fnv32("wnacg.com|rM9#kL2$vP7!qX4");
    let h_sig = format!("{:08x}", fnv32("wnacg.com|wN5@cG8^tB3&zH6"));
    let encode = |path: &str, idx: u32| {
        let mut x = k1 ^ idx.wrapping_mul(2654435761);
        if x == 0 {
            x = 0x9E3779B9;
        }
        let enc: Vec<u8> = path
            .bytes()
            .map(|b| {
                x ^= x << 13;
                x ^= x >> 17;
                x ^= x << 5;
                b ^ (x & 0xFF) as u8
            })
            .collect();
        base64::engine::general_purpose::STANDARD.encode(enc)
    };
    let e2 = encode("/data/10/003.webp", 2);
    let script = format!(
        r#"mReader.initData({{"page_url":["//img2.wnimg1.ru/001.jpg","//img2.wnimg1.ru/002.jpg"],"h_map":["//img5.qy0.ru"],"h_sig":"{h_sig}","p_enc":[[0,"{e2}"]]}});"#
    );
    let bytes = slides(script.as_bytes()).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.int(), Some(3));
    assert_eq!(r.text(), Some("//img2.wnimg1.ru/001.jpg"));
    assert_eq!(r.text(), Some("//img2.wnimg1.ru/002.jpg"));
    assert_eq!(r.text(), Some("//img5.qy0.ru/data/10/003.webp"));
    assert!(r.finish().is_some());

    let mismatched = script.replace(&h_sig, "00000000");
    let bytes = slides(mismatched.as_bytes()).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.int(), Some(2));
    assert_eq!(r.text(), Some("//img2.wnimg1.ru/001.jpg"));
    assert_eq!(r.text(), Some("//img2.wnimg1.ru/002.jpg"));
    assert!(r.finish().is_some());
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
    for (html, search, tag) in [
        (zero, false, false),
        (shell, true, false),
        (&zero.replace(">0<", ">4<"), true, false),
        (
            &format!("{zero}<div class='gallary_item'></div>"),
            true,
            false,
        ),
        ("<script>沒有找到</script><p>verify</p>", true, false),
        ("<div id=bodywrap>verify</div>", false, true),
        ("", false, false),
        ("<html>not a gallery</html>", false, false),
    ] {
        assert_eq!(feed(html, search, tag).unwrap(), (-1_i32).to_be_bytes());
    }
    assert!(cards(&[0; 12]).is_none());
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
    assert_eq!(
        feed("<div>no results</div>", true, false).unwrap(),
        (-1_i32).to_be_bytes()
    );
}

#[test]
fn localized_search_totals_and_pagination_keep_empty_evidence_strict() {
    let zero = "<div id='bodywrap'><p class='result'><b>０</b><b>２３</b></p></div>";
    assert_eq!(feed(zero, true, false), Some(vec![0; 8]));
    assert_eq!(
        feed(
            &format!("{}沒有找到", zero.replace('０', "３")),
            true,
            false
        )
        .unwrap(),
        (-1_i32).to_be_bytes()
    );

    let page = format!("{zero}<div class='paginator'><a>下一頁２</a><a>１２</a></div>");
    let bytes = feed(&page, true, false).unwrap();
    assert_eq!(Reader(&bytes).int(), Some(12));
}

#[test]
fn nested_cards_do_not_borrow_their_childrens_fields() {
    let html = "<div class='gallary_item'><div class='title'><a href='/first'>First</a></div>
      <div class='gallary_item'><img src='second.jpg'><div class='title'><a href='/second'>Second</a></div></div></div>";
    let bytes = feed(html, false, false).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!((r.int(), r.int()), (Some(0), Some(0)));
    for (href, title, cover) in [("/first", "First", ""), ("/second", "Second", "second.jpg")] {
        for field in [href, title, cover, "", ""] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.int(), Some(-1));
    }
    assert_eq!(r.finish(), Some(()));
}

#[test]
fn base_and_optional_metadata_keep_first_labels_and_clean_bom() {
    let html = "<base href='//other.test/'><h2>前<span>后</span></h2>
      <div class='uwconn'><label>分類：</label><label>分類：second</label>
      <label>&#xfeff;頁數：<b>21</b> 張</label><p>简介：甲<br>乙</p></div>
      <a href='/photos-slide-aid-12.html'>View</a>";
    let bytes = detail(html.as_bytes()).unwrap();
    let mut r = Reader(&bytes);
    for field in ["前后", "", "", "", "", "甲\n乙"] {
        assert_eq!(r.text(), Some(field));
    }
    assert_eq!(r.int(), Some(21));
    assert_eq!(r.int(), Some(-1));
    assert_eq!(r.text(), Some("//other.test/"));
    assert_eq!(r.strings(), Some(vec!["/photos-slide-aid-12.html"]));
    let bytes = detail(html.replace("21", "unknown").as_bytes()).unwrap();
    let mut r = Reader(&bytes);
    for _ in 0..6 {
        r.text().unwrap();
    }
    assert_eq!(r.int(), Some(-1));
    assert!(detail(b"<h2> </h2>").is_none());
}
