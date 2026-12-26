use crate::{
    dom::{css, document, rich_text, whole_text},
    put_int, put_text,
};
use scraper::{ElementRef, Html, Selector};

pub fn top_request(mut r: crate::wire::Reader<'_>) -> Option<Vec<u8>> {
    let section = r.text()?;
    let sort = r.text()?;
    let page = r.int()?.max(1);
    // Use the host descriptor's ordering so future sections need no duplicated index table.
    let sections = (0..r.count()?)
        .map(|_| Some((r.text()?, r.text()?)))
        .collect::<Option<Vec<_>>>()?;
    r.finish()?;
    let selected = sections
        .iter()
        .position(|&(id, default)| {
            id == section
                && (sort == "DEFAULT"
                    || sort == default
                    || (sort == "NEWEST" && matches!(id, "lastupdate" | "postdate" | "full")))
        })
        .or_else(|| {
            sections
                .iter()
                .position(|&(_, default)| sort != "DEFAULT" && default == sort)
        })
        .unwrap_or(0);
    let id = sections.get(selected)?.0;
    let path = if id == "full" {
        format!("/topfull/allvisit/{page}.html")
    } else if let Some(imprint) = id.strip_prefix("wenku_") {
        if imprint.is_empty() || !imprint.bytes().all(|c| c.is_ascii_digit()) {
            return None;
        }
        format!("/modules/article/toplist.php?order=lastupdate&sortid={imprint}&page={page}")
    } else if !id.is_empty() && id.bytes().all(|c| c.is_ascii_alphanumeric()) {
        format!("/top/{id}/{page}.html")
    } else {
        return None;
    };
    let mut out = Vec::new();
    put_int(&mut out, selected as i32);
    put_int(&mut out, page);
    put_text(&mut out, &path);
    Some(out)
}

#[test]
fn top_request_keeps_compatible_sections_and_replaces_stale_sorts() {
    for (section, sort, index, path) in [
        ("postdate", "NEWEST", 1, "/top/postdate/1.html"),
        ("full", "DEFAULT", 2, "/topfull/allvisit/1.html"),
        ("full", "NEWEST", 2, "/topfull/allvisit/1.html"),
        ("postdate", "POPULAR", 2, "/topfull/allvisit/1.html"),
        ("other", "DEFAULT", 0, "/top/lastupdate/1.html"),
        ("weekvote", "DEFAULT", 3, "/top/weekvote/1.html"),
        (
            "wenku_17",
            "NEWEST",
            4,
            "/modules/article/toplist.php?order=lastupdate&sortid=17&page=1",
        ),
    ] {
        let mut data = Vec::new();
        put_text(&mut data, section);
        put_text(&mut data, sort);
        put_int(&mut data, -1);
        put_int(&mut data, 5);
        for s in [
            "lastupdate",
            "NEWEST",
            "postdate",
            "NEWEST",
            "full",
            "POPULAR",
            "weekvote",
            "DEFAULT",
            "wenku_17",
            "NEWEST",
        ] {
            put_text(&mut data, s);
        }
        let out = crate::books::run(325, &data).unwrap();
        let mut r = crate::wire::Reader(&out);
        assert_eq!(r.int(), Some(index));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some(path));
        assert!(r.finish().is_some());
    }
}

fn image(img: ElementRef<'_>) -> &str {
    ["data-original", "data-src", "src"]
        .into_iter()
        .filter_map(|key| img.attr(key))
        .map(str::trim)
        .find(|src| {
            !src.is_empty() && !src.starts_with("data:") && !src.contains("book-cover-no.svg")
        })
        .unwrap_or_default()
}

fn chapter<'a>(href: &'a str, prefix: &str) -> Option<&'a str> {
    let href = href.trim().split(['#', '?']).next()?;
    let path = href
        .strip_prefix("https://www.linovelib.com")
        .or_else(|| href.strip_prefix("https://linovelib.com"))
        .unwrap_or(href);
    let id = path.strip_prefix(prefix)?.strip_suffix(".html")?;
    (!id.is_empty() && id.bytes().all(|b| b.is_ascii_digit())).then_some(id)
}

