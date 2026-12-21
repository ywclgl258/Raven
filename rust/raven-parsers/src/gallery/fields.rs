//! Structured site-specific metadata for the WordPress article v2 response.
use super::{
    listing,
    wordpress::{hidden, inline, selector},
};
use crate::{put_int, put_text, MAX_BYTES};
use regex::Regex;
use scraper::{ElementRef, Html, Selector};
use std::sync::LazyLock;

static FILE_SIZE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?i)\b\d+(?:\.\d+)?\s*(?:MB|GB)\b").unwrap());

#[derive(Default)]
struct Fields {
    records: Vec<u8>,
    count: i32,
    file_size: String,
}

impl Fields {
    fn link(&mut self, role: &str, label: &str, href: &str) -> Option<()> {
        if label.trim().is_empty() {
            return Some(());
        }
        for field in [role, label, href] {
            if self.records.len() + 4 + field.len() > MAX_BYTES {
                return None;
            }
            put_text(&mut self.records, field);
        }
        self.count += 1;
        Some(())
    }

    fn emit(self, out: &mut Vec<u8>) {
        put_text(out, &self.file_size);
        put_int(out, self.count);
        out.extend(self.records);
    }
}

fn epic(doc: &Html, out: &mut Vec<u8>) -> Option<()> {
    let mut fields = Fields::default();
    let description = doc
        .select(&selector("meta[name=description]")?)
        .next()
        .and_then(|d| d.attr("content"))
        .unwrap_or_default();
    put_text(out, description);
    let links = selector("a[href]")?;
    for term in doc.select(&selector("dl dt")?) {
        let Some(value) = term.next_siblings().find_map(ElementRef::wrap) else {
            continue;
        };
        let role = match inline(term)?.as_str() {
            "Cosplayer" => "cosplayer",
            "Character" => "character",
            "Series" => "series",
            "Contents" => {
                fields.file_size = FILE_SIZE
                    .find(&value.text().collect::<String>())
                    .map(|m| m.as_str().to_owned())
                    .unwrap_or_default();
                continue;
            }
            _ => continue,
        };
        for link in value.select(&links) {
            fields.link(role, &inline(link)?, link.attr("href")?)?;
        }
    }
    fields.emit(out);
    Some(())
}

fn tele(doc: &Html, excluded: &[Selector], structured: bool, out: &mut Vec<u8>) -> Option<()> {
    static SEP: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?i)<br\s*/?>|</p>|</li>|\r?\n").unwrap());
    static FIELD: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r"(?i)^(Cosplayer|Character|Appear\s*In|Series|File\s*Size)\s*[:：]\s*(.+)$")
            .unwrap()
    });
    let mut fields = Fields::default();
    let article = doc.select(&selector("article")?).next();
    let root = article.unwrap_or_else(|| doc.root_element());
    let anchor = selector("a[href]")?;
    let quote = selector("blockquote")?;
    for node in root.select(&quote).filter(|n| !hidden(*n, root, excluded)) {
        if node
            .descendent_elements()
            .skip(1)
            .any(|n| quote.matches(&n) || excluded.iter().any(|sel| sel.matches(&n)))
        {
            return None;
        }
        for line in SEP.split(&node.inner_html()) {
            if line.trim().is_empty() {
                continue;
            }
            let fragment = Html::parse_fragment(line);
            let label = fragment
                .root_element()
                .text()
                .collect::<String>()
                .split_whitespace()
                .collect::<Vec<_>>()
                .join(" ");
            let Some(m) = FIELD.captures(&label) else {
                continue;
            };
            let value = m[2].trim();
            let role = match m[1].to_ascii_lowercase().as_str() {
                "cosplayer" => "cosplayer",
                "character" => "character",
                key if key.starts_with("file") => {
                    fields.file_size = FILE_SIZE
                        .find(value)
                        .map_or(value, |m| m.as_str())
                        .to_owned();
                    continue;
                }
                _ => "series",
            };
            let href = fragment
                .select(&anchor)
                .next()
                .and_then(|a| a.attr("href"))
                .unwrap_or_default();
            fields.link(role, value, href)?;
        }
    }
    for (role, css) in [
        (
            "category",
            r#"a[rel*="category"], .cat-links a[href], a[href*="/category/" i]"#,
        ),
        (
            "tag",
            r#"a[rel="tag" i], .tags-links a[href], a[href*="/tag/" i]"#,
        ),
    ] {
        for link in root
            .select(&selector(css)?)
            .filter(|n| !hidden(*n, root, excluded))
        {
            fields.link(role, &inline(link)?, link.attr("href").unwrap_or_default())?;
        }
    }
    if fields.file_size.is_empty() {
        if let Some(title) = doc.select(&selector("title")?).next() {
            fields.file_size = FILE_SIZE
                .find(&inline(title)?)
                .map(|m| m.as_str().to_owned())
                .unwrap_or_default();
        }
    }
    fields.emit(out);
    let section = article
        .or_else(|| {
            doc.select(&Selector::parse("div.entry-content").ok()?)
                .next()
        })
        .unwrap_or(root);
    // The host still normalizes URLs and checks the exact host and embed path.
    if structured {
        let start = out.len();
        put_int(out, 0);
        let mut count = 0i32;
        let mut seen = std::collections::HashSet::new();
        for frame in section.select(&selector("iframe")?) {
            for attr in ["src", "data-src", "data-lazy-src"] {
                let Some(url) = frame.attr(attr).map(str::trim).filter(|v| !v.is_empty()) else {
                    continue;
                };
                if seen.insert(url) {
                    put_text(out, url);
                    count += 1;
                }
            }
            if out.len() > MAX_BYTES {
                return None;
            }
        }
        out[start..start + 4].copy_from_slice(&count.to_be_bytes());
        return Some(());
    }
    let mut frames = String::new();
    for frame in section.select(&selector("iframe")?) {
        frames.push_str(&frame.html());
        if frames.len() > MAX_BYTES {
            return None;
        }
    }
    put_text(out, &frames);
    Some(())
}

