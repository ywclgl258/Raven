//! Extract public catalog rows in a single pass. Kotlin validates every URL
//! with the same site descriptor and resolves relative links with Jsoup.
use super::*;
use crate::dom::document;
use reqwest::Url;
use scraper::{ElementRef, Html, Selector};
use serde_json::Value;
use std::collections::HashSet;

fn first<'a>(node: ElementRef<'a>, selector: &Selector) -> Option<ElementRef<'a>> {
    if selector.matches(&node) {
        Some(node)
    } else {
        node.select(selector).next()
    }
}

fn field(node: ElementRef<'_>, selector: &Selector) -> Option<String> {
    first(node, selector).map_or_else(|| Some(String::new()), inline_text)
}

pub(super) fn listing(mut input: Reader<'_>) -> Option<Vec<u8>> {
    let rank = input.int()? != 0;
    let markers = input.strings()?;
    let html = input.text()?;
    let canonical = if input.0.is_empty() {
        None
    } else {
        Some(input.text()?)
    };
    input.finish()?;
    let doc = document(html)?;
    static EMPTY: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"empty[-_ ]?(list|state|result)").unwrap());
    if doc
        .select(&Selector::parse("[class]").ok()?)
        .any(|node| EMPTY.is_match(node.attr("class").unwrap_or_default()))
    {
        return Some(1_i32.to_be_bytes().to_vec());
    }
    // Match Jsoup's normalised visible text. Removing all spaces would
    // invent markers across unrelated nodes, e.g. "no" and "data".
    let body = inline_text(doc.root_element())?.to_ascii_lowercase();
    if body.contains("未找到相关漫画")
        || body.contains("没有找到相关结果")
        || markers
            .iter()
            .any(|s| !s.is_empty() && body.contains(&s.to_ascii_lowercase()))
    {
        return Some(1_i32.to_be_bytes().to_vec());
    }
    listing_rows(&doc, rank, true, page_base(&doc, canonical)?.as_ref())
}

// Raw HTML callers cannot safely resolve a document base without a request URL.
fn page_base(doc: &Html, canonical: Option<&str>) -> Option<Option<Url>> {
    let Some(base) = doc.select(&Selector::parse("base[href]").ok()?).next() else {
        return Some(None);
    };
    let page = Url::parse(canonical?).ok()?;
    Some(Some(page.join(base.attr("href")?.trim()).unwrap_or(page)))
}

fn put_href(out: &mut Vec<u8>, base: Option<&Url>, href: &str) -> Option<()> {
    if let Some(base) = base.filter(|_| !href.is_empty()) {
        let target = base.join(href.trim()).ok();
        put_text(out, target.as_ref().map(Url::as_str).unwrap_or_default());
    } else {
        put_text(out, href);
    }
    (out.len() <= crate::MAX_BYTES).then_some(())
}

