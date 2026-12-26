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
    selector: &Selector,
    accept: impl Fn(&Url) -> bool,
) -> Option<()> {
    let base = document_base(doc, url)?;
    let start = out.len();
    put_int(out, 0);
    let mut count = 0i32;
    for anchor in doc.select(selector) {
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
    let blocks = dom::css!("#cdiv .c1");
    let content = dom::css!(".c6");
    let heading = dom::css!(".c3");
    let anchor = dom::css!("a");
    let scores = dom::css!(".c5 span[id^=comment_score_], .c5 span");
    let mut out = Vec::new();
    if let Some(url) = url {
        put_links(&mut out, &doc, &url, dom::css!("#cdiv a[href]"), |link| {
            link.query_pairs()
                .find(|(key, _)| key == "hc")
                .is_some_and(|(_, value)| value == "1")
        })?;
    }
    for (idx, block) in doc.select(blocks).enumerate() {
        let Some(element) = block.select(content).next() else {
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
        let (username, header) = match block.select(heading).next() {
            Some(h) => (first_text(h, anchor)?, dom::rich_text(h)?),
            None => (String::new(), String::new()),
        };
        let score = first_text(block, scores)?;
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
    let anchors = dom::css!(r#"a[href*="archiver.php"], a[onclick*="archiver.php"]"#);
    for anchor in doc.select(anchors) {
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
    Some(detail_facts(html, last_preview, url).unwrap_or_default())
}

fn detail_facts(html: &str, last_preview: i32, url: Option<Url>) -> Option<Vec<u8>> {
    let doc = dom::document(html)?;
    let text = |selector: &Selector| first_text(doc.root_element(), selector);
    let title = catalog::clean(&text(dom::css!("#gn"))?);
    let alternate = catalog::clean(&text(dom::css!("#gj"))?);
    let title = if title.is_empty() { &alternate } else { &title };
    let category = catalog::clean(&text(dom::css!("#gdc .cn, #gdc .cs"))?);
    let rating_label = catalog::clean(&text(dom::css!("#rating_label"))?);
    let rating_count = text(dom::css!("#rating_count"))?;
    let fav_label = text(dom::css!("#favcount"))?;
    let mut info = std::collections::HashMap::new();
    let td = dom::css!("td");
    for row in doc.select(dom::css!("#gdd tr")) {
        let mut cells = row.select(td);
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
            .select(dom::css!("#gd1 [style]"))
            .next()
            .and_then(|node| node.attr("style"))
            .unwrap_or_default();
        for value in [title, &alternate, &category, &rating_label] {
            put_text(&mut out, value);
        }
        put_text(&mut out, cover);
        put_text(&mut out, &catalog::clean(&text(dom::css!("#gdn a"))?));
        put_text(&mut out, &archive_url(&doc, &url).unwrap_or_default());
        put_links(&mut out, &doc, &url, dom::css!("#taglist a[href]"), |_| {
            true
        })?;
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

fn document_base(doc: &scraper::Html, url: &Url) -> Option<Url> {
    Some(
        doc.select(dom::css!("base[href]"))
            .next()
            .and_then(|node| url.join(node.attr("href")?).ok())
            .unwrap_or_else(|| url.clone()),
    )
}

fn single<T>(mut elements: impl Iterator<Item = T>) -> Option<T> {
    let first = elements.next()?;
    elements.next().is_none().then_some(first)
}

pub(super) fn favorite_form(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let url = Url::parse(r.text()?).ok()?;
    let html = r.text()?;
    r.finish()?;
    // html5ever normalizes CRLF to LF. Protect raw carriage returns in notes
    // before tokenization, leaving HTML tag whitespace alone.
    static TEXTAREA: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r#"(?is)(<textarea\b(?:[^>"']|"[^"]*"|'[^']*')*>)(.*?)(</textarea\s*>)"#)
            .unwrap()
    });
    let source = if html.contains('\r') {
        TEXTAREA.replace_all(html, |c: &regex::Captures<'_>| {
            format!("{}{}{}", &c[1], c[2].replace('\r', "&#13;"), &c[3])
        })
    } else {
        html.into()
    };
    let doc = dom::document(&source)?;
    // A malformed popup is an account validation failure, not a missing parser.
    Some(parse_favorite_form(&doc, &url).unwrap_or_else(|| 0_i32.to_be_bytes().to_vec()))
}

fn parse_favorite_form(doc: &scraper::Html, url: &Url) -> Option<Vec<u8>> {
    let note = single(doc.select(dom::css!("form textarea[name=favnote i]")))?;
    let form = note
        .ancestors()
        .filter_map(ElementRef::wrap)
        .find(|el| el.value().name() == "form")?;
    if let Some(action) = form.attr("action").filter(|s| !s.trim().is_empty()) {
        if document_base(doc, url)?.join(action).ok()? != *url {
            return None;
        }
    }
    let submit = single(form.select(dom::css!("input[name=submit i]")))?.attr("value")?;
    let mut groups = Vec::new();
    let mut checked = Vec::new();
    let mut saved = false;
    for radio in form.select(dom::css!("input[name=favcat i][type=radio i]")) {
        let value = radio.attr("value").unwrap_or_default();
        saved |= value == "favdel";
        if !group_number(value) || radio.attr("disabled").is_some() {
            continue;
        }
        if groups.iter().any(|(id, _)| *id == value) {
            return None;
        }
        if radio.attr("checked").is_some() {
            checked.push(value);
        }
        let label = match radio
            .ancestors()
            .filter_map(ElementRef::wrap)
            .find(|el| el.value().name() == "label")
        {
            Some(el) => dom::rich_text(el)?,
            None => String::new(),
        };
        groups.push((value, label));
    }
    let current = match (saved, submit) {
        (true, "Apply Changes") => single(checked.into_iter())?,
        (false, "Add to Favorites") => "favdel",
        _ => return None,
    };
    if groups.is_empty() {
        return None;
    }
    let mut out = Vec::new();
    put_int(&mut out, 1);
    put_text(&mut out, current);
    put_text(&mut out, &dom::whole_text(note)?);
    put_text(&mut out, submit);
    put_int(&mut out, groups.len() as i32);
    for (id, label) in groups {
        put_text(&mut out, id);
        put_text(&mut out, &label);
    }
    for input in form.select(dom::css!("input[type=hidden i][name]")) {
        let key = input.attr("name")?;
        if matches!(key, "csrf_token" | "token" | "formkey") {
            put_text(&mut out, key);
            put_text(&mut out, input.attr("value").unwrap_or_default());
        }
    }
    Some(out)
}

fn group_number(value: &str) -> bool {
    value.len() == 1 && value.as_bytes()[0].is_ascii_digit()
}

fn own_warning(doc: &scraper::Html, body_only: bool, messages: &[&str]) -> Option<bool> {
    let mut own = String::new();
    for node in doc.tree.nodes() {
        let Some(el) = ElementRef::wrap(node) else {
            continue;
        };
        if matches!(el.value().name(), "script" | "style") {
            continue;
        }
        if !el.children().any(|child| {
            child
                .value()
                .as_text()
                .is_some_and(|t| t.chars().any(|ch| !ch.is_whitespace()))
        }) {
            continue;
        }
        own.clear();
        let mut need_space = false;
        for child in el.children() {
            if let Some(text) = child.value().as_text() {
                for ch in text.chars() {
                    if ch.is_whitespace() {
                        if !own.is_empty() {
                            need_space = true;
                        }
                    } else {
                        if need_space {
                            own.push(' ');
                            need_space = false;
                        }
                        own.push(ch.to_ascii_lowercase());
                    }
                }
            } else if ElementRef::wrap(child).is_some_and(|e| e.value().name() == "br")
                && !own.is_empty()
            {
                need_space = true;
            }
        }
        if own.is_empty() || !messages.iter().any(|marker| own.contains(*marker)) {
            continue;
        }
        let mut in_body = !body_only;
        let mut in_itg = false;
        for ancestor in std::iter::once(el).chain(el.ancestors().filter_map(ElementRef::wrap)) {
            if body_only && ancestor.value().name() == "body" {
                in_body = true;
            }
            if ancestor
                .value()
                .classes()
                .any(|class| class.eq_ignore_ascii_case("itg"))
            {
                in_itg = true;
                break;
            }
        }
        if in_body && !in_itg {
            return Some(true);
        }
    }
    Some(false)
}

fn feed_access(
    doc: &scraper::Html,
    html: &str,
    gated: bool,
    personal: bool,
) -> Option<&'static str> {
    let lower = html.to_ascii_lowercase();
    for (marker, status) in [
        ("image view limit exceeded", "quota"),
        ("temporarily banned", "rate"),
        ("excessive pageloads", "rate"),
        ("this gallery has been removed", "removed"),
        ("pining for the fjords", "removed"),
    ] {
        if lower.contains(marker) && own_warning(doc, false, &[marker])? {
            return Some(status);
        }
    }
    if gated
        && !["class=\"itg", "id=\"gn\"", "id=\"img\""]
            .iter()
            .any(|s| lower.contains(*s))
    {
        if lower.contains("act=login") {
            return Some("expired");
        }
        if !lower.contains("<html") {
            return Some("denied");
        }
    }
    if personal {
        let has = |selector: &Selector| doc.select(selector).next().is_some();
        if has(dom::css!(
            r#"#cf-challenge, #challenge-form, script[src*="/cdn-cgi/challenge-platform/" i]"#
        )) || first_text(doc.root_element(), dom::css!("title"))?
            .to_ascii_lowercase()
            .starts_with("just a moment")
            || own_warning(doc, true, &["checking your browser", "ddos-guard"])?
        {
            return Some("challenge");
        }
        if has(dom::css!(
            r#"form[action*="act=Login" i], input[type=password i], a[href*="act=Login" i]"#
        )) {
            return Some("login");
        }
    }
    Some("ok")
}

fn strict_https(url: &Url) -> bool {
    url.scheme() == "https"
        && url.port().is_none()
        && url.username().is_empty()
        && url.password().is_none()
        && url.as_str().len() <= 4096
}

pub(super) fn favorite_folders(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let url = Url::parse(r.text()?).ok()?;
    let host = r.text()?;
    let gated = r.int()? != 0;
    let html = r.text()?;
    r.finish()?;
    let doc = dom::document(html)?;
    let mut out = Vec::new();
    let status = feed_access(&doc, html, gated, true)?;
    put_text(&mut out, status);
    if status != "ok" {
        return Some(out);
    }
    let base = document_base(&doc, &url)?;
    static ONCLICK: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"^\d+").unwrap());
    for el in doc.select(dom::css!("a[href*=favcat i], .fp[onclick*=favcat i]")) {
        let value = if let Some(href) = el.attr("href") {
            base.join(href)
                .ok()
                .filter(|link| {
                    strict_https(link)
                        && link.host_str() == Some(host)
                        && link.path() == "/favorites.php"
                })
                .and_then(|link| {
                    link.query_pairs()
                        .find(|(k, _)| k == "favcat")
                        .map(|(_, v)| v.into_owned())
                })
        } else {
            el.attr("onclick")?
                .split_once("favcat=")
                .and_then(|(_, s)| ONCLICK.find(s))
                .map(|m| m.as_str().to_owned())
        };
        let Some(id) = value.filter(|s| group_number(s)) else {
            continue;
        };
        let mut name = match el.child_elements().last() {
            Some(child) => dom::rich_text(child)?,
            None => String::new(),
        };
        if name.is_empty() {
            name = dom::rich_text(el)?;
        }
        put_text(&mut out, &id);
        put_text(&mut out, &name);
    }
    Some(out)
}

fn empty_feed(doc: &scraper::Html) -> Option<bool> {
    for el in doc.select(dom::css!("body, .searchtext")) {
        let text = dom::rich_text(el)?.to_ascii_lowercase();
        if (text.is_empty() && el.value().name() != "body")
            || [
                "no hits found",
                "no unfiltered results",
                "you do not have any favorites",
                "no results found",
                "nothing found",
                "found 0 results",
            ]
            .iter()
            .any(|s| text.contains(*s))
        {
            return Some(true);
        }
    }
    Some(false)
}

fn put_cursors(out: &mut Vec<u8>, doc: &scraper::Html, base: &Url, url: &Url) -> Option<()> {
    let next = doc.select(dom::css!("a#unext[href]")).next();
    let last = doc.select(dom::css!(".ptt a[href]")).next_back();
    let resolve = |el: ElementRef<'_>| base.join(el.attr("href")?).ok();
    let primary = next.and_then(resolve);
    let fallback = last
        .filter(|el| dom::rich_text(*el).is_some_and(|s| s.contains('>')))
        .and_then(resolve)
        .filter(|link| link != url);
    for link in [primary, fallback] {
        put_text(out, link.as_ref().map_or("", Url::as_str));
    }
    Some(())
}

pub(super) fn listing(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let filter = r.strings()?;
    let html = r.text()?;
    // The rows-only parity format can be empty on success. A negative first
    // href length is unambiguous even when the language filter removes every row.
    if r.0.is_empty() {
        return Some(
            listing_rows(html, &filter, None).unwrap_or_else(|| (-1_i32).to_be_bytes().to_vec()),
        );
    }
    let request = FeedRequest {
        url: Url::parse(r.text()?).ok()?,
        hosts: r.strings()?,
        gated: r.int()? != 0,
        personal: r.int()? != 0,
    };
    r.finish()?;
    Some(listing_rows(html, &filter, Some(request)).unwrap_or_default())
}

struct FeedRequest<'a> {
    url: Url,
    hosts: Vec<&'a str>,
    gated: bool,
    personal: bool,
}

