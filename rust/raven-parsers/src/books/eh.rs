//! Gallery detail and comments read HTML locally and return only display fields.
use super::*;
use crate::dom;
use reqwest::Url;
use scraper::{ElementRef, Selector};
use std::collections::HashSet;

static WIDTH: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?i)width\s*:\s*([0-9]+)px").unwrap());
static HEIGHT: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?i)height\s*:\s*([0-9]+)px").unwrap());
static PAGES: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)([\d,]+)\s+pages?").unwrap());
static NUMBER: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[0-9,]+").unwrap());
static RATING: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[0-9]+(?:\.[0-9]+)?").unwrap());

fn number(value: &str) -> Option<i64> {
    NUMBER.find(value)?.as_str().replace(',', "").parse().ok()
}

fn first_text(root: ElementRef<'_>, selector: &Selector) -> Option<String> {
    match root.select(selector).next() {
        Some(element) => dom::rich_text(element),
        None => Some(String::new()),
    }
}

// A trailing request URL opts into link extraction. Keep the original frames
// unchanged for callers requesting only facts, comment rows or image fields.
fn request_url(mut r: Reader<'_>) -> Option<Option<Url>> {
    if r.0.is_empty() {
        return Some(None);
    }
    let url = Url::parse(r.text()?).ok()?;
    r.finish()?;
    Some(Some(url))
}

fn put_links(
    out: &mut Vec<u8>,
    doc: &scraper::Html,
    url: &Url,
    css: &str,
    accept: impl Fn(&Url) -> bool,
) -> Option<()> {
    let base = doc
        .select(&Selector::parse("base[href]").ok()?)
        .next()
        .and_then(|node| url.join(node.attr("href")?).ok());
    let base = base.as_ref().unwrap_or(url);
    let start = out.len();
    put_int(out, 0);
    let mut count = 0i32;
    for anchor in doc.select(&Selector::parse(css).ok()?) {
        let Ok(link) = base.join(anchor.attr("href")?) else {
            continue;
        };
        if link.scheme() == "https" && accept(&link) {
            put_text(out, link.as_str());
            count += 1;
        }
    }
    out[start..start + 4].copy_from_slice(&count.to_be_bytes());
    Some(())
}

pub(super) fn comments(mut r: Reader<'_>) -> Option<Vec<u8>> {
    static TIME: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?i)Posted\s+on\s+(.+?)\s+by:").unwrap());
    static SCORE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[+-]?[0-9]+").unwrap());
    let html = r.text()?;
    let url = request_url(r)?;
    let doc = dom::document(html)?;
    let blocks = Selector::parse("#cdiv .c1").ok()?;
    let content = Selector::parse(".c6").ok()?;
    let heading = Selector::parse(".c3").ok()?;
    let anchor = Selector::parse("a").ok()?;
    let scores = Selector::parse(".c5 span[id^=comment_score_], .c5 span").ok()?;
    let mut out = Vec::new();
    if let Some(url) = url {
        put_links(&mut out, &doc, &url, "#cdiv a[href]", |link| {
            link.query_pairs()
                .find(|(key, _)| key == "hc")
                .is_some_and(|(_, value)| value == "1")
        })?;
    }
    for (idx, block) in doc.select(&blocks).enumerate() {
        let Some(element) = block.select(&content).next() else {
            continue;
        };
        let id = element.attr("id").unwrap_or_default();
        let body = dom::whole_text(element)?
            .replace("\\n", "\n")
            .split(['\n', '\r'])
            .map(catalog::clean)
            .filter(|s| !s.is_empty())
            .collect::<Vec<_>>()
            .join("\n");
        if body.is_empty() {
            continue;
        }
        let (username, header) = match block.select(&heading).next() {
            Some(h) => (first_text(h, &anchor)?, dom::rich_text(h)?),
            None => (String::new(), String::new()),
        };
        let score = first_text(block, &scores)?;
        let author = catalog::clean(if username.trim().is_empty() {
            header.split_once("by:").map_or("", |p| p.1)
        } else {
            &username
        });
        let header = catalog::clean(&header);
        let date = TIME
            .captures(&header)
            .and_then(|c| c.get(1))
            .map_or("", |m| m.as_str().trim());
        let id = id.strip_prefix("comment_").unwrap_or(id);
        let fallback = format!("c{}", idx + 1);
        put_text(&mut out, if id.trim().is_empty() { &fallback } else { id });
        put_text(&mut out, if author.is_empty() { "匿名" } else { &author });
        put_text(&mut out, &body);
        put_text(&mut out, date);
        put_text(&mut out, SCORE.find(&score).map_or("", |m| m.as_str()));
    }
    Some(out)
}