fn listing_rows(doc: &Html, rank: bool, pagination: bool, base: Option<&Url>) -> Option<Vec<u8>> {
    let link = Selector::parse("a[href]").ok()?;
    let ranked = Selector::parse(".mobile-rank-card a.mobile-rank-cover").ok()?;
    let card =
        Selector::parse(".mobile-rank-card, .card, li, .comic-card, .item, article, .book-item")
            .ok()?;
    let title = Selector::parse(".title, .comic-title, h2, h3, h4").ok()?;
    let image = Selector::parse("img").ok()?;
    let meta = Selector::parse(".meta").ok()?;
    let labels = Selector::parse(".mobile-rank-card p").ok()?;
    let status = Selector::parse(".genre").ok()?;
    let score = Selector::parse(".score").ok()?;

    let mut seen = HashSet::new();
    let mut out = Vec::new();
    // Only op 363 carries a status. Op 387 embeds bare related rows.
    if pagination {
        put_int(&mut out, 1);
    }
    for anchor in doc.select(&link) {
        let href = anchor.attr("href")?;
        if rank {
            if !ranked.matches(&anchor) {
                continue;
            }
        } else {
            if pagination && href.contains('?') {
                put_int(&mut out, 0);
                put_href(&mut out, base, href)?;
            }
            if !href.to_ascii_lowercase().contains("comic.php?id=") {
                continue;
            }
        }
        let row = std::iter::once(anchor)
            .chain(anchor.ancestors().filter_map(ElementRef::wrap))
            .find(|el| card.matches(el))
            .unwrap_or(anchor);
        // Cover and title anchors commonly target the same comic. Keep
        // pagination links in order and emit only the first usable card.
        if seen.contains(&(row.id(), href)) {
            continue;
        }
        let img = first(row, &image);
        let attr = |key| img.and_then(|e| e.attr(key)).unwrap_or_default();
        let mut name = field(row, &title)?;
        if name.is_empty() {
            name = match [anchor.attr("title").unwrap_or_default(), attr("alt")]
                .into_iter()
                .find(|s| !s.trim().is_empty())
            {
                Some(value) => value.to_owned(),
                None => inline_text(anchor)?,
            };
        }
        if catalog::clean(&name).is_empty() {
            continue;
        }
        seen.insert((row.id(), href));
        let info = field(row, &meta)?;
        let mut parts = info.split('·').map(str::trim).filter(|s| !s.is_empty());
        let author = parts.next().unwrap_or_default();
        let tags = if rank {
            field(row, &labels)?
        } else {
            String::new()
        };
        let mut distinct = HashSet::new();
        let topics: Vec<_> = if rank {
            tags.split('/')
                .map(str::trim)
                .filter(|s| !s.is_empty() && distinct.insert(*s))
                .collect()
        } else {
            parts.filter(|s| distinct.insert(*s)).collect()
        };
        put_int(&mut out, 1);
        put_href(&mut out, base, href)?;
        for text in [
            &name,
            attr("data-src"),
            attr("data-original"),
            attr("src"),
            author,
            &field(row, &status)?,
            &field(row, &score)?,
        ] {
            put_text(&mut out, text);
        }
        put_int(&mut out, topics.len() as i32);
        for topic in topics {
            put_text(&mut out, topic);
        }
        if out.len() > crate::MAX_BYTES {
            return None;
        }
    }
    if pagination && seen.is_empty() {
        return Some(vec![0; 4]);
    }
    Some(out)
}

struct Chapter {
    id: String,
    title: String,
    locked: bool,
}

fn chapter_id(href: &str) -> Option<&str> {
    let id = href.split_once("id=")?.1.split(['&', '#']).next()?;
    (!id.is_empty() && id.bytes().all(|b| b.is_ascii_digit())).then_some(id)
}

// serde_json::Value sorts object keys. Read sibling branches in source order
// so the first metadata value and first duplicate chapter title stay stable.
#[derive(Default)]
struct JsonLd {
    fields: serde_json::Map<String, Value>,
    children: Vec<JsonLd>,
}

impl<'de> serde::Deserialize<'de> for JsonLd {
    fn deserialize<D: serde::Deserializer<'de>>(deserializer: D) -> Result<Self, D::Error> {
        struct Tree;
        impl<'de> serde::de::Visitor<'de> for Tree {
            type Value = JsonLd;
            fn expecting(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                f.write_str("JSON-LD")
            }
            fn visit_map<A: serde::de::MapAccess<'de>>(
                self,
                mut map: A,
            ) -> Result<JsonLd, A::Error> {
                let mut node = JsonLd::default();
                while let Some(key) = map.next_key::<String>()? {
                    match key.as_str() {
                        "@type"
                        | "url"
                        | "name"
                        | "isAccessibleForFree"
                        | "description"
                        | "dateModified"
                        | "datePublished"
                        | "author"
                        | "genre" => {
                            node.fields.insert(key, map.next_value()?);
                        }
                        _ => {
                            let child: JsonLd = map.next_value()?;
                            if !child.fields.is_empty() || !child.children.is_empty() {
                                node.children.push(child);
                            }
                        }
                    }
                }
                Ok(node)
            }
            fn visit_seq<A: serde::de::SeqAccess<'de>>(
                self,
                mut seq: A,
            ) -> Result<JsonLd, A::Error> {
                let mut node = JsonLd::default();
                while let Some(child) = seq.next_element()? {
                    node.children.push(child);
                }
                Ok(node)
            }
            fn visit_str<E>(self, _: &str) -> Result<JsonLd, E> {
                Ok(JsonLd::default())
            }
            fn visit_unit<E>(self) -> Result<JsonLd, E> {
                Ok(JsonLd::default())
            }
            fn visit_bool<E>(self, _: bool) -> Result<JsonLd, E> {
                Ok(JsonLd::default())
            }
            fn visit_u64<E>(self, _: u64) -> Result<JsonLd, E> {
                Ok(JsonLd::default())
            }
            fn visit_i64<E>(self, _: i64) -> Result<JsonLd, E> {
                Ok(JsonLd::default())
            }
            fn visit_f64<E>(self, _: f64) -> Result<JsonLd, E> {
                Ok(JsonLd::default())
            }
        }
        deserializer.deserialize_any(Tree)
    }
}