fn listing_rows(html: &str, filter: &[&str], request: Option<FeedRequest<'_>>) -> Option<Vec<u8>> {
    static GID: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"/g/([0-9]+)/").unwrap());
    let doc = dom::document(html)?;
    let mut out = Vec::new();
    let context = if let Some(FeedRequest {
        url,
        hosts,
        gated,
        personal,
    }) = request
    {
        let status = feed_access(&doc, html, gated, personal)?;
        put_text(&mut out, status);
        if status != "ok" {
            return Some(out);
        }
        let base = document_base(&doc, &url)?;
        put_cursors(&mut out, &doc, &base, &url)?;
        Some((base, hosts))
    } else {
        None
    };
    let table = dom::css!("table.itg tr");
    let grid = dom::css!(".itg .gl1t");
    let link = dom::css!(r#".glname a[href*="/g/"], a[href*="/g/"]"#);
    let name = dom::css!(".glink");
    let cover = dom::css!(".glthumb img, .gl3t img, img");
    let language = dom::css!(r#"[title^="language:"]"#);
    let labels = dom::css!(".gt[title], .gtl[title]");
    let category_selector = dom::css!(".cn, .cs");
    let posted = dom::css!(r#"div[id^="posted_"]"#);
    let uploader = dom::css!(r#"a[href*="/uploader/"]"#);
    let mut nodes = HashSet::new();
    let mut ids = HashSet::new();
    for row in doc.select(table).chain(doc.select(grid)) {
        if !nodes.insert(row.id()) {
            continue;
        }
        let Some(anchor) = row.select(link).next() else {
            continue;
        };
        let href = anchor.attr("href")?;
        let resolved;
        let href = if let Some((base, hosts)) = &context {
            static PATH: LazyLock<Regex> =
                LazyLock::new(|| Regex::new(r"^/g/[0-9]+/[a-fA-F0-9]+/?$").unwrap());
            let Ok(link) = base.join(href) else {
                continue;
            };
            if !strict_https(&link)
                || !PATH.is_match(link.path())
                || !link
                    .host_str()
                    .is_some_and(|host| matches_host(host, hosts))
            {
                continue;
            }
            resolved = link;
            resolved.as_str()
        } else {
            href
        };
        let Some(gid) = GID.captures(href).and_then(|m| m.get(1)) else {
            continue;
        };
        let mut title = first_text(row, name)?;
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
        let image = row.select(cover).next();
        let attr = |key: &str| image.and_then(|img| img.attr(key)).unwrap_or_default();
        let (width, height, style) = (attr("width"), attr("height"), attr("style"));
        if style.to_ascii_lowercase().contains("url")
            || style.contains("://")
            || !width.is_ascii()
            || !height.is_ascii()
        {
            return None;
        }
        if !ids.insert(gid.as_str().to_owned()) {
            continue;
        }
        let languages: Vec<_> = row
            .select(language)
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
        let category = catalog::clean(&first_text(row, category_selector)?);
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
        put_text(&mut out, &catalog::clean(&first_text(row, posted)?));
        put_text(&mut out, &catalog::clean(&first_text(row, uploader)?));
        let mut seen = HashSet::new();
        let mut tags = Vec::new();
        for el in row.select(labels) {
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
    if context.is_some() && ids.is_empty() && !empty_feed(&doc)? {
        out.clear();
        put_text(&mut out, "missing");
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

fn matches_host(candidate: &str, allowed_hosts: &[&str]) -> bool {
    let candidate = candidate.trim().to_ascii_lowercase();
    !candidate.is_empty()
        && allowed_hosts.iter().any(|known| {
            let known = known.trim().to_ascii_lowercase();
            let bare = known.strip_prefix("www.").unwrap_or(&known);
            candidate == known || candidate == bare || candidate == format!("www.{bare}")
        })
}

pub(super) fn previews(mut r: Reader<'_>) -> Option<Vec<u8>> {
    static IMAGE_PATH_REGEX: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"^/s/([a-fA-F0-9]+)/([0-9]+)-([0-9]+)/?$").unwrap());

    let base = reqwest::Url::parse(r.text()?).ok()?;
    let allowed_hosts = r.strings()?;
    let html = r.text()?;
    r.finish()?;
    let doc = dom::document(html)?;
    let links = dom::css!("#gdt a[href]");
    let images = dom::css!("img");
    let mut seen = HashSet::new();
    let mut rows = Vec::new();
    for anchor in doc.select(links) {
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
        let image = anchor.select(images).next();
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
        put_links(&mut out, &doc, &url, dom::css!("a[href]"), |link| {
            link.path().starts_with("/g/")
        })?;
        return Some(out);
    }
    let img_src = doc
        .select(dom::css!("img#img"))
        .next()
        .and_then(|el| el.attr("src"))
        .unwrap_or_default();
    let reload_token = NL_TOKEN
        .captures(body)
        .and_then(|c| c.get(1))
        .map(|m| m.as_str())
        .unwrap_or_default();
    let original_href = doc
        .select(dom::css!(r#"a[href*="fullimg.php"]"#))
        .next()
        .and_then(|el| el.attr("href"))
        .unwrap_or_default();
    let root = doc
        .select(dom::css!("body"))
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
        assert_eq!(parse("３２"), Some(Vec::new()));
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
        assert_eq!(
            parse(&html.replace("32 pages", "３２ pages")),
            Some(Vec::new())
        );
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
    #[test]
    fn popup_validates_selection_action_and_preserves_note() {
        let parse = |html: &str| {
            let mut input = Vec::new();
            put_text(
                &mut input,
                "https://e-hentai.org/gallerypopups.php?gid=7&t=abc&act=addfav",
            );
            put_text(&mut input, html);
            run(308, &input).unwrap()
        };
        let html = r#"<form action="/gallerypopups.php?gid=7&amp;t=abc&amp;act=addfav">
        <textarea name=favnote>  A&amp;B
  C  </textarea>
        <label><input name=favcat type=radio value=2 checked> Art </label>
        <input name=favcat type=radio value=1 disabled checked>
        <input name=favcat type=radio value=favdel>
        <input type=hidden name=token value="a&amp;b"><input type=hidden name=ignored>
        <input name=submit value="Apply Changes"></form>"#;
        for newline in ["\n", "\r\n"] {
            let bytes = parse(&html.replace('\n', newline));
            let mut r = Reader(&bytes);
            assert_eq!(r.int(), Some(1));
            assert_eq!(r.text(), Some("2"));
            assert_eq!(r.text().unwrap(), format!("  A&B{newline}  C  "));
            assert_eq!(r.text(), Some("Apply Changes"));
            assert_eq!(r.int(), Some(1));
            for field in ["2", "Art", "token", "a&b"] {
                assert_eq!(r.text(), Some(field));
            }
            assert_eq!(r.finish(), Some(()));
        }
        for invalid in [
            html.repeat(2),
            html.replace("checked", ""),
            html.replace("disabled", ""),
            html.replace("disabled checked", "")
                .replace("value=1", "value=2"),
            html.replace("/gallerypopups", "//other.test/gallerypopups"),
            html.replace("Apply Changes", "Add to Favorites"),
        ] {
            assert_eq!(parse(&invalid), 0i32.to_be_bytes());
        }
        let bytes = parse(
            &html
                .replace("favdel", "other")
                .replace("Apply Changes", "Add to Favorites"),
        );
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("favdel"));
    }

    #[test]
    fn folders_validate_origin_and_prioritize_account_errors() {
        let parse = |html: &str| {
            let mut input = Vec::new();
            put_text(&mut input, "https://e-hentai.org/favorites.php");
            put_text(&mut input, "e-hentai.org");
            put_int(&mut input, 0);
            put_text(&mut input, html);
            run(309, &input).unwrap()
        };
        let html = r#"<div class=fp onclick="location='?favcat=2'"><span>5</span><span>Art</span></div>
            <a href="?favcat=0">Books</a><a href="?favcat=all">All</a>
            <a href="//other.test/favorites.php?favcat=1">Foreign</a>
            <a href="/watched?favcat=4">Wrong</a>"#;
        let bytes = parse(html);
        let mut r = Reader(&bytes);
        for value in ["ok", "2", "Art", "0", "Books"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.finish(), Some(()));
        for (prefix, status) in [
            ("<input type=password>", "login"),
            ("<form id=challenge-form></form>", "challenge"),
            ("temporarily banned", "rate"),
            ("Image View Limit Exceeded", "quota"),
            ("pining for the fjords", "removed"),
        ] {
            let bytes = parse(&format!("{prefix}{html}"));
            let mut r = Reader(&bytes);
            assert_eq!(r.text(), Some(status));
            assert_eq!(r.finish(), Some(()));
        }
    }

    fn feed(html: &str, personal: bool, gated: bool) -> Option<Vec<u8>> {
        let mut input = Vec::new();
        strings(&mut input, &[]);
        put_text(&mut input, html);
        put_text(&mut input, "https://e-hentai.org/watched");
        strings(&mut input, &["e-hentai.org"]);
        put_int(&mut input, gated.into());
        put_int(&mut input, personal.into());
        run(373, &input)
    }

    #[test]
    fn account_notices_require_visible_text_and_yield_to_access_checks() {
        for (html, status) in [
            ("<p>No <b>unfiltered</b> results</p>", "ok"),
            ("<div class=searchtext></div>", "ok"),
            ("<script>No hits found</script>", "missing"),
            ("<title>Just a moment...</title>No hits found", "challenge"),
            ("Checking your browser<p>No hits found</p>", "challenge"),
            ("<form action='?act=Login'></form>No hits found", "login"),
        ] {
            let bytes = feed(html, true, false).unwrap();
            assert_eq!(Reader(&bytes).text(), Some(status));
        }
        for (html, status) in [("", "denied"), ("<html>act=Login", "expired")] {
            let bytes = feed(html, false, true).unwrap();
            assert_eq!(Reader(&bytes).text(), Some(status));
        }
    }

    #[test]
    fn foreign_galleries_do_not_validate_the_feed_or_hide_a_local_duplicate() {
        let foreign = r#"<div class=itg><div class=gl1t><a href="//other.test/g/7/abc/">Foreign</a></div></div>"#;
        let bytes = feed(foreign, true, false).unwrap();
        assert_eq!(Reader(&bytes).text(), Some("missing"));
        let local = r#"<div class=itg><div class=gl1t><a href="/g/7/def/">Local</a></div></div>"#;
        let bytes = feed(&format!("{foreign}{local}"), true, false).unwrap();
        let mut r = Reader(&bytes);
        for field in ["ok", "", "", "https://e-hentai.org/g/7/def/", "Local"] {
            assert_eq!(r.text(), Some(field));
        }
    }

    #[test]
    fn complete_feed_preserves_cursors_images_and_rejects_unicode_counts() {
        let html = r#"<table class="itg"><tr><td><a href="/g/711/abc123/">Checking your browser</a>
            <img data-src="/real" src="/fallback" width=100 style="height:200px"><div>12 pages</div>
            </td></tr></table><a id=unext href="?next=1&amp;x=2">next</a>
            <div class=ptt><a href="?next=2">&gt;</a></div>"#;
        for personal in [true, false] {
            let bytes = feed(html, personal, false).unwrap();
            let mut r = Reader(&bytes);
            for field in [
                "ok",
                "https://e-hentai.org/watched?next=1&x=2",
                "https://e-hentai.org/watched?next=2",
                "https://e-hentai.org/g/711/abc123/",
                "Checking your browser",
                "/real",
                "/fallback",
            ] {
                assert_eq!(r.text(), Some(field));
            }
            assert_eq!(
                (r.int(), r.int(), r.int()),
                (Some(100), Some(200), Some(12))
            );
            assert_eq!(
                feed(&html.replace("12 pages", "１２ pages"), personal, false),
                Some(Vec::new())
            );
        }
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
        assert_eq!(list("Part I １23 pages").unwrap(), (-1_i32).to_be_bytes());
        assert_eq!(list("Part I １２ pages").unwrap(), (-1_i32).to_be_bytes());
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
            assert_eq!(
                listings(&["english"], &html).unwrap(),
                (-1_i32).to_be_bytes()
            );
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