fn first_text(doc: &Html, selector: &Selector) -> Option<String> {
    match doc.select(selector).next() {
        Some(node) => rich_text(node),
        None => Some(String::new()),
    }
}

pub fn fragment(input: &[u8]) -> Option<Vec<u8>> {
    if input.is_empty() {
        return None;
    }
    let doc = document(std::str::from_utf8(input).ok()?)?;
    let mut title = first_text(&doc, css!("h1"))?;
    if title.is_empty() {
        title = first_text(&doc, css!("div.mlfy_main_sz h1"))?;
    }
    let mut prev = None;
    let mut next = None;
    for link in doc.select(css!("div.mlfy_page a[href]")) {
        let text = rich_text(link)?;
        if prev.is_none() && text.contains("上一") {
            prev = link.attr("href");
        }
        if next.is_none() && text.contains("下一") {
            next = link.attr("href");
        }
    }
    let mut out = Vec::new();
    put_text(&mut out, &title);
    put_text(&mut out, prev.unwrap_or_default());
    put_text(&mut out, next.unwrap_or_default());
    let Some(root) = doc.select(css!("div#TextContent")).next() else {
        return Some(out);
    };
    let img = css!("img");
    fn add_image(out: &mut Vec<u8>, item: ElementRef<'_>) {
        let src = image(item);
        if !src.is_empty() {
            put_int(out, 1);
            put_text(out, src);
        }
    }
    for node in root.child_elements() {
        match node.value().name() {
            "p" => {
                if let Some(picture) = node.select(img).next() {
                    add_image(&mut out, picture);
                }
                let text = rich_text(node)?;
                if !text.is_empty()
                    && !text.contains("內容加載失敗")
                    && !text.contains("内容加载失败")
                {
                    put_int(&mut out, 0);
                    put_text(&mut out, &text);
                }
            }
            "img" => add_image(&mut out, node),
            _ => {
                if node.attr("id") == Some("show-more-images")
                    || node
                        .value()
                        .classes()
                        .any(|class| class.eq_ignore_ascii_case("index-gox"))
                {
                    continue;
                }
                for picture in node.select(img) {
                    add_image(&mut out, picture);
                }
            }
        }
    }
    Some(out)
}

fn pagination(doc: &Html, page: i32) -> Option<i32> {
    static PAGE: std::sync::LazyLock<regex::Regex> =
        std::sync::LazyLock::new(|| regex::Regex::new(r"/([0-9]+)\.html(?:[?#].*)?$").unwrap());
    let anchor_selector = css!("a[href]");
    for selector in [
        css!("div.pages"),
        css!("div.page"),
        css!("div.pagination"),
        css!("ul.pagination"),
        css!("div#page"),
        css!("div.pagelist"),
        css!("div.page_box"),
    ] {
        let Some(container) = doc.select(selector).next() else {
            continue;
        };
        // Ranked pages ship an empty JavaScript pager even when page 2 exists.
        if container.value().classes().any(|c| c == "rank_d_pagesize")
            && container.select(anchor_selector).next().is_none()
        {
            return Some(-1);
        }
        for anchor in container.select(anchor_selector) {
            let text = rich_text(anchor)?;
            let current = PAGE
                .captures(anchor.attr("href")?)
                .and_then(|m| m[1].parse::<i32>().ok());
            if text.contains("下一页")
                || text.contains("下一頁")
                || matches!(text.as_str(), ">" | "›" | "»")
                || current.is_some_and(|n| n > page)
            {
                return Some(1);
            }
        }
        return Some(0);
    }
    Some(-1)
}

pub fn ranking(mut r: crate::wire::Reader<'_>) -> Option<Vec<u8>> {
    let page = r.int()?;
    let html = r.text()?;
    r.finish()?;
    // -1 already means unknown pagination on an otherwise valid ranking.
    Some(ranking_rows(html, page).unwrap_or_else(|| (-2_i32).to_be_bytes().to_vec()))
}

