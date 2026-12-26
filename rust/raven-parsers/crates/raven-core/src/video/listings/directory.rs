//! Public directory cards. URL resolution and the final host allowlist stay
//! with the site adapter, which may be operating against a mirror.
use super::*;
use crate::wire::Reader;

#[derive(Default)]
struct Entry {
    id: String,
    title: String,
    subtitle: String,
    image: String,
    count: Option<i64>,
    artist: bool,
}

impl Entry {
    fn emit(self, out: &mut Vec<u8>, href: &str) -> Option<()> {
        for field in [href, &self.id, &self.title, &self.subtitle, &self.image] {
            put_text(out, field);
        }
        out.extend(self.count.unwrap_or(-1).to_be_bytes());
        put_int(out, i32::from(self.artist));
        (out.len() <= MAX_BYTES).then_some(())
    }
}

fn parent(e: ElementRef<'_>) -> Option<ElementRef<'_>> {
    e.parent().and_then(ElementRef::wrap)
}

fn title_or_link(a: ElementRef<'_>, selector: &Selector) -> Option<String> {
    let heading = first(a, selector);
    if heading.is_empty() {
        Some(clean(&dom::rich_text(a)?))
    } else {
        Some(heading)
    }
}

fn cards(root: ElementRef<'_>, segment: &str, missav: bool, out: &mut Vec<u8>) -> Option<()> {
    let wrapper = if missav {
        css!("div.space-y-2,div.text-center,div.missav_media-space-y-2,div.missav_media-text-center,li")
    } else {
        css!("li,div.category-wrapper,div.performerCard,div.channelCard")
    };
    let attrs: &[&str] = if missav {
        &["data-src", "src"]
    } else {
        &["data-thumb_url", "data-src", "data-image", "src"]
    };
    let mut scans = 0usize;
    // Flat directories can share one parent across thousands of sibling links.
    let mut last_card = None;
    let mut card_image = None;
    let mut card_count = None;
    let category = !missav && segment == "/categories/";
    let category_links = css!(".categoriesListSection .categoryTitleWrapper a[href]");
    let has_category_grid = category && root.select(category_links).next().is_some();
    let selector = if segment == "/playlist/" {
        css!("#showAllPlaylistSection .title a[href],#playListSection .title a[href]")
    } else if has_category_grid {
        category_links
    } else {
        css!("a[href]")
    };
    for a in root.select(selector) {
        let href = a.attr("href")?;
        if !(has_category_grid
            || href.to_ascii_lowercase().contains(segment)
            || (category && href.contains("/video?")))
        {
            continue;
        }
        let id = if missav {
            let slug = href
                .split_once(segment)
                .map_or(href, |(_, slug)| slug)
                .split(['?', '#'])
                .next()?
                .trim_end_matches('/');
            if slug.trim().is_empty() || slug == "ranking" || slug.contains('/') {
                continue;
            }
            public_page::component(slug)
        } else {
            String::new()
        };
        let card = a
            .ancestors()
            .filter_map(ElementRef::wrap)
            .find(|e| wrapper.matches(e))
            .or_else(|| parent(a))
            .unwrap_or(a);
        if last_card != Some(card.id()) {
            scans += card.descendants().count();
            if scans > MAX_BYTES {
                return None;
            }
            last_card = Some(card.id());
            card_image = card.select(css!("img")).next();
            card_count = if missav {
                card.select(css!("p,span"))
                    .map(text)
                    .find(|s| s.bytes().any(|b| b.is_ascii_digit()))
                    .and_then(|s| count(&s))
            } else if segment == "/playlist/" {
                count(&first(
                    card,
                    css!(".thumbCountUpdated span,.playlist-videos .number"),
                ))
            } else {
                count(&first(card, css!(".videoCount,.videosNumber,.videos,var")))
            };
        }
        let title = if missav {
            title_or_link(a, css!("h4,h3,span"))?
        } else if let Some(title) = a.attr("title").filter(|s| !s.trim().is_empty()) {
            clean(title)
        } else {
            title_or_link(a, css!("strong,span.title,.performerCardName"))?
        };
        let img = a.select(css!("img")).next().or(card_image);
        Entry {
            id,
            title,
            image: thumbnail(img, attrs),
            count: card_count,
            ..Entry::default()
        }
        .emit(out, href)?;
    }
    Some(())
}

pub(in crate::video) fn index_cards(
    root: ElementRef<'_>,
    mode: i32,
    out: &mut Vec<u8>,
) -> Option<()> {
    let (links, heading) = match mode {
        17 => (css!("a.hh-person[href*='/model?']"), css!(".model-name")),
        18 => (
            css!("app-tags a.tag-card[href*='/tag/']"),
            css!(".tag-card__name"),
        ),
        _ => return None,
    };
    for a in root.select(links) {
        let title = first(a, heading);
        if title.is_empty() {
            continue;
        }
        let image = thumbnail(a.select(css!("img")).next(), &["data-src", "src"]);
        put_text(out, a.attr("href")?);
        put_text(out, &title);
        put_text(out, &image);
        let total = count(&first(a, css!(".tag-card__count"))).unwrap_or(-1);
        out.extend(total.to_be_bytes());
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    Some(())
}

fn r34v_image(root: ElementRef<'_>) -> String {
    thumbnail(
        root.select(css!("img")).next(),
        &["data-rd-src", "src", "data-rd-jpg", "data-src"],
    )
}

fn standard(root: ElementRef<'_>, segment: &str, works: bool, out: &mut Vec<u8>) -> Option<()> {
    let root = if works {
        root
    } else {
        root.select(css!("#list_categories_categories_list_items,#list_tags_tags_list_items,#list_models_models_list_items,#list_channels_channels_list_items,#list_dvds_channels_list_items,.thumbs")).next().unwrap_or(root)
    };
    for a in root.select(css!("a[href]")) {
        let href = a.attr("href")?;
        let Some(id) = href
            .split_once(segment)
            .and_then(|(_, slug)| slug.split(['/', '?', '#']).next())
            .filter(|s| !s.is_empty())
        else {
            continue;
        };
        let mut row = Entry {
            id: id.to_owned(),
            ..Entry::default()
        };
        if works {
            row.title = clean(&dom::rich_text(a)?);
            if row.title.is_empty() || pattern!(r"(?i)^all\s+\d+$").is_match(&row.title) {
                continue;
            }
        } else {
            row.title = first(a, css!(".thumb_title"));
            if row.title.is_empty() {
                row.title = clean(a.attr("title").unwrap_or(""));
            }
            if row.title.is_empty() {
                row.title = clean(&dom::rich_text(a)?);
            }
            if row.title.is_empty() {
                row.title = id.replace('-', " ");
            }
            row.image = r34v_image(a);
            row.count = count(&first(a, css!(".videos,.count,.thumb_count")));
        }
        row.emit(out, href)?;
    }
    Some(())
}

fn ranking(root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let rows = css!("li.cs-row");
    let artists = root.select(rows).next().is_none();
    let (scope, selector) = if artists {
        let Some(wrap) = root
            .select(css!("h2.title"))
            .find(|h| text(*h).eq_ignore_ascii_case("Top Artists"))
            .and_then(parent)
            .and_then(parent)
            .and_then(|e| e.select(css!(".aside_wrap")).next())
        else {
            return Some(());
        };
        (wrap, css!(r#"a.item[href*="/models/" i]"#))
    } else {
        (root, rows)
    };
    let mut scans = 0usize;
    for row in scope.select(selector) {
        scans += row.descendants().count();
        if scans > MAX_BYTES {
            return None;
        }
        let a = if artists {
            row
        } else {
            let Some(link) = row
                .select(css!(r#"a[href*="/tags/" i],a[href*="/characters/" i]"#))
                .next()
            else {
                continue;
            };
            link
        };
        let href = a.attr("href")?;
        let slug = href
            .split(['?', '#'])
            .next()?
            .trim_end_matches('/')
            .rsplit('/')
            .next()?;
        if slug.trim().is_empty() {
            continue;
        }
        let mut title = first(
            row,
            if artists {
                css!(".name,.title,.thumb_title")
            } else {
                css!(".cs-row__t")
            },
        );
        if title.is_empty() {
            title = clean(&dom::rich_text(a)?);
        }
        let subtitle = first(
            row,
            if artists {
                css!(".rating")
            } else {
                css!(".cs-row__v")
            },
        );
        let count = if artists { None } else { count(&subtitle) };
        Entry {
            id: slug.to_owned(),
            title,
            subtitle,
            image: r34v_image(row),
            count,
            artist: artists,
        }
        .emit(out, href)?;
    }
    Some(())
}

pub(in crate::video) fn parse(kind: i32, mut r: Reader<'_>) -> Option<Vec<u8>> {
    let segment = r.text()?;
    let html = r.text()?;
    r.finish()?;
    let fields = directory_fields(kind, segment, html);
    if kind == 142 {
        // A valid empty directory still needs a success flag.
        return Some(fields.unwrap_or_else(|| 0i32.to_be_bytes().to_vec()));
    }
    fields
}

fn directory_fields(kind: i32, segment: &str, html: &str) -> Option<Vec<u8>> {
    let doc = dom::document(html)?;
    let root = doc.root_element();
    if kind == 142 && root.select(css!("base[href]")).next().is_some() {
        return None;
    }
    let mut out = Vec::new();
    match kind {
        142 if matches!(
            segment,
            "/categories/" | "/pornstar/" | "/channels/" | "/playlist/"
        ) =>
        {
            put_int(&mut out, 1);
            cards(root, segment, false, &mut out)?
        }
        143 if matches!(segment, "/genres/" | "/actresses/" | "/makers/") => {
            cards(root, segment, true, &mut out)?
        }
        144 if matches!(
            segment,
            "/categories/" | "/tags/" | "/models/" | "/channels/"
        ) =>
        {
            standard(root, segment, false, &mut out)?
        }
        145 => standard(root, "/top-characters/", true, &mut out)?,
        146 => ranking(root, &mut out)?,
        _ => return None,
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    fn fields(kind: i32, segment: &str, html: &str) -> Option<Vec<u8>> {
        let mut data = Vec::new();
        put_text(&mut data, segment);
        put_text(&mut data, html);
        parse(kind, Reader(&data))
    }

    #[test]
    fn empty_directories_emit_empty_frames_except_for_rejected_bases() {
        for (kind, segment) in [
            (142, "/channels/"),
            (143, "/actresses/"),
            (144, "/tags/"),
            (145, ""),
            (146, ""),
        ] {
            for html in [
                "",
                "<div class='empty-content'>No videos found</div>",
                "<script src='/cdn-cgi/challenge-platform/scripts/jsd/main.js'></script>",
            ] {
                let empty = if kind == 142 {
                    1i32.to_be_bytes().to_vec()
                } else {
                    vec![]
                };
                assert_eq!(fields(kind, segment, html), Some(empty));
            }
        }
        let html = "<base href='/'><a href='/categories/animation/'>Animation</a>";
        assert_eq!(fields(142, "/categories/", html), Some(vec![0; 4]));
    }

    #[test]
    fn works_ignore_unicode_totals_and_keep_absolute_links_with_passive_scripts() {
        let html = r#"<script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script>
            <a href="/top-characters/all/">ALL&nbsp;１２</a>
            <a href="/top-characters/more/">All ١٢٣</a>
            <a href="https://rule34video.com/top-characters/blue-mage/">Blue <b>Mage</b></a>"#;
        let mut expected = Vec::new();
        Entry {
            id: "blue-mage".into(),
            title: "Blue Mage".into(),
            ..Entry::default()
        }
        .emit(
            &mut expected,
            "https://rule34video.com/top-characters/blue-mage/",
        )
        .unwrap();
        assert_eq!(fields(145, "", html), Some(expected));
    }

    #[test]
    fn flat_maker_directory_shares_card_scan_but_prefers_each_links_image() {
        let html = "<a href='/makers/a'>A</a><a href='/makers/b'><img src='/b.jpg'>B</a>";
        let html = format!(
            "<div><img src='/a.jpg'><p>12 videos</p>{}</div>",
            html.repeat(1500)
        );
        let payload = fields(143, "/makers/", &html).unwrap();
        let mut r = Reader(&payload);
        for _ in 0..1500 {
            for (href, id, title, image) in [
                ("/makers/a", "a", "A", "/a.jpg"),
                ("/makers/b", "b", "B", "/b.jpg"),
            ] {
                assert_eq!(
                    (r.text(), r.text(), r.text()),
                    (Some(href), Some(id), Some(title))
                );
                assert_eq!(
                    (r.text(), r.text(), r.long(), r.int()),
                    (Some(""), Some(image), Some(12), Some(0))
                );
            }
        }
        assert!(r.finish().is_some());
    }

    #[test]
    fn directory_preserves_priority_cover_counts_and_origin_relative_urls() {
        let payload=fields(143,"/genres/",r#"<li><img data-src="data:x" src="/p.jpg"><a href="/genres/cat%20one/?q=1"><h3>First</h3></a><p>2.5K videos</p></li><a href="/genres/ranking">skip</a>"#).unwrap();
        let mut r = Reader(&payload);
        assert_eq!(
            (r.text(), r.text(), r.text()),
            (
                Some("/genres/cat%20one/?q=1"),
                Some("cat one"),
                Some("First")
            )
        );
        assert_eq!(
            (r.text(), r.text(), r.long(), r.int()),
            (Some(""), Some("/p.jpg"), Some(2500), Some(0))
        );
        assert!(r.finish().is_some());
        assert_eq!(
            fields(142, "/categories/", "<base href='/other/'>"),
            Some(vec![0; 4])
        );
        let works = fields(
            145,
            "",
            r#"<a href="/top-characters/all">All 12</a><a href="/top-characters/cat">Cat</a>"#,
        )
        .unwrap();
        assert_eq!(Reader(&works).text(), Some("/top-characters/cat"));
    }
}