impl JsonLd {
    fn collect(self, rows: &mut Vec<Chapter>, meta: &mut Option<&mut Metadata>) -> Option<()> {
        let node = Value::Object(self.fields);
        if let Some(kind) = node["@type"].as_str() {
            if ["ComicStory", "Book", "CreativeWork", "ComicSeries"]
                .iter()
                .any(|name| kind.trim().eq_ignore_ascii_case(name))
            {
                if let Some(meta) = meta {
                    meta.merge_work(&node);
                }
            }
        }
        let href = node["url"].as_str().unwrap_or_default().trim();
        if href.contains("chapter.php?id=") {
            let locked = match &node["isAccessibleForFree"] {
                Value::Null => false,
                Value::Bool(value) => !value,
                _ => return None,
            };
            let name = match &node["name"] {
                Value::Null => "",
                Value::String(name) => name.trim(),
                _ => return None,
            };
            rows.push(Chapter {
                id: chapter_id(href)?.to_owned(),
                title: name.to_owned(),
                locked,
            });
        }
        for child in self.children {
            child.collect(rows, meta)?;
        }
        Some(())
    }
}

pub(super) fn chapters(input: &[u8]) -> Option<Vec<u8>> {
    let doc = document(std::str::from_utf8(input).ok()?)?;
    let structured = read_json_ld(&doc, None)?;
    chapter_rows(&doc, structured, false)
}

fn read_json_ld(doc: &Html, mut meta: Option<&mut Metadata>) -> Option<Vec<Chapter>> {
    let mut structured = Vec::new();
    for script in doc.select(&Selector::parse("script[type]").ok()?) {
        if script
            .attr("type")?
            .trim()
            .eq_ignore_ascii_case("application/ld+json")
        {
            let value: JsonLd = serde_json::from_str(&script.text().collect::<String>()).ok()?;
            value.collect(&mut structured, &mut meta)?;
        }
    }
    Some(structured)
}

fn chapter_rows(doc: &Html, structured: Vec<Chapter>, counted: bool) -> Option<Vec<u8>> {
    let mut visible = Vec::new();
    for anchor in doc.select(&Selector::parse("a[href]").ok()?) {
        let href = anchor.attr("href")?;
        if !href.to_ascii_lowercase().contains("chapter.php?id=") {
            continue;
        }
        let id = chapter_id(href)?;
        let title = match anchor.attr("title").filter(|s| !s.trim().is_empty()) {
            Some(s) => s.to_owned(),
            None => inline_text(anchor)?,
        };
        let title = catalog::clean(&title);
        let locked = anchor
            .value()
            .classes()
            .any(|s| s.eq_ignore_ascii_case("locked"))
            || matches!(anchor.attr("data-locked"), Some("1" | "true"))
            || title.contains("已锁定")
            || title.contains("已鎖定");
        visible.push(Chapter {
            id: id.to_owned(),
            title,
            locked,
        });
    }

    let source = if structured.is_empty() {
        &visible
    } else {
        &structured
    };
    if !counted
        && source.is_empty()
        && doc
            .select(
                &Selector::parse(
                    "h1, .chapter-list, #chapters, script[type='application/ld+json']",
                )
                .ok()?,
            )
            .next()
            .is_none()
    {
        return None;
    }
    let restricted: HashSet<_> = structured
        .iter()
        .chain(&visible)
        .filter(|c| c.locked)
        .map(|c| &c.id)
        .collect();
    let mut ids = HashSet::new();
    let mut rows: Vec<_> = source.iter().filter(|c| ids.insert(&c.id)).collect();
    rows.sort_by_key(|c| c.id.parse::<i64>().unwrap_or(i64::MAX));
    let mut out = Vec::new();
    let header = if counted {
        rows.len() as i32
    } else {
        visible.iter().any(|c| !ids.contains(&c.id)).into()
    };
    put_int(&mut out, header);
    for chapter in rows {
        put_text(&mut out, &chapter.id);
        put_text(&mut out, &chapter.title);
        put_int(&mut out, restricted.contains(&chapter.id).into());
    }
    Some(out)
}