#[test]
fn normalized_comments_keep_source_position_and_lines() {
    let mut data = Vec::new();
    put_text(
        &mut data,
        r#"<div id="cdiv">
        <div class="c1"></div>
        <div class="c1"><div class="c3">Posted on 24 June by: User</div>
        <div class="c6">Line one<br>Line two</div><div class="c5"><span>-9 points</span></div></div>
        <div class="c1"><div class="c3">Posted on June 4 by: <a>User</a></div>
        <div class="c6" id="comment_">A \n B</div><div class="c5"><span>score -9</span></div></div>
    </div>"#,
    );
    let bytes = comments(Reader(&data)).unwrap();
    let mut r = Reader(&bytes);
    for s in [
        "c2",
        "User",
        "Line one\nLine two",
        "24 June",
        "-9",
        "c3",
        "User",
        "A\nB",
        "June 4",
        "-9",
    ] {
        assert_eq!(r.text(), Some(s));
    }
    assert_eq!(r.finish(), Some(()));
}

fn archive_url(doc: &scraper::Html, gallery: &Url) -> Option<String> {
    static POPUP: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r#"(?i)\bpopup\s*\(\s*(?:'([^'"\s]+)'|"([^'"\s]+)")"#).unwrap()
    });
    let host = gallery.host_str()?;
    let (gid, token) = gallery
        .path()
        .strip_prefix("/g/")?
        .trim_end_matches('/')
        .split_once('/')?;
    let gid = format!("gid={gid}");
    let token = format!("token={token}");
    let matches = |raw: &str| {
        let Ok(url) = gallery.join(raw) else {
            return false;
        };
        let params = url.query().unwrap_or_default().split('&');
        url.scheme() == "https"
            && url.port().is_none()
            && url.host_str().map(|h| h.strip_prefix("www.").unwrap_or(h))
                == Some(host.strip_prefix("www.").unwrap_or(host))
            && url.path() == "/archiver.php"
            && params
                .clone()
                .filter(|p| p.starts_with("gid="))
                .eq([gid.as_str()])
            && params
                .filter(|p| p.starts_with("token="))
                .eq([token.as_str()])
    };
    let anchors = Selector::parse(r#"a[href*="archiver.php"], a[onclick*="archiver.php"]"#).ok()?;
    for anchor in doc.select(&anchors) {
        let href = anchor.attr("href").unwrap_or_default();
        let popup = anchor
            .attr("onclick")
            .and_then(|s| POPUP.captures(s))
            .or_else(|| POPUP.captures(href))
            .and_then(|c| c.get(1).or_else(|| c.get(2)));
        if matches(href) || popup.is_some_and(|v| matches(v.as_str())) {
            return Some(format!("https://{host}/archiver.php?{gid}&{token}"));
        }
    }
    None
}