fn ranking_rows(html: &str, page: i32) -> Option<Vec<u8>> {
    let doc = document(html)?;
    let mut out = Vec::new();
    put_int(&mut out, pagination(&doc, page)?);
    let card = css!("div.rank_d_list");
    let name = css!("div.rank_d_b_name a[href]");
    let img = css!("div.rank_d_book_img img");
    let label = css!("div.rank_d_b_cate a");
    let info = css!("div.rank_d_b_info");
    for item in doc.select(card) {
        if item
            .ancestors()
            .filter_map(ElementRef::wrap)
            .any(|ancestor| card.matches(&ancestor))
        {
            return None;
        }
        let Some(link) = item.select(name).next() else {
            continue;
        };
        let Some(id) = chapter(link.attr("href")?, "/novel/") else {
            continue;
        };
        let title = rich_text(link)?;
        if title.is_empty() {
            continue;
        }
        let cover = item.select(img).next().map(image).unwrap_or_default();
        let mut labels = item.select(label);
        let author = match labels.next() {
            Some(a) => rich_text(a)?,
            None => String::new(),
        };
        let summary = match item.select(info).next() {
            Some(el) => rich_text(el)?,
            None => String::new(),
        };
        for field in [id, &title, cover, &author, &summary] {
            put_text(&mut out, field);
        }
        let offset = out.len();
        put_int(&mut out, 0);
        let mut count = 0_i32;
        for tag in labels {
            let text = rich_text(tag)?;
            if !text.is_empty() {
                count += 1;
                put_text(&mut out, &text);
            }
        }
        out[offset..offset + 4].copy_from_slice(&count.to_be_bytes());
    }
    (out.len() > 4).then_some(out)
}

#[test]
fn missing_content_keeps_title_and_optional_navigation_without_blocks() {
    let html = r#"<h1></h1><div class="mlfy_main_sz"><h1>空页</h1></div>
        <p>outside</p><img src="/outside">
        <div class="mlfy_page"><a href="/1">上一章</a><a href="/3">下一章</a></div>"#;
    for (page, previous, next) in [(html, "/1", "/3"), ("<h1>空页</h1>", "", "")] {
        let bytes = fragment(page.as_bytes()).unwrap();
        let mut r = crate::wire::Reader(&bytes);
        for field in ["空页", previous, next] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.finish(), Some(()));
    }
    assert!(fragment(b"").is_none());
}

#[test]
fn chapter_content_removes_notices_and_retains_image_order() {
    use crate::wire::Reader;
    let html = r#"<h1> A &amp; B </h1><div id="TextContent"><p>内容加载失败</p><p>Hello&nbsp; world</p><p><img data-src="/img"></p><div class="index-gox"><img src="/skip"></div></div><div class="mlfy_page"><a href="/2">下一页</a></div>"#;
    let bytes = fragment(html.as_bytes()).unwrap();
    let mut reader = Reader(&bytes);
    for field in ["A & B", "", "/2"] {
        assert_eq!(reader.text(), Some(field));
    }
    assert_eq!(reader.int(), Some(0));
    assert_eq!(reader.text(), Some("Hello world"));
    assert_eq!(reader.int(), Some(1));
    assert_eq!(reader.text(), Some("/img"));
    assert_eq!(reader.finish(), Some(()));
    assert_eq!(
        fragment(html.replace("Hello", "<span>Hello</span>").as_bytes()),
        Some(bytes)
    );
}

#[test]
fn ranking_declines_html_without_usable_cards() {
    for html in ["", "<html>broken</html>", "<div class=rank_d_list></div>"] {
        let mut req = Vec::new();
        put_int(&mut req, 1);
        put_text(&mut req, html);
        assert_eq!(
            ranking(crate::wire::Reader(&req)),
            Some((-2_i32).to_be_bytes().to_vec())
        );
    }
}