#[derive(Default)]
struct Metadata {
    authors: Vec<(String, String)>,
    genres: Vec<(String, Option<String>)>,
    description: String,
    date: String,
}

impl Metadata {
    fn merge_work(&mut self, work: &Value) {
        if self.description.is_empty() {
            self.description = catalog::clean(&catalog::primitive(&work["description"]));
        }
        if self.date.is_empty() {
            self.date = catalog::field(work, &["dateModified", "datePublished"]);
        }
        let authors = match &work["author"] {
            Value::Array(list) => list.as_slice(),
            value => std::slice::from_ref(value),
        };
        for author in authors {
            let name = catalog::clean(&catalog::primitive(if author.is_object() {
                &author["name"]
            } else {
                author
            }));
            if !name.is_empty() {
                self.authors.push((name, String::new()));
            }
        }
        let mut genre = |value: &str| {
            let name = catalog::clean(value);
            if !name.is_empty() {
                self.genres.push((name, None));
            }
        };
        match &work["genre"] {
            Value::Array(list) => {
                for item in list {
                    genre(&catalog::primitive(item));
                }
            }
            value => {
                for item in catalog::primitive(value).split([',', '、', '/']) {
                    genre(item);
                }
            }
        }
    }
}

fn meta_content<'a>(doc: &'a Html, attribute: &str, key: &str) -> Option<&'a str> {
    let selector = Selector::parse("meta").ok()?;
    Some(
        doc.select(&selector)
            .find(|node| {
                node.attr(attribute)
                    .is_some_and(|s| s.trim().eq_ignore_ascii_case(key))
            })
            .and_then(|node| node.attr("content"))
            .unwrap_or_default()
            .trim(),
    )
}

pub(super) fn detail(input: &[u8]) -> Option<Vec<u8>> {
    let (html, canonical) = if input.first() == Some(&0) {
        let mut frame = Reader(input);
        let fields = (frame.text()?, Some(frame.text()?));
        frame.finish()?;
        fields
    } else {
        (std::str::from_utf8(input).ok()?, None)
    };
    let doc = document(html)?;
    let base = page_base(&doc, canonical)?;
    let mut meta = Metadata::default();
    let structured = read_json_ld(&doc, Some(&mut meta))?;
    let title = field(doc.root_element(), &Selector::parse("h1").ok()?)?;
    let cover = meta_content(&doc, "property", "og:image")?;
    if meta.description.is_empty() {
        let intro = field(
            doc.root_element(),
            &Selector::parse(".comic-intro, .intro, .comic-desc, .summary, p.description").ok()?,
        )?;
        meta.description = catalog::clean(if intro.trim().is_empty() {
            meta_content(&doc, "name", "description")?
        } else {
            &intro
        });
    }
    let mut status = "";
    let info = Selector::parse(
        ".comic-info, .detail-info, .comic-meta, .cinema-info .meta, .mobile-comic-hero-info",
    )
    .ok()?;
    for node in doc.select(&info) {
        for text in node.text() {
            if text.contains("已完结") || text.contains("已完結") {
                status = "已完结";
            } else if status.is_empty() && (text.contains("连载中") || text.contains("連載中"))
            {
                status = "连载中";
            }
        }
    }
    for node in doc.select(&Selector::parse(".mobile-comic-tags").ok()?) {
        if let Some(name) = inline_text(node)?.strip_prefix("作者：") {
            if !name.trim().is_empty() {
                meta.authors.push((name.trim().to_owned(), String::new()));
            }
            break;
        }
    }
    let author_link = Selector::parse(".comic-author a, .author a").ok()?;
    for anchor in doc.select(&Selector::parse("a").ok()?) {
        let href = anchor.attr("href").unwrap_or_default();
        let lower = href.to_ascii_lowercase();
        if lower.contains("category.php?cid=") || lower.contains("category.php?tid=") {
            let label = catalog::clean(&inline_text(anchor)?);
            if !label.is_empty() {
                meta.genres.push((label, Some(href.to_owned())));
            }
        }
        if lower.contains("author") || author_link.matches(&anchor) {
            let name = catalog::clean(&inline_text(anchor)?);
            if !name.is_empty() {
                meta.authors.push((name, href.to_owned()));
            }
        }
    }
    let mut out = Vec::new();
    for value in [title.as_str(), cover, status, &meta.date, &meta.description] {
        put_text(&mut out, value);
    }
    put_int(&mut out, meta.authors.len() as i32);
    for (name, href) in meta.authors {
        put_text(&mut out, &name);
        put_href(&mut out, base.as_ref(), &href)?;
    }
    put_int(&mut out, meta.genres.len() as i32);
    for (name, href) in meta.genres {
        put_text(&mut out, &name);
        put_href(&mut out, base.as_ref(), href.as_deref().unwrap_or_default())?;
    }
    out.extend(chapter_rows(&doc, structured, true)?);
    out.extend(listing_rows(&doc, false, false, base.as_ref())?);
    Some(out)
}