fn page_links(doc: &Html, out: &mut Vec<u8>) -> Option<()> {
    let links = selector("ul.page-links li.numpages")?;
    let anchor = selector("a[href]")?;
    let mut refs = Vec::new();
    for (index, node) in doc.select(&links).enumerate() {
        if (index == 0
            && !node
                .value()
                .classes()
                .any(|c| c.eq_ignore_ascii_case("current")))
            || inline(node)?.parse::<usize>().ok() != Some(index + 1)
        {
            refs.clear();
            break;
        }
        refs.push(
            node.select(&anchor)
                .next()
                .and_then(|a| a.attr("href"))
                .unwrap_or_default(),
        );
    }
    put_int(out, refs.len() as i32);
    for href in refs {
        put_text(out, href);
    }
    Some(())
}

pub(super) fn extract(
    doc: &Html,
    site: &str,
    excluded: &[Selector],
    structured: bool,
    out: &mut Vec<u8>,
) -> Option<()> {
    match site {
        "galleryepic" => epic(doc, out)?,
        "cosplaytele" => tele(doc, excluded, structured, out)?,
        "4khd" => page_links(doc, out)?,
        "4kup" => put_int(
            out,
            i32::from(
                doc.select(&selector(
                    "a[href*=/category/ai-enhanced/], article.category-ai-enhanced",
                )?)
                .next()
                .is_some(),
            ),
        ),
        _ => (),
    }
    Some(())
}

// The host already verified all link origins, page numbers and canonical identities.
pub(super) fn index(mut r: crate::wire::Reader<'_>) -> Option<Vec<u8>> {
    let title = r.text()?;
    let first = r.int()?;
    let links = r.int()?;
    r.finish()?;
    let total = listing::photo_count(title).unwrap_or_default();
    let pages = (total.saturating_add(19)) / 20;
    let mut out = Vec::new();
    if first != 20
        || !(1..=10_000).contains(&total)
        || !(links == pages || (total % 20 == 0 && links == pages + 1))
    {
        put_int(&mut out, 0);
    } else {
        put_int(&mut out, pages);
        for i in 0..pages {
            put_int(&mut out, (total - i * 20).min(20));
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::wire::Reader;

    #[test]
    fn page_index_requires_contiguous_pages_and_accepts_optional_footer() {
        let mut out = Vec::new();
        let doc = Html::parse_document(
            r#"<ul class="page-links">
          <li class="numpages current"><span>1</span></li>
          <li class="numpages"><a href="/album/2">2</a></li>
        </ul>"#,
        );
        page_links(&doc, &mut out).unwrap();
        assert_eq!(Reader(&out).strings().unwrap(), ["", "/album/2"]);
        let mut out = Vec::new();
        let doc = Html::parse_document(
            r#"<ul class="page-links">
          <li class="numpages current"><span>1</span></li>
          <li class="numpages"><a href="/album/3">3</a></li>
        </ul>"#,
        );
        page_links(&doc, &mut out).unwrap();
        assert!(Reader(&out).strings().unwrap().is_empty());
        let sizes = |title, count| {
            let mut request = Vec::new();
            put_text(&mut request, title);
            put_int(&mut request, 20);
            put_int(&mut request, count);
            let result = index(Reader(&request)).unwrap();
            let mut r = Reader(&result);
            let pages = (0..r.int().unwrap())
                .map(|_| r.int().unwrap())
                .collect::<Vec<_>>();
            assert!(r.finish().is_some());
            pages
        };
        assert_eq!(sizes("31photos", 2), [20, 11]);
        assert_eq!(sizes("40 Photos", 3), [20, 20]);
        assert!(sizes("31photos", 3).is_empty());
        assert!(sizes("10001 photos", 501).is_empty());
    }

    #[test]
    fn public_embed_candidates_follow_article_order_and_keep_lazy_sources() {
        let doc = Html::parse_document(
            r#"<iframe src="/outside"></iframe><article>
            <iframe src="/one" data-src="/two"></iframe>
            <iframe src="/two" data-lazy-src="/three"></iframe></article>"#,
        );
        let mut out = Vec::new();
        tele(&doc, &[], true, &mut out).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.strings(), Some(vec!["/one", "/two", "/three"]));
        r.finish().unwrap();
    }

    #[test]
    fn tele_metadata_excludes_sidebar_and_keeps_only_embedded_markup() {
        let doc = Html::parse_document(
            r#"<article><blockquote>
          <p>Cosplayer: <a href="/model/name/">Stage Name</a><br>Character：Hero</p>
          <p>File Size: 3.5 GB</p>
        </blockquote><aside><a rel="tag" href="/tag/other">Other</a></aside>
        <iframe src="/embed"></iframe></article>"#,
        );
        let mut out = Vec::new();
        tele(&doc, &[selector("aside").unwrap()], false, &mut out).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.text(), Some("3.5 GB"));
        assert_eq!(r.int(), Some(2));
        for expected in [
            "cosplayer",
            "Stage Name",
            "/model/name/",
            "character",
            "Hero",
            "",
        ] {
            assert_eq!(r.text(), Some(expected));
        }
        assert_eq!(r.text(), Some(r#"<iframe src="/embed"></iframe>"#));
        assert!(r.finish().is_some());
    }
}