#[test]
fn empty_rank_pager_defers_to_row_count_but_a_last_page_link_is_conclusive() {
    let empty = r#"<div class="rank_d_pagesize pagebar pages"></div>"#;
    let last =
        r#"<div class="rank_d_pagesize pagebar pages"><a href="/top/weekvote/1.html">1</a></div>"#;
    assert_eq!(pagination(&document(empty).unwrap(), 1), Some(-1));
    assert_eq!(pagination(&document(last).unwrap(), 1), Some(0));
}

#[test]
fn top_list_uses_first_pagination_and_author() {
    use crate::wire::Reader;
    let html = r#"<div class="rank_d_list"><div class="rank_d_b_name"><a href="/novel/123.html?q=1">ABC</a></div><div class="rank_d_b_cate"><a>作者</a><a>连载</a></div></div><div class="pages"><a href="/list/2.html">2</a></div>"#;
    let mut req = Vec::new();
    put_int(&mut req, 1);
    put_text(&mut req, html);
    let bytes = ranking(Reader(&req)).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.int(), Some(1));
    for field in ["123", "ABC", "", "作者", ""] {
        assert_eq!(r.text(), Some(field));
    }
    assert_eq!(r.int(), Some(1));
    assert_eq!(r.text(), Some("连载"));
    assert_eq!(r.finish(), Some(()));
}