pub(super) fn chapter_page(input: &[u8]) -> Option<Vec<u8>> {
    let html = std::str::from_utf8(input).ok()?;
    if !html.contains('<') {
        return None;
    }
    let doc = document(html)?;
    let stream = doc
        .select(&Selector::parse(".comic-page-stream").ok()?)
        .next();
    let title = doc
        .select(&Selector::parse("title").ok()?)
        .next()
        .map_or_else(|| Some(String::new()), inline_text)?;
    let mut comic = "";
    for link in doc.select(&Selector::parse("a[href]").ok()?) {
        let href = link.attr("href")?;
        if href.to_ascii_lowercase().contains("comic.php?id=") {
            comic = href
                .split_once("id=")
                .and_then(|(_, rest)| rest.split('&').next())
                .filter(|id| id.bytes().all(|b| b.is_ascii_digit()))
                .unwrap_or_default();
            break;
        }
    }
    let images = Selector::parse(if stream.is_some() {
        "img.reading-image"
    } else {
        ".reader-images img, .chapter-images img"
    })
    .ok()?;
    let mut out = Vec::new();
    put_text(&mut out, comic);
    put_text(&mut out, title.split("漫画在线阅读").next()?);
    if stream.is_none() {
        static LEGACY: LazyLock<Regex> = LazyLock::new(|| {
            Regex::new(r#"https://img\.guazicdn\.com/th/comics/chapters/[^\s"'<>\\]+"#).unwrap()
        });
        let start = out.len();
        for image in LEGACY.find_iter(html) {
            put_text(&mut out, &image.as_str().replace("&amp;", "&"));
            put_text(&mut out, "");
            put_text(&mut out, "");
        }
        if out.len() > start {
            return Some(out);
        }
    }
    for image in stream.unwrap_or_else(|| doc.root_element()).select(&images) {
        for name in ["data-src", "data-original", "src"] {
            put_text(&mut out, image.attr(name).unwrap_or_default());
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    fn read(rank: bool, html: &str) -> Option<Vec<u8>> {
        let mut input = Vec::new();
        put_int(&mut input, rank.into());
        put_int(&mut input, 2);
        put_text(&mut input, "暂无数据");
        put_text(&mut input, "No results");
        put_text(&mut input, html);
        listing(Reader(&input))
    }

    #[test]
    fn detail_merges_json_and_links_while_keeping_all_locks() {
        let html = r#"<meta property="og:image" content="//images.test/cover">
        <script type="application/ld+json">{"@graph":[{"@type":"Book","author":[{"name":"A"},"B"],
        "genre":"one、two","description":"brief  text","datePublished":"2026",
        "hasPart":[{"url":"chapter.php?id=1","name":"First"}]}]}</script>
        <h1>Work</h1><div class="comic-info"><span>已完結</span></div>
        <a href="category.php?cid=11">one</a><a class="locked" href="chapter.php?id=1">One</a>"#;
        let bytes = detail(html.as_bytes()).unwrap();
        let mut r = Reader(&bytes);
        for value in [
            "Work",
            "//images.test/cover",
            "已完结",
            "2026",
            "brief text",
        ] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(2));
        for value in ["A", "", "B", ""] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(3));
        for value in ["one", "", "two", "", "one", "category.php?cid=11"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("1"));
        assert_eq!(r.text(), Some("First"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.finish(), Some(()));
        assert!(detail(format!("<base href='/'>{html}").as_bytes()).is_none());
    }

    #[test]
    fn chapter_stream_excludes_previews_and_rejects_bare_urls() {
        let html = r#"<title>Second 漫画在线阅读 - site</title><a href="/comic.php?id=2&amp;sort=hits">Book</a>
            <div class="reader-images"><img src="preview"></div>
            <div class="comic-page-stream"><img class="reading-image" data-src="//example.test/a" src="/placeholder"></div>"#;
        let bytes = chapter_page(html.as_bytes()).unwrap();
        let mut result = Reader(&bytes);
        for field in ["2", "Second ", "//example.test/a", "", "/placeholder"] {
            assert_eq!(result.text(), Some(field));
        }
        assert!(result.finish().is_some());
        assert!(chapter_page(b"https://img.guazicdn.com/th/comics/chapters/1.jpg").is_none());
    }

    #[test]
    fn structural_empty_state_wins_over_recommendations() {
        for marker in [
            "<div class='empty_list'></div>",
            "<p class='empty state'></p>",
            "未找到相关漫画",
            "没有找到相关结果",
        ] {
            let html =
                format!("{marker}<a href='comic.php?id=4'>Other</a><a href='?page=2'>Next</a>");
            assert_eq!(read(false, &html), Some(vec![0, 0, 0, 1]));
        }
    }

    #[test]
    fn unknown_listing_discards_pagination_but_truncated_requests_still_fail() {
        for rank in [false, true] {
            for html in ["", "<div>unknown</div>", "<a href='?page=2'>Next</a>"] {
                assert_eq!(read(rank, html), Some(vec![0; 4]));
            }
        }
        assert!(listing(Reader(&[0; 8])).is_none());
    }

    #[test]
    fn legacy_scan_precedes_dom_images_and_decodes_ampersands() {
        let html = r#"<script>pages=['https://img.guazicdn.com/th/comics/chapters/1.jpg?a=1&amp;b=2']</script>
          <div class="reader-images"><img src="//img.guazicdn.com/preview.jpg"></div>
          <img src="https://img.guazicdn.com/th/comics/chapters/2.jpg">"#;
        let bytes = chapter_page(html.as_bytes()).unwrap();
        let mut r = Reader(&bytes);
        for field in [
            "",
            "",
            "https://img.guazicdn.com/th/comics/chapters/1.jpg?a=1&b=2",
            "",
            "",
            "https://img.guazicdn.com/th/comics/chapters/2.jpg",
            "",
            "",
        ] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.finish(), Some(()));
        let stream = format!("{html}<div class='comic-page-stream'></div>");
        assert_eq!(chapter_page(stream.as_bytes()), Some(vec![0; 8]));
    }

    #[test]
    fn ordered_siblings_keep_first_values_and_union_restrictions() {
        let html = r#"<script type="application/ld+json">{
            "z":{"@type":"Book","description":"first","url":"chapter.php?id=2","name":"Two"},
            "a":{"@type":"Book","description":"second","url":"chapter.php?id=2","isAccessibleForFree":false}}
            </script>"#;
        let bytes = detail(html.as_bytes()).unwrap();
        let mut r = Reader(&bytes);
        for field in ["", "", "", "", "first"] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!((r.int(), r.int(), r.int()), (Some(0), Some(0), Some(1)));
        assert_eq!(
            (r.text(), r.text(), r.int()),
            (Some("2"), Some("Two"), Some(1))
        );
        assert_eq!(r.finish(), Some(()));
        assert_eq!(
            chapters(b"<h1>New series</h1><div id='chapters'></div>"),
            Some(vec![0; 4])
        );
        assert!(chapters(b"<div>verify</div>").is_none());
    }

    #[test]
    fn request_url_resolves_the_first_base_for_detail_and_listing() {
        let html = "<base href='//other.test/'><base href='/'><a href='comic.php?id=4'>Book</a>";
        let mut packet = Vec::new();
        put_text(&mut packet, html);
        put_text(&mut packet, "https://site.test/path/page");
        let bytes = detail(&packet).unwrap();
        let mut r = Reader(&bytes);
        for _ in 0..5 {
            assert_eq!(r.text(), Some(""));
        }
        for _ in 0..3 {
            assert_eq!(r.int(), Some(0));
        }
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("https://other.test/comic.php?id=4"));
        let mut request = vec![0; 8];
        request.extend(packet);
        let bytes = listing(Reader(&request)).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(1));
        for kind in [0, 1] {
            assert_eq!(r.int(), Some(kind));
            assert_eq!(r.text(), Some("https://other.test/comic.php?id=4"));
        }
    }

    #[test]
    fn strict_catalog_reports_disagreement_and_unions_locks() {
        let html = r#"
            <script type="application/ld+json">{"@graph":[
            {"url":"/chapter.php?id=10","name":"Ten"},
            {"url":"/chapter.php?id=2","isAccessibleForFree":false},
            {"url":"/chapter.php?id=2","name":"Duplicate"}]}</script>
            <a href="chapter.php?id=10" class="locked">Other</a>
            <a href="chapter.php?id=999">Unlisted</a>"#;
        let bytes = chapters(html.as_bytes()).unwrap();
        let mut result = Reader(&bytes);
        assert_eq!(result.int(), Some(1));
        for (id, name) in [("2", ""), ("10", "Ten")] {
            assert_eq!(result.text(), Some(id));
            assert_eq!(result.text(), Some(name));
            assert_eq!(result.int(), Some(1));
        }
        assert!(result.finish().is_some());
        assert!(chapters(html.replace(":false", ":\"false\"").as_bytes()).is_none());
        assert!(chapters(
            html.replace("chapter.php?id=2", "chapter.php?id=２")
                .as_bytes()
        )
        .is_none());
    }

    #[test]
    fn public_list_preserves_card_data_and_links() {
        let bytes=read(false, r#"<li><a href="comic.php?id=1"><img data-src="//example.test/a" src="a"></a>
        <h4>Series &amp; Co.</h4><p class="meta">Author · A · A · B</p><span class="genre">Complete</span>
        <span class="score">9.5</span></li><a href="?page=2&amp;sort=hits">Next</a>"#).unwrap();
        let mut result = Reader(&bytes);
        assert_eq!(result.int(), Some(1));
        assert_eq!(result.int(), Some(0));
        assert_eq!(result.text(), Some("comic.php?id=1"));
        assert_eq!(result.int(), Some(1));
        for field in [
            "comic.php?id=1",
            "Series & Co.",
            "//example.test/a",
            "",
            "a",
            "Author",
            "Complete",
            "9.5",
        ] {
            assert_eq!(result.text(), Some(field));
        }
        assert_eq!(result.strings(), Some(vec!["A", "B"]));
        assert_eq!(result.int(), Some(0));
        assert_eq!(result.text(), Some("?page=2&sort=hits"));
        assert!(result.finish().is_some());
    }

    #[test]
    fn rank_and_explicit_empty_search_ignore_sidebar() {
        let html = r#"<a href="/comic.php?id=3">Sidebar</a><article class="mobile-rank-card">
        <a class="mobile-rank-cover" href="/comic.php?id=22"><img alt="Ranked"></a><p>F / G / F</p></article>"#;
        let bytes = read(true, html).unwrap();
        let mut result = Reader(&bytes);
        assert_eq!(result.int(), Some(1));
        assert_eq!(result.int(), Some(1));
        for field in ["/comic.php?id=22", "Ranked", "", "", "", "", "", ""] {
            assert_eq!(result.text(), Some(field));
        }
        assert_eq!(result.strings(), Some(vec!["F", "G"]));
        assert!(result.finish().is_some());
        for marker in ["暂无<span>数据</span>", "NO\nresults"] {
            assert_eq!(
                read(false, &format!("{marker}{html}")),
                Some(vec![0, 0, 0, 1])
            );
        }
        assert!(read(false, "<base href='/other/'>").is_none());
        for html in [
            "<div>暂无 数据</div>",
            "<script>暂无数据</script><div>verify</div>",
            "<div class='card'><a href='comic.php?id=2'></a></div>",
        ] {
            assert_eq!(read(false, html), Some(vec![0; 4]));
        }
    }
}