pub(super) fn detail(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let html = r.text()?;
    let last_preview = r.int()?;
    let url = request_url(r)?;
    let doc = dom::document(html)?;
    let text = |css: &str| first_text(doc.root_element(), &Selector::parse(css).ok()?);
    let title = catalog::clean(&text("#gn")?);
    let alternate = catalog::clean(&text("#gj")?);
    let title = if title.is_empty() { &alternate } else { &title };
    let category = catalog::clean(&text("#gdc .cn, #gdc .cs")?);
    let rating_label = catalog::clean(&text("#rating_label")?);
    let rating_count = text("#rating_count")?;
    let fav_label = text("#favcount")?;
    let mut info = std::collections::HashMap::new();
    let td = Selector::parse("td").ok()?;
    for row in doc.select(&Selector::parse("#gdd tr").ok()?) {
        let mut cells = row.select(&td);
        if let (Some(key), Some(value)) = (cells.next(), cells.next()) {
            let key = dom::rich_text(key)?;
            info.insert(
                key.trim_end_matches(':').trim().to_owned(),
                catalog::clean(&dom::rich_text(value)?),
            );
        }
    }
    let field = |name: &str| info.get(name).map(String::as_str).unwrap_or_default();
    let favorites = if fav_label.trim().is_empty() {
        field("Favorited")
    } else {
        &fav_label
    };
    if [favorites, &rating_count, &rating_label, field("Length")]
        .into_iter()
        .any(|v| v.chars().any(|c| !c.is_ascii() && c.is_numeric()))
    {
        return None;
    }
    let pages = number(field("Length"))
        .and_then(|v| i32::try_from(v).ok())
        .unwrap_or(last_preview);
    let rating = RATING.find(&rating_label).map_or("", |v| v.as_str());
    let votes = number(&rating_count)
        .and_then(|v| i32::try_from(v).ok())
        .unwrap_or(-1);
    let likes = number(favorites);
    let posted = field("Posted");
    let size = field("File Size");
    let mut parts: Vec<_> = [category.as_str(), posted, size]
        .into_iter()
        .filter(|v| !v.is_empty())
        .collect();
    let likes_label;
    if let Some(n) = likes {
        likes_label = format!("{n} 次收藏");
        parts.push(&likes_label);
    }
    let mut lines = Vec::new();
    if !alternate.is_empty() && &alternate != title {
        lines.push(alternate.clone());
    }
    if !parts.is_empty() {
        lines.push(parts.join(" · "));
    }
    let mut out = Vec::new();
    put_int(&mut out, pages);
    put_int(&mut out, votes);
    out.extend(likes.unwrap_or(-1).to_be_bytes());
    for text in [rating, field("Language"), posted, size, &lines.join("\n")] {
        put_text(&mut out, text);
    }
    if let Some(url) = url {
        let cover = doc
            .select(&Selector::parse("#gd1 [style]").ok()?)
            .next()
            .and_then(|node| node.attr("style"))
            .unwrap_or_default();
        for value in [title, &alternate, &category, &rating_label] {
            put_text(&mut out, value);
        }
        put_text(&mut out, cover);
        put_text(&mut out, &catalog::clean(&text("#gdn a")?));
        put_text(&mut out, &archive_url(&doc, &url).unwrap_or_default());
        put_links(&mut out, &doc, &url, "#taglist a[href]", |_| true)?;
    }
    Some(out)
}

fn dimension(value: &str, style: &str, re: &Regex) -> i32 {
    value
        .parse::<i32>()
        .ok()
        .filter(|n| *n > 0)
        .or_else(|| re.captures(style)?[1].parse().ok())
        .unwrap_or_default()
}