pub fn detail(input: &[u8]) -> Option<Vec<u8>> {
    let doc = document(std::str::from_utf8(input).ok()?)?;
    let meta = |field: &str| -> Option<&str> {
        let property = format!("og:novel:{field}");
        doc.select(css!(r#"meta[property^="og:novel:"]"#))
            .find(|node| node.attr("property") == Some(property.as_str()))
            .map(|node| node.attr("content").unwrap_or_default().trim())
    };
    let title = first_text(&doc, css!("h1.book-name"))?;
    let title = if title.is_empty() {
        meta("book_name").unwrap_or_default()
    } else {
        title.as_str()
    };
    let cover = doc
        .select(css!("div.book-img img"))
        .next()
        .map(image)
        .unwrap_or_default();
    let status = match doc.select(css!("div.book-label a.state")).next() {
        Some(state) => rich_text(state)?,
        None => meta("status").unwrap_or_default().to_owned(),
    };
    let imprint = first_text(&doc, css!("div.book-label a.label"))?;
    let mut paragraphs = Vec::new();
    for p in doc.select(css!("div.book-dec p")) {
        if p.value()
            .classes()
            .any(|class| class.eq_ignore_ascii_case("backupname"))
        {
            continue;
        }
        paragraphs.push(whole_text(p)?.trim().to_owned());
    }
    let mut out = Vec::new();
    for text in [
        title,
        cover,
        meta("author").unwrap_or_default(),
        meta("author_link").unwrap_or_default(),
        &status,
        &imprint,
        paragraphs.join("\n").trim(),
    ] {
        put_text(&mut out, text);
    }
    let mut seen = std::collections::HashSet::new();
    for tag in doc.select(css!("div.book-label span a")) {
        let name = rich_text(tag)?;
        if !name.is_empty() && seen.insert(name.clone()) {
            put_text(&mut out, &name);
        }
    }
    if seen.is_empty() {
        for name in meta("tags")
            .unwrap_or_default()
            .split([' ', ','])
            .map(str::trim)
        {
            if !name.is_empty() && seen.insert(name.to_owned()) {
                put_text(&mut out, name);
            }
        }
    }
    Some(out)
}

#[test]
fn missing_title_keeps_detail_fields_for_the_host_placeholder() {
    let html = r#"<meta property="og:novel:author" content=" A B ">
        <div class="book-img"><img data-src="/cover"></div>
        <div class="book-label"><a class="state">完结</a><a class="label">文库</a>
        <span><a>校园</a><a>校园</a></span></div>
        <div class="book-dec"><p>甲<br>乙</p></div>"#;
    let bytes = detail(html.as_bytes()).unwrap();
    let mut r = crate::wire::Reader(&bytes);
    for field in ["", "/cover", "A B", "", "完结", "文库", "甲\n乙", "校园"] {
        assert_eq!(r.text(), Some(field));
    }
    assert_eq!(r.finish(), Some(()));
}

#[test]
fn detail_falls_back_to_metadata_and_keeps_whole_text() {
    let html = r#"<meta property="og:novel:tags" content="A B, A">
        <meta property="og:novel:book_name" content="title">
        <meta property="og:novel:author" content="author">
        <div class="book-dec"><p class="backupname">skip</p><p>A  B</p><p>  C </p></div>"#;
    let bytes = detail(html.as_bytes()).unwrap();
    let mut r = crate::wire::Reader(&bytes);
    for field in ["title", "", "author", "", "", "", "A  B\nC", "A", "B"] {
        assert_eq!(r.text(), Some(field));
    }
    assert_eq!(r.finish(), Some(()));
    const RICH: &str = "<strong>A</strong><br><span>B</span>";
    assert_eq!(
        detail(html.replace("A  B", RICH).as_bytes()),
        detail(html.replace("A  B", "A\nB").as_bytes())
    );
}

pub fn catalog(input: &[u8], novel: i64) -> Option<Vec<u8>> {
    if input.is_empty() {
        return None;
    }
    let html = std::str::from_utf8(input).ok()?;
    let doc = document(html)?;
    let volumes = css!("div#volume-list div.volume");
    let heading = css!("h2.v-line");
    let cover = css!("a.volume-cover img");
    let links = css!("ul.chapter-list li a[href]");
    let prefix = format!("/novel/{novel}/");
    let mut out = Vec::with_capacity(input.len() / 3);
    for volume in doc.select(volumes) {
        // Nested volumes would repeatedly expand the same chapters in the frame.
        if volume
            .ancestors()
            .filter_map(ElementRef::wrap)
            .any(|parent| {
                parent.value().name() == "div"
                    && parent.value().classes().any(|class| class == "volume")
            })
        {
            return None;
        }
        let title = match volume.select(heading).next() {
            Some(h) => rich_text(h)?,
            None => String::new(),
        };
        let img = volume.select(cover).next().map(image).unwrap_or_default();
        let start = out.len();
        put_text(&mut out, &title);
        put_text(&mut out, img);
        let count_pos = out.len();
        put_int(&mut out, 0);
        let mut count = 0i32;
        for link in volume.select(links) {
            let Some(id) = chapter(link.attr("href")?, &prefix) else {
                continue;
            };
            let text = rich_text(link)?;
            if text.is_empty() {
                continue;
            }
            put_text(&mut out, id);
            put_text(&mut out, &text);
            count += 1;
        }
        if count == 0 {
            out.truncate(start);
        } else {
            out[count_pos..count_pos + 4].copy_from_slice(&count.to_be_bytes());
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_multiple_hosts_and_rejects_cross_book_and_subpages() {
        let html = r#"<div id="volume-list"><div class="volume">
            <h2 class="v-line"> V &amp; 1 </h2>
            <a class="volume-cover"><img data-original="data:x" data-src="/cover.jpg"></a>
            <ul class="chapter-list">
            <li><a href="/novel/2/1.html">X</a>
            <li><a href="/novel/32/1_2.html">X</a>
            <li><a href="https://linovelib.com/novel/32/18.html?q=1#ch"> A&nbsp; B </a>
            </ul></div></div>"#;
        let mut expected = Vec::new();
        put_text(&mut expected, "V & 1");
        put_text(&mut expected, "/cover.jpg");
        put_int(&mut expected, 1);
        put_text(&mut expected, "18");
        put_text(&mut expected, "A B");
        assert_eq!(catalog(html.as_bytes(), 32), Some(expected));
        let rich = html
            .replace(" V &amp; 1 ", "<a>V &amp; 1</a>")
            .replace(" A&nbsp; B ", "<b>A</b> <i>B</i>");
        assert_eq!(catalog(rich.as_bytes(), 32), catalog(html.as_bytes(), 32));
        assert!(catalog(b"", 32).is_none());
        assert_eq!(catalog(html.as_bytes(), 99), Some(Vec::new()));
    }
}