pub(super) fn listing(mut r: Reader<'_>) -> Option<Vec<u8>> {
    static GID: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"/g/([0-9]+)/").unwrap());
    let filter = r.strings()?;
    let html = r.text()?;
    r.finish()?;
    let doc = dom::document(html)?;
    let table = Selector::parse("table.itg tr").ok()?;
    let grid = Selector::parse(".itg .gl1t").ok()?;
    let link = Selector::parse(r#".glname a[href*="/g/"], a[href*="/g/"]"#).ok()?;
    let name = Selector::parse(".glink").ok()?;
    let cover = Selector::parse(".glthumb img, .gl3t img, img").ok()?;
    let language = Selector::parse(r#"[title^="language:"]"#).ok()?;
    let labels = Selector::parse(".gt[title], .gtl[title]").ok()?;
    let category_selector = Selector::parse(".cn, .cs").ok()?;
    let posted = Selector::parse(r#"div[id^="posted_"]"#).ok()?;
    let uploader = Selector::parse(r#"a[href*="/uploader/"]"#).ok()?;
    let mut out = Vec::new();
    let mut nodes = HashSet::new();
    let mut ids = HashSet::new();
    for row in doc.select(&table).chain(doc.select(&grid)) {
        if !nodes.insert(row.id()) {
            continue;
        }
        let Some(anchor) = row.select(&link).next() else {
            continue;
        };
        let href = anchor.attr("href")?;
        let Some(gid) = GID.captures(href).and_then(|m| m.get(1)) else {
            continue;
        };
        let mut title = first_text(row, &name)?;
        if title.trim().is_empty() {
            title = anchor.attr("title").unwrap_or_default().to_owned();
        }
        if title.trim().is_empty() {
            title = dom::rich_text(anchor)?;
        }
        let title = catalog::clean(&title);
        if title.is_empty() {
            continue;
        }
        let image = row.select(&cover).next();
        let attr = |key: &str| image.and_then(|img| img.attr(key)).unwrap_or_default();
        let (width, height, style) = (attr("width"), attr("height"), attr("style"));
        if style.to_ascii_lowercase().contains("url")
            || style.contains("://")
            || !width.is_ascii()
            || !height.is_ascii()
        {
            return None;
        }
        if !ids.insert(gid.as_str()) {
            continue;
        }
        let languages: Vec<_> = row
            .select(&language)
            .filter_map(|el| el.attr("title")?.strip_prefix("language:"))
            .map(|s| s.trim().to_lowercase())
            .filter(|s| !s.is_empty() && s != "translated")
            .collect();
        if !filter.is_empty() && !languages.iter().any(|s| filter.contains(&s.as_str())) {
            continue;
        }
        // Android and desktop JVM regexes differ on Unicode decimal digits.
        // Only the actual page count matters, never digits in the title.
        let pages = match PAGES.captures(&dom::rich_text(row)?) {
            Some(m) if !m[1].is_ascii() => return None,
            Some(m) => m[1].replace(',', "").parse::<i32>().unwrap_or(-1),
            None => -1,
        };
        let category = catalog::clean(&first_text(row, &category_selector)?);
        put_text(&mut out, href);
        put_text(&mut out, &title);
        put_text(&mut out, attr("data-src"));
        put_text(&mut out, attr("src"));
        put_int(&mut out, dimension(width, style, &WIDTH));
        put_int(&mut out, dimension(height, style, &HEIGHT));
        put_int(&mut out, pages);
        put_text(
            &mut out,
            languages.first().map(String::as_str).unwrap_or_default(),
        );
        put_text(&mut out, &category);
        put_text(&mut out, &catalog::clean(&first_text(row, &posted)?));
        put_text(&mut out, &catalog::clean(&first_text(row, &uploader)?));
        let mut seen = HashSet::new();
        let mut tags = Vec::new();
        for el in row.select(&labels) {
            let raw = el.attr("title")?.trim();
            let (namespace, label) = match raw.split_once(':') {
                Some((ns, label)) if !ns.is_empty() => (ns.trim().to_lowercase(), label.trim()),
                _ => (String::new(), raw),
            };
            if label.is_empty() {
                continue;
            }
            let slug = if namespace.is_empty() {
                label.to_owned()
            } else {
                format!("{namespace}:{label}")
            };
            if seen.insert(slug.to_lowercase()) {
                tags.push((namespace, label));
            }
        }
        put_int(&mut out, tags.len() as i32);
        for (ns, label) in tags {
            put_text(&mut out, &ns);
            put_text(&mut out, label);
        }
        put_int(
            &mut out,
            (!category.is_empty()
                && !seen.contains(&format!("category:{}", category.to_lowercase())))
            .into(),
        );
    }
    Some(out)
}

pub(super) fn taxonomy(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let labels = r.strings()?;
    r.finish()?;
    let mut tags = HashSet::new();
    let mut authors = HashSet::new();
    let mut out = Vec::new();
    for (i, label) in labels.into_iter().enumerate() {
        if !tags.insert(label) {
            continue;
        }
        let (ns, name) = label.split_once(':').unwrap_or(("", label));
        put_int(&mut out, i as i32);
        let role = match ns {
            "artist" | "group" if authors.insert(name) => 1,
            "character" => 2,
            _ => 0,
        };
        put_int(&mut out, role);
        put_text(&mut out, ns);
        put_text(&mut out, name);
    }
    Some(out)
}

pub(super) fn previews(mut r: Reader<'_>) -> Option<Vec<u8>> {
    static IMAGE_PATH_REGEX: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"^/s/([a-fA-F0-9]+)/([0-9]+)-([0-9]+)/?$").unwrap());

    fn matches_host(candidate: &str, allowed_hosts: &[&str]) -> bool {
        let candidate = candidate.trim().to_ascii_lowercase();
        !candidate.is_empty()
            && allowed_hosts.iter().any(|known| {
                let known = known.trim().to_ascii_lowercase();
                let bare = known.strip_prefix("www.").unwrap_or(&known);
                candidate == known || candidate == bare || candidate == format!("www.{bare}")
            })
    }

    let base = reqwest::Url::parse(r.text()?).ok()?;
    let allowed_hosts = r.strings()?;
    let html = r.text()?;
    r.finish()?;
    let doc = dom::document(html)?;
    let links = Selector::parse("#gdt a[href]").ok()?;
    let images = Selector::parse("img").ok()?;
    let mut seen = HashSet::new();
    let mut rows = Vec::new();
    for anchor in doc.select(&links) {
        let Some(raw_href) = anchor.attr("href").filter(|href| !href.is_empty()) else {
            continue;
        };
        let Ok(resolved) = base.join(raw_href) else {
            continue;
        };
        if resolved.scheme() != "https"
            || !resolved
                .host_str()
                .is_some_and(|h| matches_host(h, &allowed_hosts))
        {
            continue;
        }
        let Some(page_index) = IMAGE_PATH_REGEX
            .captures(resolved.path())
            .and_then(|captures| captures[3].parse::<i32>().ok())
        else {
            continue;
        };
        if page_index <= 0 || !seen.insert(page_index) {
            continue;
        }
        let image = anchor.select(&images).next();
        let attr = |key: &str| image.and_then(|img| img.attr(key)).unwrap_or_default();
        rows.push((
            page_index,
            resolved.as_str().to_owned(),
            attr("data-src"),
            attr("src"),
        ));
    }
    rows.sort_by_key(|row| row.0);
    let mut out = Vec::new();
    for (page_index, href, data_src, src) in rows {
        put_int(&mut out, page_index);
        put_text(&mut out, &href);
        put_text(&mut out, data_src);
        put_text(&mut out, src);
    }
    Some(out)
}

pub(super) fn page_image(mut r: Reader<'_>) -> Option<Vec<u8>> {
    static NL_TOKEN: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r#"nl\(['"]([A-Za-z0-9-]+)['"]\)"#).unwrap());
    static ORIGINAL_SIZE: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r"(?i)(?:Load|Download)\s+original[^,]*,\s*size:\s*([0-9.]+\s*[KMGT]?B)")
            .unwrap()
    });

    let body = r.text()?;
    let url = request_url(r)?;
    let doc = dom::document(body)?;
    if let Some(url) = url {
        let mut out = Vec::new();
        put_links(&mut out, &doc, &url, "a[href]", |link| {
            link.path().starts_with("/g/")
        })?;
        return Some(out);
    }
    let img_src = doc
        .select(&Selector::parse("img#img").ok()?)
        .next()
        .and_then(|el| el.attr("src"))
        .unwrap_or_default();
    let reload_token = NL_TOKEN
        .captures(body)
        .and_then(|c| c.get(1))
        .map(|m| m.as_str())
        .unwrap_or_default();
    let original_href = doc
        .select(&Selector::parse(r#"a[href*="fullimg.php"]"#).ok()?)
        .next()
        .and_then(|el| el.attr("href"))
        .unwrap_or_default();
    let root = doc
        .select(&Selector::parse("body").ok()?)
        .next()
        .unwrap_or_else(|| doc.root_element());
    let original_size = ORIGINAL_SIZE
        .captures(&dom::rich_text(root)?)
        .and_then(|c| c.get(1))
        .map(|m| catalog::clean(m.as_str()))
        .unwrap_or_default();

    let mut out = Vec::new();
    put_text(&mut out, img_src);
    put_text(&mut out, reload_token);
    put_text(&mut out, original_href);
    put_text(&mut out, &original_size);
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    const GALLERY: &str = "https://e-hentai.org/g/42/ab12/";

    #[test]
    fn extended_detail_keeps_display_fields_and_rejects_non_ascii_counts() {
        let parse = |length: &str| {
            let mut input = Vec::new();
            put_text(
                &mut input,
                &format!(
                    r#"
                <h1 id=gj>別名</h1><div id=gdc><span class=cs>Manga</span></div>
                <div id=gd1><div style="background:url(/cover.jpg)"></div></div>
                <div id=gdn><a>A &amp; B</a></div><div id=rating_label>Average: 4</div>
                <table id=gdd><tr><td>Length:</td><td>{length} pages</td></tr></table>
                <a href="/archiver.php?gid=42&amp;token=ab12&amp;dl=1">Download</a>
                <div id=taglist><a href="/tag/artist:a+b">A B</a></div>"#
                ),
            );
            put_int(&mut input, 1);
            put_text(&mut input, GALLERY);
            detail(Reader(&input))
        };
        assert!(parse("３２").is_none());
        let bytes = parse("32").unwrap();
        let mut r = Reader(&bytes);
        assert_eq!((r.int(), r.int(), r.long()), (Some(32), Some(-1), Some(-1)));
        for field in [
            "4",
            "",
            "",
            "",
            "Manga",
            "別名",
            "別名",
            "Manga",
            "Average: 4",
            "background:url(/cover.jpg)",
            "A & B",
            "https://e-hentai.org/archiver.php?gid=42&token=ab12",
        ] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(
            r.strings().unwrap(),
            ["https://e-hentai.org/tag/artist:a+b"]
        );
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn archive_popup_requires_the_gallery_origin_and_unique_identifiers() {
        let gallery = Url::parse(GALLERY).unwrap();
        let parse = |raw: &str| {
            let doc = dom::document(&format!(
                r#"<a onclick="return popUp('{raw}', 480, 320)">Open</a>"#
            ))
            .unwrap();
            archive_url(&doc, &gallery)
        };
        assert_eq!(
            parse("/archiver.php?token=ab12&gid=42&dl=1").as_deref(),
            Some("https://e-hentai.org/archiver.php?gid=42&token=ab12")
        );
        for raw in [
            "//example.org/archiver.php?gid=42&token=ab12",
            "//e-hentai.org:444/archiver.php?gid=42&token=ab12",
            "/archiver.php?gid=42&gid=42&token=ab12",
            "/archiver.php?gid=42&token=bad",
        ] {
            assert!(parse(raw).is_none());
        }
    }

    #[test]
    fn comment_expansion_candidates_precede_unchanged_comment_rows() {
        let mut input = Vec::new();
        put_text(
            &mut input,
            r#"<a href="?hc=1">outside</a><div id=cdiv>
            <a href="?hc=0&amp;hc=1">first value wins</a>
            <a href="?p=0&amp;hc=1#comments">more</a>
            <div class=c1><div class=c6 id=comment_42>Reply</div></div></div>"#,
        );
        let rows = comments(Reader(&input)).unwrap();
        put_text(&mut input, GALLERY);
        let bytes = comments(Reader(&input)).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(
            r.strings().unwrap(),
            [format!("{GALLERY}?p=0&hc=1#comments")]
        );
        assert_eq!(r.0, rows);
    }

    #[test]
    fn image_backlinks_keep_gallery_candidates_in_document_order() {
        let mut input = Vec::new();
        put_text(
            &mut input,
            r#"<script>'<a href="/g/42/bad/">'</script>
            <a href=/g/43/abc/>Other</a><a href="/fullimg.php">Original</a>
            <a href="../../g/42/ab12/?p=0">Gallery</a>"#,
        );
        put_text(&mut input, "https://exhentai.org/s/abcd/42-2");
        let bytes = run(307, &input).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(
            r.strings().unwrap(),
            [
                "https://exhentai.org/g/43/abc/",
                "https://exhentai.org/g/42/ab12/?p=0"
            ]
        );
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn page_image_returns_four_raw_fields_even_when_missing() {
        let html = r#"<img src="/other.jpg"><img id="img" src="/display.jpg">
            <a onclick="nl('1234-5')">Reload</a>
            <a href="/fullimg.php?id=1">Download original 2000 x 3000, size: 4.25 MB</a>"#;
        for (source, expected) in [
            (
                html,
                ["/display.jpg", "1234-5", "/fullimg.php?id=1", "4.25 MB"],
            ),
            ("<img src='/other.jpg'>", [""; 4]),
            ("Load original, size: ４ MB", [""; 4]),
        ] {
            let mut input = Vec::new();
            put_text(&mut input, source);
            let bytes = run(307, &input).unwrap();
            let mut r = Reader(&bytes);
            for value in expected {
                assert_eq!(r.text(), Some(value));
            }
            assert_eq!(r.finish(), Some(()));
        }
    }

    fn strings(out: &mut Vec<u8>, values: &[&str]) {
        put_int(out, values.len() as i32);
        for value in values {
            put_text(out, value);
        }
    }
    #[test]
    fn detail_reads_raw_gallery_html_without_host_packet() {
        let html = r#"<h1 id="gn">Title</h1><h1 id="gj">別名</h1>
            <div id="gdc"><div class="cn">Manga</div></div>
            <span id="rating_label">Average: 4.5</span><span id="rating_count">120</span>
            <span id="favcount">1,234 times</span>
            <table id="gdd"><tr><td>Ignored</td></tr>
            <tr><td>Length:</td><td>32 pages</td></tr><tr><td>Language:</td><td>English</td></tr>
            <tr><td>Posted:</td><td>24 June</td></tr><tr><td>File Size:</td><td>8 MB</td></tr></table>"#;
        let parse = |source: &str| {
            let mut input = Vec::new();
            put_text(&mut input, source);
            put_int(&mut input, 1);
            detail(Reader(&input))
        };
        let bytes = parse(html).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(32));
        assert_eq!(r.int(), Some(120));
        assert_eq!(r.long(), Some(1234));
        for value in [
            "4.5",
            "English",
            "24 June",
            "8 MB",
            "別名\nManga · 24 June · 8 MB · 1234 次收藏",
        ] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.finish(), Some(()));
        assert!(parse(&html.replace("32 pages", "３２ pages")).is_none());
    }

    #[test]
    fn detail_resolves_last_info_row_and_falls_back_to_preview_index() {
        let mut input = Vec::new();
        put_text(
            &mut input,
            r#"<h1 id="gn">Title</h1><h1 id="gj">Alternative</h1>
            <div id="gdc"><div class="cs">Manga</div></div>
            <span id="rating_label">Score 4.75</span><span id="rating_count">9,001 votes</span>
            <table id="gdd">
            <tr><td>File Size:</td><td>1 GiB</td></tr>
            <tr><td>Posted:</td><td>old</td></tr><tr><td>Posted:</td><td>new</td></tr>
            <tr><td>Language:</td><td>EN</td></tr><tr><td>Favorited:</td><td>3,000 times</td></tr>
            </table>"#,
        );
        put_int(&mut input, 42);
        let bytes = detail(Reader(&input)).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(42));
        assert_eq!(r.int(), Some(9001));
        assert_eq!(r.long(), Some(3000));
        for text in [
            "4.75",
            "EN",
            "new",
            "1 GiB",
            "Alternative\nManga · new · 1 GiB · 3000 次收藏",
        ] {
            assert_eq!(r.text(), Some(text));
        }
        assert!(r.finish().is_some());
    }
    fn listings(filter: &[&str], html: &str) -> Option<Vec<u8>> {
        let mut input = Vec::new();
        strings(&mut input, filter);
        put_text(&mut input, html);
        listing(Reader(&input))
    }

    #[test]
    fn unicode_in_titles_does_not_discard_valid_listing_batches() {
        let list = |caption: &str| {
            listings(
                &[],
                &format!(
                    r#"<div class="itg"><div class="gl1t"><a href="/g/7/token/">{caption}</a>
                    <img width="100" height="200"></div></div>"#
                ),
            )
        };
        for (caption, count) in [
            ("卷① 第２章 Ⅲ 1,024 pages", 1024),
            ("第１２卷 1 PAGE", 1),
            ("Part ①", -1),
            ("② pages", -1),
            ("Part ４ 99999999999 pages", -1),
        ] {
            let bytes = list(caption).unwrap();
            let mut row = Reader(&bytes);
            for expected in ["/g/7/token/", caption, "", ""] {
                assert_eq!(row.text(), Some(expected));
            }
            for expected in [100, 200, count] {
                assert_eq!(row.int(), Some(expected));
            }
        }
        assert!(list("Part I １23 pages").is_none());
        assert!(list("Part I １２ pages").is_none());
    }

    #[test]
    fn listing_rejects_unsafe_images_even_on_filtered_duplicates() {
        for attrs in [
            r#"style="background:URL(x)""#,
            r#"style="https://example.org""#,
            r#"width="１２""#,
            r#"height="２""#,
        ] {
            let html = format!(
                r#"<div class="itg">
                <div class="gl1t"><a href="/g/8/a/">First</a></div>
                <div class="gl1t"><a href="/g/8/b/">Second</a><img {attrs}></div></div>"#
            );
            assert!(listings(&["english"], &html).is_none());
        }
    }

    #[test]
    fn filtering_keeps_first_row_before_language_selection() {
        let html = r#"
            <div class="itg">
              <div class="gl1t"><a href="/g/8/b/" title="Duplicate"></a>
                <i title="language:English"></i></div>
              <div class="gl1t"><a href="/g/10/c/" title="Fallback">Anchor</a>
                <div class="glink">Book ③ 第１２卷</div><div>1,024 pages</div>
                <img width="100" style="width:80px; height: 120px" data-src="cover" src="placeholder">
                <i title="language:translated"></i><i title="language: English "></i>
                <div class="cn">Manga</div><div id="posted_10">24 June</div>
                <a href="/uploader/alice">Alice</a>
                <i class="gt" title=" Artist : Alice "></i><i class="gtl" title="artist:ALICE"></i>
                <i class="gtl" title="Tag"></i></div>
            </div>
            <table class="itg"><tr class="gl1t"><td><a href="/g/8/a/">First</a>
              <i title="language:Japanese"></i></td></tr>
              <tr><td><a href="/g/9/d/" title="Table"></a><i title="language:english"></i></td></tr>
            </table>"#;
        let bytes = listings(&["english"], html).unwrap();
        let mut r = Reader(&bytes);
        for value in ["/g/9/d/", "Table", "", ""] {
            assert_eq!(r.text(), Some(value));
        }
        for n in [0, 0, -1] {
            assert_eq!(r.int(), Some(n));
        }
        for value in ["english", "", "", ""] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(0));
        for value in ["/g/10/c/", "Book ③ 第１２卷", "cover", "placeholder"] {
            assert_eq!(r.text(), Some(value));
        }
        for n in [100, 120, 1024] {
            assert_eq!(r.int(), Some(n));
        }
        for value in ["english", "Manga", "24 June", "Alice"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(2));
        for value in ["artist", "Alice", "", "Tag"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(1));
        assert!(r.finish().is_some());
    }

    #[test]
    fn detail_preserves_one_author_per_name() {
        let mut input = Vec::new();
        strings(
            &mut input,
            &["artist:A", "group:A", "artist:A", "character:B"],
        );
        let bytes = taxonomy(Reader(&input)).unwrap();
        let mut r = Reader(&bytes);
        for (i, kind, ns, name) in [
            (0, 1, "artist", "A"),
            (1, 0, "group", "A"),
            (3, 2, "character", "B"),
        ] {
            assert_eq!(r.int(), Some(i));
            assert_eq!(r.int(), Some(kind));
            assert_eq!(r.text(), Some(ns));
            assert_eq!(r.text(), Some(name));
        }
        assert!(r.finish().is_some());
    }

    #[test]
    fn previews_sort_first_allowed_links_and_preserve_raw_image_attributes() {
        let html = r#"<a href="/s/a/42-8"></a><div id="gdt">
            <a href="https://example.org/s/a/42-2"></a>
            <a href="http://e-hentai.org/s/b/42-2"></a>
            <a href="/s/c/42-2?x=1"><img data-src="../cover.jpg" src="/placeholder"><img src="other"></a>
            <a href="/s/d/42-2"></a>
            <a href="//www.e-hentai.org/s/EF/42-1/"></a>
            <a href="/s/a/42-0"></a><a href="/s/a/42-2147483648"></a>
            <a href="/s/xyz/42-3"></a></div>"#;
        let parse = |base: &str| {
            let mut input = Vec::new();
            put_text(&mut input, base);
            strings(&mut input, &[" E-HENTAI.ORG "]);
            put_text(&mut input, html);
            previews(Reader(&input))
        };
        assert!(parse("invalid").is_none());
        let bytes = parse("https://e-hentai.org/g/42/abc/").unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("https://www.e-hentai.org/s/EF/42-1/"));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.int(), Some(2));
        assert_eq!(r.text(), Some("https://e-hentai.org/s/c/42-2?x=1"));
        assert_eq!(r.text(), Some("../cover.jpg"));
        assert_eq!(r.text(), Some("/placeholder"));
        assert!(r.finish().is_some());
    }
}
