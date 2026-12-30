//! Parse a public result page in one pass across JNI. The host applies the
//! provider's existing URL policy to every link, image, author and preview.
use super::{count, duration, height, stars, HashSet, LazyLock, Regex};
use crate::{dom, put_int, put_text, MAX_BYTES};
use scraper::{ElementRef, Selector};

macro_rules! css {
    ($s:literal) => {{
        static SELECTOR: LazyLock<Selector> =
            LazyLock::new(|| Selector::parse($s).expect("constant listing selector"));
        &*SELECTOR
    }};
}

pub(super) mod albums;
pub(super) mod directory;
pub(super) mod player;
pub(super) mod public_page;

fn clean(s: &str) -> String {
    s.replace(['\u{200b}', '\u{feff}'], "")
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn text(e: ElementRef<'_>) -> String {
    if let Some(s) = dom::plain_text(e) {
        return clean(&s);
    }
    let mut value = String::new();
    for node in e.descendants() {
        if let Some(s) = node.value().as_text() {
            if !node.ancestors().take_while(|a| a.id() != e.id()).any(|a| {
                a.value()
                    .as_element()
                    .is_some_and(|v| matches!(v.name(), "script" | "style"))
            }) {
                value.push_str(s);
            }
        } else if node.value().as_element().is_some_and(|v| {
            matches!(
                v.name(),
                "br" | "p" | "div" | "li" | "section" | "h1" | "h2" | "h3"
            )
        }) {
            value.push(' ');
        }
    }
    clean(&value.replace('\u{ad}', ""))
}

fn first(e: ElementRef<'_>, sel: &Selector) -> String {
    e.select(sel).next().map(text).unwrap_or_default()
}

fn attr(e: Option<ElementRef<'_>>, key: &str) -> String {
    e.and_then(|v| v.attr(key)).unwrap_or_default().to_owned()
}

fn thumbnail(img: Option<ElementRef<'_>>, attrs: &[&str]) -> String {
    attrs
        .iter()
        .filter_map(|name| img?.attr(name))
        .find(|s| {
            !s.trim().is_empty()
                && !s
                    .get(..5)
                    .is_some_and(|head| head.eq_ignore_ascii_case("data:"))
        })
        .unwrap_or_default()
        .to_owned()
}

fn quality(item: ElementRef<'_>) -> i32 {
    let Some(e) = item
        .select(css!(
            "[data-quality], .video-quality, .quality, .resolution"
        ))
        .next()
    else {
        return 0;
    };
    if let Some(s) = e.attr("data-quality").filter(|v| !v.trim().is_empty()) {
        height(s, true)
    } else {
        height(&text(e), true)
    }
}

#[derive(Default)]
struct Card {
    key: String,
    title: String,
    image: String,
    preview: String,
    date: String,
    author: String,
    author_href: String,
    badge: String,
    rating: String,
    duration: String,
    views: String,
}

impl Card {
    fn emit(&self, out: &mut Vec<u8>, quality: i32) -> Option<()> {
        for field in [
            &self.key,
            &self.title,
            &self.image,
            &self.preview,
            &self.date,
            &self.author,
            &self.author_href,
            &self.badge,
            &self.rating,
        ] {
            if out.len() + field.len() + 4 > MAX_BYTES {
                return None;
            }
            put_text(out, field);
        }
        put_int(out, duration(&self.duration).unwrap_or(0));
        out.extend_from_slice(&count(&self.views).unwrap_or(-1).to_be_bytes());
        out.extend_from_slice(&stars(&self.rating).unwrap_or(-1.0).to_be_bytes());
        put_int(out, quality);
        Some(())
    }
}

fn hanime(item: ElementRef<'_>) -> Option<Card> {
    let link = if item.value().name() == "a" {
        item
    } else {
        item.select(css!(r#"a.video-link[href*="watch" i]"#))
            .next()?
    };
    let key = pattern!(r"[?&]v=([0-9]+)").captures(link.attr("href")?)?[1].to_owned();
    let mut title = first(item, css!(".title,.home-rows-videos-title"));
    if title.is_empty() {
        title = clean(item.attr("title").unwrap_or_default())
    }
    if title.is_empty() {
        return None;
    }
    let mut stats = item.select(css!(".stats-container .stat-item"));
    Some(Card {
        key,
        title,
        image: thumbnail(item.select(css!("img")).next(), &["src", "data-src"]),
        rating: stats.next().map(text).unwrap_or_default(),
        views: stats.next().map(text).unwrap_or_default(),
        duration: first(item, css!(".duration, .card-mobile-duration")),
        author: first(
            item,
            css!(".card-mobile-user, .video-author, .channel-name"),
        ),
        date: first(item, css!(".card-mobile-date, .upload-date, time")),
        ..Card::default()
    })
}

fn missav_cards() -> &'static Selector {
    css!("div.thumbnail.group,div.missav_media-thumbnail.missav_media-group")
}

fn missav(item: ElementRef<'_>) -> Option<Card> {
    let key = attr(item.select(css!("a[href]")).next(), "href");
    let mut title = first(item, css!("div.truncate a,div.missav_media-truncate a"));
    if title.is_empty() {
        title = clean(&attr(item.select(css!("img[alt]")).next(), "alt"))
    }
    if title.is_empty() || key.trim().is_empty() || key.trim_start().starts_with('#') {
        return None;
    }
    let duration = item
        .select(css!("span.absolute,span.missav_media-absolute"))
        .map(text)
        .find(|label| duration(label).is_some())
        .unwrap_or_default();
    let badge = item
        .select(css!(
            "a.bg-blue-800,span.bg-blue-800,a.bg-red-800,span.bg-red-800,.missav_media-bg-blue-800,.missav_media-bg-red-800"
        ))
        .map(text)
        .find(|s| !s.is_empty() && s != &duration)
        .unwrap_or_default();
    Some(Card {
        key,
        title,
        duration,
        badge,
        image: thumbnail(item.select(css!("img")).next(), &["data-src", "src"]),
        preview: attr(item.select(css!("video[data-src]")).next(), "data-src"),
        ..Card::default()
    })
}

fn r34v(item: ElementRef<'_>) -> Option<Card> {
    let link = item.select(css!(r#"a.th, a[href*="/video/" i]"#)).next()?;
    let key = link.attr("href")?.to_owned();
    let img = item.select(css!("img")).next();
    let mut title = first(item, css!(".thumb_title"));
    if title.is_empty() {
        title = clean(&attr(img, "alt"))
    }
    if title.is_empty() {
        title = clean(&attr(Some(link), "title"))
    }
    Some(Card {
        key,
        title,
        image: thumbnail(img, &["data-rd-src", "src", "data-rd-jpg", "data-src"]),
        duration: first(item, css!(".time")),
        views: first(item, css!(".video-views-count")),
        rating: first(item, css!(".video-card-meta__rating,.rating")),
        date: first(item, css!(".added,.date,.video-card-meta__date,time")),
        badge: first(item, css!(".futa")),
        preview: attr(item.select(css!("[data-preview]")).next(), "data-preview"),
        ..Card::default()
    })
}

fn pornhub(item: ElementRef<'_>, mobile: bool) -> Option<Card> {
    let links = css!(r#"a[href*="viewkey" i]"#);
    let key = match item
        .attr("data-video-vkey")
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        Some(key) => key.to_owned(),
        None => pattern!(r"(?i)viewkey=([0-9a-z]+)")
            .captures(item.select(links).next()?.attr("href")?)?[1]
            .to_owned(),
    };
    if mobile && !pattern!(r"(?i)^[0-9a-z]{8,24}$").is_match(&key) {
        return None;
    }
    let anchor_title = |a: ElementRef<'_>| {
        a.attr("title")
            .filter(|s| !s.trim().is_empty())
            .map(clean)
            .unwrap_or_else(|| text(a))
    };
    let title = item
        .select(css!(
            r#"span.title a[href*="viewkey" i],div.title a[href*="viewkey" i]"#
        ))
        .next()
        .into_iter()
        .chain(item.select(links))
        .map(anchor_title)
        .find(|s| !s.is_empty())?;
    let image=item.select(css!("img[data-image],img[data-src],img[data-thumb_url],img[data-mediumthumb],img[data-poster],img[src]")).next();
    let author = item
        .select(css!(".usernameWrap a[href],.videoUploaderBlock a[href]"))
        .next();
    let mut card = Card {
        key,
        title,
        image: thumbnail(
            image,
            &[
                "data-image",
                "data-src",
                "data-thumb_url",
                "data-mediumthumb",
                "data-poster",
                "src",
            ],
        ),
        author: author.map(text).unwrap_or_default(),
        author_href: attr(author, "href"),
        ..Card::default()
    };
    if mobile {
        card.duration = first(item, css!("div.duration span.time,span.time,var.duration"));
        card.views = first(item, css!("div.views,span.views var"))
            .split(' ')
            .next()?
            .to_owned();
        card.rating = first(item, css!(".rating-container .value,div.value,.rating"));
        card.date = first(item, css!(".added,.uploadDate,var.added"));
        card.preview = attr(item.select(css!("[data-webm]")).next(), "data-webm");
    } else {
        card.duration = first(item, css!("var.duration"));
        card.views = first(item, css!("span.views var"));
        card.rating = first(item, css!(".rating-container .value,.rating"));
        card.date = first(item, css!("var.added,.added"));
        card.preview = attr(
            item.select(css!("img[data-mediabook]")).next(),
            "data-mediabook",
        );
    }
    Some(card)
}

fn pages(root: ElementRef<'_>, kind: i32) -> (Option<i32>, Option<i32>) {
    if kind == 152 {
        let mut page = None;
        for el in root.select(css!("button.page-of,[data-rd-jump],nav.fs-pager button")) {
            if let Some(c) = pattern!(r"Page\s+([0-9,]+)\s+of\s+([0-9,]+)").captures(&text(el)) {
                page = c[1].replace(',', "").parse().ok();
                if let Ok(total) = c[2].replace(',', "").parse() {
                    return (page, Some(total));
                }
                break;
            }
        }
        let last = root
            .select(css!("nav a[data-page],.pagination a,.fs-pager a"))
            .filter_map(|e| {
                e.attr("data-page")
                    .and_then(|s| s.parse().ok())
                    .or_else(|| {
                        pattern!(r"/([0-9]+)/?(?:\?.*)?$").captures(e.attr("href")?)?[1]
                            .parse()
                            .ok()
                    })
            })
            .max();
        return (page, last);
    }
    let selector = match kind {
        150 => css!(r#"ul.pagination a[href*="page" i]"#),
        153 => css!(r#"a[href*="page=" i],li.page_number a[href]"#),
        _ => css!(r#"a[href*="page=" i]"#),
    };
    let total = root
        .select(selector)
        .filter_map(|e| {
            if kind == 153 {
                if let Ok(n) = text(e).parse() {
                    return Some(n);
                }
            }
            pattern!(r"[?&]page=([0-9]+)").captures(e.attr("href")?)?[1]
                .parse()
                .ok()
        })
        .max();
    (None, total)
}

pub(super) fn parse(kind: i32, html: &str) -> Option<Vec<u8>> {
    match listing_page(kind, html) {
        // Public Hanime discards even the heading and pager on unusable pages.
        // A recognized empty search keeps its original header.
        None if kind == 150 => {
            let mut out = Vec::new();
            put_int(&mut out, -1);
            put_int(&mut out, -1);
            put_text(&mut out, "");
            Some(out)
        }
        page => page,
    }
}

fn listing_page(kind: i32, html: &str) -> Option<Vec<u8>> {
    let doc = dom::document(html)?;
    let root = doc.root_element();
    let mut out = Vec::new();
    let has_cards = write_listing(kind, root, &mut out)?;
    (has_cards || empty_listing(kind, root, html)).then_some(out)
}

pub(super) fn hanime_account(root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<bool> {
    let has_cards = write_listing(150, root, out)?;
    Some(has_cards || !has_video_link(root))
}

fn has_video_link(root: ElementRef<'_>) -> bool {
    root.select(css!(
        "div.video-item-container a.video-link,.home-rows-videos-wrapper > a[href*='/watch?']"
    ))
    .next()
    .is_some()
}

fn write_listing(kind: i32, root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<bool> {
    let (current, last) = pages(root, kind);
    let title = match kind {
        150 => first(root, css!("h1,.horizontal-row-title h3")),
        151..=153 => first(root, css!("h1")),
        _ => String::new(),
    };
    put_int(out, current.unwrap_or(-1));
    put_int(out, last.unwrap_or(-1));
    put_text(out, &title);
    let header = out.len();
    emit_cards(kind, root, out)?;
    Some(out.len() > header)
}

fn empty_listing(kind: i32, root: ElementRef<'_>, html: &str) -> bool {
    let markers = match kind {
        150 => {
            if has_video_link(root) || hanime_challenge(html) {
                return false;
            }
            if root
                .select(css!(
                    "div.video-item-container,form[action*='/search'] input[name=query i]"
                ))
                .next()
                .is_some()
            {
                return true;
            }
            pattern!(r"(?i)沒有找到|没有找到|找不到|暫無|暂无|no results")
        }
        151 => {
            if html.contains("window.searchQuery")
                || html.contains("recombee.SearchItems")
                || html.contains("videoSearchRecommend")
            {
                return true;
            }
            pattern!(r"(?i)沒有找到|没有找到|找不到|暫無|暂无|no results")
        }
        152 => {
            if root.select(css!(".thumbs,.empty-content")).next().is_some() {
                return true;
            }
            pattern!(
                r"(?i)no videos found|no results|nothing found|沒有找到|没有找到|找不到|暫無|暂无"
            )
        }
        153 => {
            if root
                .select(css!(".noVideos,.no-videos,.no-results,.noResults"))
                .next()
                .is_some()
            {
                return true;
            }
            pattern!(
                r"(?i)no results|didn't match any|no videos found|nothing found|沒有找到|没有找到|找不到|無結果|无结果|暫無|暂无|未找到|沒有符合|没有符合"
            )
        }
        170 => {
            if root.select(css!(".video-item")).next().is_some() {
                return false;
            }
            if root.select(css!(".video-list")).next().is_some() {
                return true;
            }
            pattern!(
                r"(?i)找不到|沒有找到|没有找到|無結果|无结果|暫無|暂无|no results|nothing found"
            )
        }
        171 => {
            pattern!(r"(?i)沒有結果|没有结果|沒有找到|没有找到|找不到|暫無影片|暂无影片|no results")
        }
        _ => return false,
    };
    dom::rich_text(root).is_some_and(|s| markers.is_match(&s))
}

pub(super) fn hanime_challenge(html: &str) -> bool {
    pattern!(r"(?i)just a moment|checking your browser|cf-mitigated").is_match(html)
}

fn emit_cards(kind: i32, root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let header = out.len();
    let mut seen = HashSet::new();
    let scope = match kind {
        152 => root.select(css!("#custom_list_videos_latest_videos_list_items,.thumbs")).next(),
        153 => root.select(css!(
            "#videoSearchResult,.searchResults,.search-result,#videoCategorySection,#mostRecentVideoSection,#playListSection.playlistRedesign__list"
        )).next(),
        _ => None,
    }.unwrap_or(root);
    let selectors: &[&Selector] = match kind {
        150 => &[css!(
            "div.video-item-container,.home-rows-videos-wrapper > a[href*='/watch?']"
        )],
        151 => &[missav_cards()],
        152 => &[css!("div[data-video-card-id]"), css!("div.item.thumb")],
        153 => &[
            css!("li.pcVideoListItem,div.pcVideoListItem"),
            css!(
                "li[data-video-vkey],div[data-video-vkey],li.videoblock,li.playlistRedesign__video"
            ),
        ],
        _ => return None,
    };
    for (i, selector) in selectors.iter().enumerate() {
        let mut candidates = scope.select(selector).peekable();
        if candidates.peek().is_none() {
            continue;
        }
        for item in candidates {
            let card = match kind {
                150 => hanime(item),
                151 => missav(item),
                152 => r34v(item),
                153 => pornhub(item, i == 1),
                _ => None,
            };
            if let Some(card) = card {
                if seen.insert(card.key.clone()) {
                    card.emit(out, quality(item))?
                }
            }
        }
        if kind != 153 || out.len() > header {
            break;
        }
    }
    Some(())
}

fn anchors(
    root: ElementRef<'_>,
    selector: &Selector,
    prefix: Option<&str>,
    out: &mut Vec<u8>,
) -> Option<()> {
    let offset = out.len();
    put_int(out, 0);
    let mut n = 0i32;
    for link in root.select(selector) {
        let Some(href) = link.attr("href") else {
            continue;
        };
        let value = if let Some(marker) = prefix {
            let Some((_, suffix)) = href.split_once(marker) else {
                continue;
            };
            let slug = suffix.split(['?', '#']).next()?.trim_end_matches('/');
            if slug.trim().is_empty()
                || slug.contains('/')
                || (marker == "/actresses/" && slug == "ranking")
            {
                continue;
            }
            slug
        } else {
            href
        };
        let label = text(link);
        if out.len() + value.len() + label.len() + 8 > MAX_BYTES {
            return None;
        }
        put_text(out, value);
        put_text(out, &label);
        n += 1;
    }
    out[offset..offset + 4].copy_from_slice(&n.to_be_bytes());
    Some(())
}

pub(super) fn missav_detail(html: &str) -> Option<Vec<u8>> {
    let doc = dom::document(html)?;
    let root = doc.root_element();
    let mut out = Vec::new();
    emit_optional_schema(root, &mut out);
    put_text(&mut out, &first(root, css!("h1")));
    let mut poster = attr(
        root.select(css!("video.player,video.missav_media-player"))
            .next(),
        "data-poster",
    );
    if poster.trim().is_empty() {
        poster = attr(
            root.select(css!(r#"meta[property="og:image" i]"#)).next(),
            "content",
        )
    }
    put_text(&mut out, &poster);
    let raw = attr(
        root.select(css!(r#"meta[property="og:video:duration" i]"#))
            .next(),
        "content",
    );
    put_int(&mut out, duration(&clean(&raw)).unwrap_or_default());
    let description = attr(
        root.select(css!(r#"meta[property="og:description" i]"#))
            .next(),
        "content",
    );
    put_text(&mut out, &clean(&description));
    let mut date = attr(root.select(css!("time[datetime]")).next(), "datetime");
    if date.trim().is_empty() {
        date = first(root, css!("time"))
    }
    if date.trim().is_empty() {
        let offset = out.len();
        put_int(&mut out, 0);
        let mut n = 0i32;
        let labels = css!(
            "div.text-secondary,span.font-medium,div.missav_media-text-secondary,span.missav_media-font-medium"
        );
        for candidate in root.select(labels) {
            let value = text(candidate);
            if out.len() + 4 + value.len() > MAX_BYTES {
                return None;
            }
            put_text(&mut out, &value);
            n += 1;
        }
        out[offset..offset + 4].copy_from_slice(&n.to_be_bytes());
    } else {
        put_int(&mut out, 1);
        put_text(&mut out, &date);
    }
    anchors(
        root,
        css!(r#"a[href*="/actresses/" i]"#),
        Some("/actresses/"),
        &mut out,
    )?;
    anchors(
        root,
        css!(r#"a[href*="/genres/" i]"#),
        Some("/genres/"),
        &mut out,
    )?;
    anchors(
        root,
        css!(r#"a[href*="/tags/" i]"#),
        Some("/tags/"),
        &mut out,
    )?;
    anchors(
        root,
        css!(r#"a[href*="/makers/" i],a[href*="/series/" i],a[href*="/labels/" i]"#),
        None,
        &mut out,
    )?;
    let mut seen = HashSet::new();
    for item in root.select(missav_cards()) {
        if let Some(card) = missav(item) {
            if seen.insert(card.key.clone()) {
                card.emit(&mut out, quality(item))?
            }
        }
    }
    Some(out)
}

fn listing_duration(e: ElementRef<'_>) -> Option<i32> {
    let node = e
        .select(css!(
            r#"[itemprop="duration" i],.video-item-duration,.duration,.time"#
        ))
        .next()?;
    let label = ["content", "datetime"]
        .iter()
        .filter_map(|key| node.attr(key))
        .find(|s| !s.trim().is_empty())
        .map(clean)
        .unwrap_or_else(|| text(node));
    duration(&label)
}

fn emit_strings<'a>(out: &mut Vec<u8>, items: impl Iterator<Item = &'a str>) -> Option<()> {
    let start = out.len();
    put_int(out, 0);
    let mut count = 0_i32;
    for value in items {
        if out.len() + 4 + value.len() > MAX_BYTES {
            return None;
        }
        put_text(out, value);
        count += 1;
    }
    out[start..start + 4].copy_from_slice(&count.to_be_bytes());
    Some(())
}

struct BrowseFields<'a> {
    title: &'a str,
    fallback: &'a str,
    length: Option<i32>,
    views: Option<i64>,
    rating: Option<f32>,
    quality: i32,
    dates: &'a [String],
}

impl BrowseFields<'_> {
    fn emit<'a>(&self, out: &mut Vec<u8>, images: impl Iterator<Item = &'a str>) -> Option<()> {
        if out.len() + 8 + self.title.len() + self.fallback.len() > MAX_BYTES {
            return None;
        }
        put_text(out, self.title);
        put_text(out, self.fallback);
        put_int(out, self.length.unwrap_or(0));
        out.extend_from_slice(&self.views.unwrap_or(-1).to_be_bytes());
        out.extend_from_slice(&self.rating.unwrap_or(-1.0).to_be_bytes());
        put_int(out, self.quality);
        emit_strings(out, self.dates.iter().map(String::as_str))?;
        emit_strings(out, images)
    }
}

fn browse_card(kind: i32, item: ElementRef<'_>, detail: bool, out: &mut Vec<u8>) -> Option<()> {
    let mut image = item.select(css!("img")).next();
    let mut fallback_src = None;
    let mut date = Vec::new();
    let mut rating = None;
    let mut views = None;
    let mut length = listing_duration(item);
    let title;
    let mut fallback = String::new();
    let mut quality = quality(item);
    let covers: &[&str] = match kind {
        170 => {
            title = first(item, css!(".video-item-title"));
            if !detail && title.is_empty() {
                return Some(());
            }
            image = item.select(css!("img[data-src],img[data-original]")).next();
            // Keep one ordinary src if the lazy image only offers unusable URLs.
            fallback_src = item
                .select(css!("img[src]"))
                .find(|img| Some(*img) != image)
                .and_then(|img| img.attr("src"));
            rating = stars(&first(item, css!(".video-item-rating")));
            &["data-src", "data-original", "src"]
        }
        171 => {
            let heading = first(item, css!("h3"));
            fallback = clean(&attr(image, "alt"));
            title = if heading.is_empty()
                && fallback.is_empty()
                && item.select(css!("small")).next().is_some()
            {
                let label = clean(
                    &item
                        .children()
                        .filter_map(|n| n.value().as_text())
                        .map(|t| &**t)
                        .collect::<String>(),
                );
                if pattern!(r"^第\s*[0-9]+\s*集$").is_match(&label) {
                    label
                } else {
                    String::new()
                }
            } else {
                heading
            };
            // Navigation links must not hide loader cards or an explicit empty state.
            if !detail
                && ((title.is_empty() && fallback.is_empty())
                    || !pattern!(r"^/v/[A-Za-z0-9]{16,40}/?(?:[?#]|$)")
                        .is_match(item.attr("href")?))
            {
                return Some(());
            }
            let labels: Vec<_> = item
                .select(css!("span"))
                .map(text)
                .filter(|s| !s.is_empty())
                .collect();
            let timing = labels
                .iter()
                .find(|s| pattern!(r"^(?:[0-9]+(?:小時|小时|時|时))?[0-9]+分[0-9]+秒$").is_match(s))
                .or_else(|| {
                    labels
                        .iter()
                        .find(|s| pattern!(r"^[0-9]+:[0-9]{2}(?::[0-9]{2})?$").is_match(s))
                });
            length = timing.and_then(|s| duration(s));
            let count_label = labels
                .iter()
                .find(|s| s.contains("次觀看") || s.contains("次观看"));
            views = count_label.and_then(|s| count(s));
            date = labels
                .iter()
                .filter(|s| Some(*s) != timing && Some(*s) != count_label)
                .cloned()
                .collect();
            &["src", "data-src"]
        }
        172 => {
            if image.is_none() && item.attr("data-original").is_none() {
                return Some(());
            }
            image = image.or(Some(item));
            title = attr(Some(item), "title");
            fallback = attr(image, "alt");
            length = None;
            quality = 0;
            if let Some(label) = item.select(css!("span b")).last() {
                date.push(text(label))
            }
            &["data-original", "src"]
        }
        173 | 174 => {
            title = first(item, css!("h2,h3,.title"));
            fallback = clean(&attr(image, "alt"));
            &[
                "data-original",
                "data-webp",
                "data-src",
                "data-thumb",
                "src",
            ]
        }
        175 => {
            title = first(item, css!(".card-title"));
            image = item
                .select(css!("img.card-img-top"))
                .next()
                .or_else(|| item.select(css!("img[data-src],img[data-original]")).next())
                .or_else(|| item.select(css!("img[src]")).next());
            date.push(first(item, css!(".video-card__meta time")));
            &["data-src", "data-original", "src"]
        }
        _ => return None,
    };
    let mut links = Vec::new();
    if item.value().name() == "a" && item.attr("href").is_some() {
        links.push(item)
    }
    links.extend(item.select(css!("a[href]")));
    if links.is_empty() {
        return Some(());
    }
    BrowseFields {
        title: &title,
        fallback: &fallback,
        length,
        views,
        rating,
        quality,
        dates: &date,
    }
    .emit(
        out,
        covers
            .iter()
            .filter_map(|k| image?.attr(k))
            .chain(fallback_src),
    )?;
    put_int(out, links.len() as i32);
    for link in links {
        let href = link.attr("href")?;
        let (title, label) = if matches!(kind, 173 | 174) {
            (clean(&attr(Some(link), "title")), text(link))
        } else {
            (String::new(), String::new())
        };
        if out.len() + 12 + href.len() + title.len() + label.len() > MAX_BYTES {
            return None;
        }
        put_text(out, href);
        put_text(out, &title);
        put_text(out, &label);
    }
    Some(())
}

fn rou_router(root: ElementRef<'_>) -> Option<String> {
    root.select(css!("script:not([src])"))
        .map(|s| s.text().collect::<String>())
        .find(|s| s.contains("_TSR.router"))
}

// The serialized router may be the only source of cards on a public feed.
// Read just its catalogue, using the same frame as server-rendered links.
fn rou_cards(script: &str, out: &mut Vec<u8>) -> Option<bool> {
    let mut seen = HashSet::new();
    super::catalog::rou_catalog(script, |fields| {
        let field = |key: &str| -> Option<String> {
            let value = fields.get(key).copied().unwrap_or_default();
            if value.contains('\\') {
                serde_json::from_str(&format!("\"{value}\"")).ok()
            } else {
                Some(value.to_owned())
            }
        };
        let id = field("id")?;
        if !pattern!(r"^[a-zA-Z0-9]{16,40}$").is_match(&id) {
            return Some(());
        }
        let title = clean(&field("nameZh")?);
        let fallback = clean(&field("name")?);
        if (title.is_empty() && fallback.is_empty()) || !seen.insert(id.clone()) {
            return Some(());
        }
        let cover = field("coverImageUrl")?;
        let length = field("duration")?.parse::<f64>().ok().map(|n| n as i32);
        let views = field("viewCount")?.parse::<i64>().ok();
        // A nonpositive duration or negative count collides with a null sentinel in this frame.
        if length.is_some_and(|d| d <= 0) || views.is_some_and(|v| v < 0) {
            return None;
        }
        BrowseFields {
            title: &title,
            fallback: &fallback,
            length,
            views,
            rating: None,
            quality: 0,
            dates: &[field("createdAt")?],
        }
        .emit(out, std::iter::once(cover.as_str()))?;
        put_int(out, 1);
        put_text(out, &format!("/v/{id}"));
        put_text(out, "");
        put_text(out, "");
        Some(())
    })
}

pub(super) fn menu_preview(root: ElementRef<'_>, out: &mut Vec<u8>) {
    put_text(out, &first(root, css!("h1")));
    for selector in [
        css!(r#"meta[property="og:image" i]"#),
        css!(r#"meta[name="twitter:image" i]"#),
    ] {
        put_text(out, &attr(root.select(selector).next(), "content"));
    }
}

fn menu_empty(root: ElementRef<'_>) -> bool {
    root.select(css!(".page-content p,.page-content .alert,.page-content .no-results,.page-content h1,.page-content h2,.page-content h3"))
        .any(|node| pattern!(r"(?i)沒有找到|没有找到|找不到|暫無|暂无|无结果|無結果|no results|nothing found|not found").is_match(&text(node)))
}

pub(super) fn empty_page(root: ElementRef<'_>, menu: bool, out: &mut Vec<u8>) -> Option<()> {
    let empty = if menu {
        menu_empty(root)
    } else {
        pattern!(r"(?i)沒有找到|没有找到|找不到|暫無|暂无|no results|nothing found|nothing matched|no videos|there is no data in this list")
            .is_match(&text(root))
    };
    put_int(out, empty.into());
    if empty {
        let nav = if menu {
            css!("ul.pagination a.page-link[href]")
        } else {
            css!("a[href]")
        };
        emit_strings(out, root.select(nav).filter_map(|a| a.attr("href")))?;
    }
    Some(())
}

pub(super) fn mx_verification(root: ElementRef<'_>) -> bool {
    first(root, css!("title")).contains("系统安全验证")
}

pub(super) fn browse(kind: i32, html: &str) -> Option<Vec<u8>> {
    // Even an explicitly empty listing has a pagination header.
    browse_page(kind, html).or_else(|| matches!(kind, 171 | 174 | 175).then(Vec::new))
}

fn browse_page(kind: i32, html: &str) -> Option<Vec<u8>> {
    // MX category cards can have a placeholder such as "暂无". Only a
    // search may treat these words as an explicit empty-results notice.
    let mx_search = kind == 136;
    let kind = if mx_search { 172 } else { kind };
    let doc = dom::document(html)?;
    let root = doc.root_element();
    // Providers 172–175 resolve raw links against the first base from op 429.
    if kind < 172 && root.select(css!("base[href]")).next().is_some() {
        return None;
    }
    if kind == 172 && mx_verification(root) {
        return None;
    }
    // A search may show a recommendation shelf beneath its "no results" notice.
    let empty_search = mx_search
        && pattern!(r"(?i)沒有找到|没有找到|找不到|暫無|暂无|无结果|無結果|no results|nothing found|not found")
            .is_match(&text(root));
    let router = (kind == 171).then(|| rou_router(root)).flatten();
    let mut out = Vec::new();
    let pages = match kind {
        170 => root
            .select(css!("ul.pagination a.page-link,nav.hh-pager a.hh-pg"))
            .filter_map(|link| {
                super::pages::change_page(
                    link.attr("onclick").unwrap_or_default(),
                    link.attr("href").unwrap_or_default(),
                )
            })
            .max(),
        171 => router.as_deref().and_then(|script| {
            pattern!(r"\btotalPage:\s*([0-9]+)").captures(script)?[1]
                .parse()
                .ok()
        }),
        _ => None,
    };
    put_int(&mut out, pages.unwrap_or(-1));
    let nav = match kind {
        170 => css!("ul.pagination a.page-link[href],nav.hh-pager a.hh-pg[href]"),
        171 => css!(r#"a[href*="page=" i]"#),
        175 => css!("ul.pagination a.page-link[href]"),
        _ => css!("a[href]"),
    };
    emit_strings(
        &mut out,
        root.select(nav).filter_map(|link| link.attr("href")),
    )?;
    if empty_search {
        return Some(out);
    }
    let header = out.len();
    browse_cards(kind, root, html.len(), false, &mut out)?;
    if let Some(script) =
        router.filter(|s| out.len() == header && super::catalog::rou_list_start(s).is_some())
    {
        if rou_cards(&script, &mut out)? {
            return Some(out);
        }
    }
    (out.len() > header || (kind == 175 && menu_empty(root)) || empty_listing(kind, root, html))
        .then_some(out)
}

fn browse_cards(
    kind: i32,
    root: ElementRef<'_>,
    page_size: usize,
    detail: bool,
    out: &mut Vec<u8>,
) -> Option<()> {
    let scopes = match kind {
        172 => vec![root
            .select(css!(".stui-vodlist,.myui-vodlist,.vodlist,main,#content"))
            .next()
            .unwrap_or(root)],
        174 => {
            let mut lists: Vec<_> = root.select(css!(".list-videos")).collect();
            if lists.is_empty() {
                lists.push(root)
            }
            lists
        }
        _ => vec![root],
    };
    let selector = match kind {
        170 => css!(".video-item > a[href]"),
        171 => css!(r#"a[href^="/v/" i]"#),
        172 => css!("a[href]"),
        173 => css!(".grid1,article,.inside-article"),
        174 => css!(
            r#".list-videos .item,.list-videos .video,.thumb-holder,.video-item,a[href*="/videos/" i]"#
        ),
        175 => css!(".video-list-item .card"),
        _ => return None,
    };
    let mut scanned = 0;
    for scope in scopes {
        for item in scope.select(selector) {
            if kind == 174
                && item.value().name() == "a"
                && item.select(css!("img")).next().is_none()
            {
                continue;
            }
            scanned += item.descendants().count();
            if scanned > page_size {
                return None;
            }
            if detail && matches!(kind, 173 | 174) && item.select(css!("h1")).next().is_some() {
                continue;
            }
            browse_card(kind, item, detail, out)?;
        }
    }
    Some(())
}

pub(super) fn mx_series(html: &str) -> Option<Vec<u8>> {
    let doc = dom::document(html)?;
    let root = doc.root_element();
    let title = first(root, css!("h1"));
    if title.is_empty() || mx_verification(root) {
        return None;
    }
    let image = root.select(css!("img[data-original]")).next();
    let cover = ["data-original", "src"]
        .into_iter()
        .filter_map(|k| image?.attr(k))
        .find(|s| !s.trim().is_empty())
        .unwrap_or_default();
    let description = first(root, css!("p.desc"));
    let mut out = Vec::new();
    put_text(&mut out, &title);
    put_text(&mut out, &cover.replace("//upload/", "/upload/"));
    put_text(
        &mut out,
        description.strip_prefix("简介：").unwrap_or(&description),
    );
    for (selector, playlist) in [
        (css!(r##"a[href^="#playlist" i]"##), true),
        (css!(r#"a[href*="/play/" i]"#), false),
    ] {
        let pos = out.len();
        put_int(&mut out, 0);
        let mut total = 0_i32;
        for link in root.select(selector) {
            let href = link.attr("href")?;
            let (key, label) = if playlist {
                let key = href.get("#playlist".len()..)?;
                let own = link
                    .children()
                    .filter_map(|node| node.value().as_text().map(|v| v.text.as_ref()))
                    .collect::<String>();
                (key, clean(&own))
            } else {
                (href, text(link))
            };
            if out.len() + 8 + key.len() + label.len() > MAX_BYTES {
                return None;
            }
            put_text(&mut out, key);
            put_text(&mut out, &label);
            total += 1;
        }
        out[pos..pos + 4].copy_from_slice(&total.to_be_bytes());
    }
    // Only pages with a base need a trailer. The host knows the final response URL.
    if let Some(base) = root.select(css!("base[href]")).next() {
        put_text(&mut out, base.attr("href")?);
    }
    Some(out)
}

fn schema_scripts(root: ElementRef<'_>) -> impl Iterator<Item = String> + '_ {
    root.select(css!(r#"script[type="application/ld+json" i]"#))
        .map(|script| script.text().collect())
}

fn emit_optional_schema(root: ElementRef<'_>, out: &mut Vec<u8>) {
    let schema = super::metadata::first_valid_video(schema_scripts(root));
    put_int(out, i32::from(schema.is_some()));
    if let Some(schema) = schema {
        out.extend(schema);
    }
}

fn emit_schema(root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    for data in schema_scripts(root) {
        if data.trim().is_empty() {
            continue;
        }
        let schema = super::metadata::parse(data.trim().as_bytes())?;
        if !schema.is_empty() {
            put_int(out, 1);
            out.extend(schema);
            return Some(());
        }
    }
    put_int(out, 0);
    Some(())
}

// Only public presentation fields are returned. Player selection, redirect and
// media-host checks stay in the site adapter, including the metadata-only case.
pub(super) fn detail(kind: i32, html: &str) -> Option<Vec<u8>> {
    let doc = dom::document(html)?;
    let root = doc.root_element();
    if !matches!(kind, 182..=184 | 199) && root.select(css!("base[href]")).next().is_some() {
        return None;
    }
    let mut out = Vec::new();
    let router = (kind == 137).then(|| rou_router(root)).flatten();
    let kind = match kind {
        137 => {
            super::catalog::rou_metadata(&mut out, router.as_deref().unwrap_or_default())?;
            187
        }
        197 => {
            public_page::iframe(root, &mut out)?;
            181
        }
        199 => {
            public_page::menu(root, &mut out)?;
            184
        }
        _ => kind,
    };
    if matches!(kind, 182..=184) {
        emit_optional_schema(root, &mut out);
    } else {
        emit_schema(root, &mut out)?;
    }
    let property = |sel: &Selector| attr(root.select(sel).next(), "content");
    let cover = property(css!(r#"meta[property="og:image" i]"#));
    let description = property(css!(r#"meta[property="og:description" i]"#));
    let provider = match kind {
        181 => {
            let title = clean(&property(css!(r#"meta[property="og:title" i]"#)));
            let mut heading = first(root, css!("h1.hh-watch__title"));
            if heading.is_empty() {
                heading = first(root, css!("title"));
            }
            put_text(&mut out, &title);
            put_text(&mut out, &heading);
            put_text(&mut out, &clean(&description));
            emit_strings(&mut out, std::iter::once(cover.as_str()))?;
            let mut seen = HashSet::new();
            let tags: Vec<_> = root
                .select(css!(r#"meta[property="video:tag" i][content]"#))
                .filter_map(|e| e.attr("content"))
                .map(clean)
                .filter(|s| !s.is_empty() && seen.insert(s.clone()))
                .collect();
            emit_strings(&mut out, tags.iter().map(String::as_str))?;
            170
        }
        182 | 183 => {
            put_text(&mut out, &first(root, css!("h1")));
            put_text(&mut out, "");
            put_text(&mut out, "");
            let poster = attr(root.select(css!("video[poster]")).next(), "poster");
            let still = attr(
                root.select(css!(".large-screenimg img,.entry-content img"))
                    .next(),
                "src",
            );
            emit_strings(
                &mut out,
                [cover.as_str(), poster.as_str(), still.as_str()].into_iter(),
            )?;
            put_int(&mut out, 0);
            if kind == 182 {
                173
            } else {
                174
            }
        }
        184 => {
            put_text(&mut out, &first(root, css!("h1")));
            put_text(&mut out, &first(root, css!("h1.display-5")));
            put_text(&mut out, &clean(&description));
            let twitter = property(css!(r#"meta[name="twitter:image" i]"#));
            emit_strings(&mut out, [cover.as_str(), twitter.as_str()].into_iter())?;
            put_int(&mut out, 0);
            175
        }
        187 => {
            let mut title = first(root, css!("h1"));
            if title.is_empty() {
                title = clean(&property(css!(r#"meta[property="og:title" i]"#)));
            }
            put_text(&mut out, &title);
            put_text(&mut out, "");
            put_text(&mut out, &clean(&description));
            emit_strings(&mut out, std::iter::once(cover.as_str()))?;
            put_int(&mut out, 0);
            put_text(
                &mut out,
                &property(css!(r#"meta[property="og:video:duration" i]"#)),
            );
            let mut date = property(css!(
                r#"meta[property="video:release_date" i],meta[property="article:published_time" i]"#
            ));
            if date.trim().is_empty() {
                date = attr(root.select(css!("time[datetime]")).next(), "datetime");
            }
            put_text(&mut out, &date);
            let mut scans = 0;
            let offset = out.len();
            put_int(&mut out, 0);
            let mut found = 0;
            for node in root.select(css!("span,time")) {
                scans += node.descendants().count();
                if scans > html.len() {
                    return None;
                }
                if node.ancestors().filter_map(ElementRef::wrap).any(|parent| {
                    parent.value().name() == "a"
                        && parent.attr("href").is_some_and(|s| s.starts_with("/v/"))
                }) {
                    continue;
                }
                let label = text(node);
                if label.is_empty() {
                    continue;
                }
                if out.len() + 4 + label.len() > MAX_BYTES {
                    return None;
                }
                put_text(&mut out, &label);
                found += 1_i32;
            }
            out[offset..offset + 4].copy_from_slice(&found.to_be_bytes());
            anchors(
                root,
                css!(r#"a[href*="series?tag=" i],a[href*="/v?tag=" i]"#),
                None,
                &mut out,
            )?;
            anchors(
                root,
                css!(r#"a[href^="/s/" i],a[href*="rou.video/s/" i]"#),
                None,
                &mut out,
            )?;
            171
        }
        _ => return None,
    };
    let header = out.len();
    browse_cards(provider, root, html.len(), true, &mut out)?;
    if let Some(script) =
        router.filter(|s| out.len() == header && super::catalog::rou_list_start(s).is_some())
    {
        rou_cards(&script, &mut out)?;
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::wire::Reader;

    #[test]
    fn hanime_empty_search_keeps_header_but_never_masks_damaged_cards() {
        let html = "<script src='/cdn-cgi/challenge-platform/scripts/jsd/main.js'></script>
            <form action='/search'><input name=query></form><h1>Search</h1>沒有找到相關影片
            <ul class=pagination><li><a href='?page=4'>4</a></li></ul>";
        let bytes = parse(150, html).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(
            (r.int(), r.int(), r.text()),
            (Some(-1), Some(4), Some("Search"))
        );
        r.finish().unwrap();
        let assert_empty = |body: &str| {
            let bytes = parse(150, body).unwrap();
            let mut r = Reader(&bytes);
            assert_eq!((r.int(), r.int(), r.text()), (Some(-1), Some(-1), Some("")));
            r.finish().unwrap();
        };
        assert_empty("<p>No results</p>");
        assert_empty("<script>No results</script>");
        assert_empty(&format!("Just a moment{html}"));
        for href in ["", "href=''", "href='/watch?v=x'", "href='/watch?v=1'"] {
            let broken = format!(
                "{html}<div class=video-item-container><a class=video-link {href}></a></div>"
            );
            assert_empty(&broken);
        }
    }

    #[test]
    fn missav_empty_search_and_recombee_keep_listing_header() {
        for marker in [
            "<p>沒有找到影片</p>",
            "<p>NO RESULTS</p>",
            "<script>window.searchQuery = 'a'</script>",
            "<script>videoSearchRecommend()</script>",
            r##"<div class="thumbnail group"><a href="#"><img alt="Loading"></a></div>
                <template><div class="thumbnail group"><a :href="item.id"></a></div></template>
                <script>new recombee.SearchItems()</script>"##,
        ] {
            let html = format!("<h1>Search</h1>{marker}<a href='?page=4'>Next</a>");
            let bytes = parse(151, &html).unwrap();
            let mut frame = Reader(&bytes);
            assert_eq!((frame.int(), frame.int()), (Some(-1), Some(4)));
            assert_eq!(frame.text(), Some("Search"));
            assert!(frame.finish().is_some());
        }
        assert!(parse(151, "<div class='thumbnail group'><a href='#'></a></div>").is_none());
        assert!(parse(151, "<h1>Broken</h1><script>No results</script>").is_none());
    }

    #[test]
    fn pornhub_empty_results_exclude_recommendations() {
        for marker in [
            "<div class='noVideos'></div>",
            "<div class='no-videos'></div>",
            "<div class='no-results'></div>",
            "<div class='noResults'></div>",
            "<p>Didn't match any videos</p>",
            "<p>没有符合</p>",
        ] {
            let html = format!(
                r#"<h1>Search</h1><div id="videoSearchResult"></div>
                <div class="recommendations"><li class="pcVideoListItem" data-video-vkey="phrec00001">
                <a href="?viewkey=phrec00001">Recommended</a></li></div>
                {marker}<li class="page_number"><a href="/">5</a></li>"#
            );
            let bytes = parse(153, &html).unwrap();
            let mut frame = Reader(&bytes);
            assert_eq!((frame.int(), frame.int()), (Some(-1), Some(5)));
            assert_eq!(frame.text(), Some("Search"));
            assert!(frame.finish().is_some());
        }
        assert!(parse(
            153,
            "<div id='videoSearchResult'></div><script>No results</script>"
        )
        .is_none());
    }

    #[test]
    fn missav_broken_schema_preserves_html_metadata_and_relations() {
        let html = r#"<h1>Title</h1><meta property="og:image" content="/cover">
            <meta property="og:video:duration" content="PT1M5S">
            <meta property="og:description" content="About"><time>2026-01-01</time>
            <a href="/actresses/person">Name</a><a href="/tags/tag">Tag</a>"#;
        let broken = format!(r#"<script type="application/ld+json">{{bad</script>{html}"#);
        assert_eq!(
            missav_detail(&broken).unwrap(),
            missav_detail(html).unwrap()
        );
    }

    #[test]
    fn r34v_empty_results_keep_heading_and_pager() {
        for marker in [
            "<div class='thumbs'></div>",
            "<div class='empty-content'></div>",
            "No videos found",
            "NOTHING FOUND",
            "暂无",
        ] {
            let html =
                format!("<h1>Search</h1>{marker}<button class='page-of'>Page 2 of 3</button>");
            let bytes = parse(152, &html).unwrap();
            let mut frame = Reader(&bytes);
            assert_eq!((frame.int(), frame.int()), (Some(2), Some(3)));
            assert_eq!(frame.text(), Some("Search"));
            assert!(frame.finish().is_some());
        }
        assert!(parse(152, "<h1>Broken</h1><script>No results</script>").is_none());
        assert!(parse(152, "<p>無結果</p>").is_none());
    }

    #[test]
    fn hohoj_keeps_lazy_thumbnail_candidates_before_the_placeholder() {
        let html = r#"<div class="video-item"><a href="/video?id=42">
            <img src="/icon.png"><img src="data:image/gif,x" data-src="//cdn-1.ggjav.com/a.webp" data-original="/b.jpg">
            <img src="/unrelated.jpg">
            <span class="video-item-title">Clip</span></a></div>"#;
        let bytes = browse(170, html).unwrap();
        let mut frame = Reader(&bytes);
        frame.int().unwrap();
        frame.strings().unwrap();
        assert_eq!(frame.text(), Some("Clip"));
        frame.text().unwrap();
        frame.int().unwrap();
        frame.long().unwrap();
        frame.int().unwrap();
        frame.int().unwrap();
        frame.strings().unwrap();
        assert_eq!(
            frame.strings(),
            Some(vec![
                "//cdn-1.ggjav.com/a.webp",
                "/b.jpg",
                "data:image/gif,x",
                "/icon.png"
            ])
        );
    }

    #[test]
    fn hohoj_empty_results_require_no_video_items() {
        for marker in [
            "<div class='video-list'></div>",
            "找不到相關影片",
            "No Results",
            "無結果",
        ] {
            let html = format!(
                "{marker}<ul class='pagination'><li><a class='page-link' href='javascript:changePage(3)'>3</a></li></ul>"
            );
            let bytes = browse(170, &html).unwrap();
            let mut frame = Reader(&bytes);
            assert_eq!(frame.int(), Some(3));
            assert_eq!(frame.strings(), Some(vec!["javascript:changePage(3)"]));
            assert!(frame.finish().is_some());
        }
        assert!(browse(
            170,
            "<div class='video-item'><a href='/video?id=1'>No results</a></div>"
        )
        .is_none());
        assert!(browse(170, "<p>Broken</p>").is_none());
        assert!(browse(170, "<base href='/other'>找不到").is_none());
    }

    #[test]
    fn rou_navigation_does_not_mask_empty_results_or_loader_cards() {
        let nav = "<a href='/v/aaaaaaaaaaaaaaaa1111'>nav</a><a href='?page=2'>2</a>";
        for marker in ["沒有找到相關影片", "没有结果", "暂无影片", "NO RESULTS"] {
            let bytes = browse(171, &format!("{nav}<p>{marker}</p>")).unwrap();
            let mut frame = Reader(&bytes);
            assert_eq!(frame.int(), Some(-1));
            assert_eq!(frame.strings(), Some(vec!["?page=2"]));
            assert!(frame.finish().is_some());
        }
        assert_eq!(browse(171, nav), Some(vec![]));
        assert_eq!(browse(171, "<p>暂无简介</p>"), Some(vec![]));
        assert_eq!(browse(171, "<base href='/other'>No results"), Some(vec![]));
        let loader = r#"<script>$_TSR.router=(videos:$R[2]=[$R[3]={id:"abcdefghijklmnop",name:"Clip"}])</script>"#;
        let bytes = browse(171, &format!("{nav}{loader}")).unwrap();
        let mut frame = Reader(&bytes);
        assert_eq!(frame.int(), Some(-1));
        assert_eq!(frame.strings(), Some(vec!["?page=2"]));
        assert_eq!((frame.text(), frame.text()), (Some(""), Some("Clip")));
    }

    #[test]
    fn router_detail_extracts_selected_record_and_related_without_anchors() {
        let html = r#"<script>_TSR.router = {video:$R[1]={id:"1234567890abcdef",name:"Selected",duration:125},
                relatedVideos:$R[2]=[$R[3]={id:"abcdefghijklmnop",name:"Related"}]}</script>"#;
        let bytes = detail(137, html).unwrap();
        let mut r = Reader(&bytes);
        let record = (0..r.count().unwrap())
            .map(|_| (r.text().unwrap(), r.text().unwrap()))
            .collect::<std::collections::BTreeMap<_, _>>();
        assert_eq!(record["name"], "Selected");
        assert_eq!(record["duration"], "125");
        assert_eq!(r.int(), Some(0));
        assert_eq!(
            (r.text(), r.text(), r.text()),
            (Some(""), Some(""), Some(""))
        );
        assert_eq!(r.strings(), Some(vec![""]));
        assert_eq!(r.strings(), Some(vec![]));
        assert_eq!((r.text(), r.text()), (Some(""), Some("")));
        for _ in 0..3 {
            assert_eq!(r.int(), Some(0));
        }
        assert_eq!((r.text(), r.text()), (Some(""), Some("Related")));
        assert!(detail(137, &html.replace("}]}", "]")).is_none());
    }
    #[test]
    fn archive_details_drop_self_article_and_include_only_related_cards() {
        let html = r#"<article class="video-item"><h1>Selected</h1><a href="/self">Self</a></article>
            <article class="video-item"><h2>Related</h2><a href="/other">Other</a></article>"#;
        for kind in [182, 183] {
            let bytes = detail(kind, html).unwrap();
            let mut r = Reader(&bytes);
            assert_eq!(r.int(), Some(0));
            assert_eq!(r.text(), Some("Selected"));
            assert_eq!(r.text(), Some(""));
            assert_eq!(r.text(), Some(""));
            assert_eq!(r.strings().unwrap().len(), 3);
            assert!(r.strings().unwrap().is_empty());
            assert_eq!(r.text(), Some("Related"));
            assert_eq!(
                detail(kind, &format!("<base href='/other'>{html}")).unwrap(),
                bytes
            );
        }
    }

    #[test]
    fn detail_fields_follow_site_specific_priorities() {
        let html = r#"<title>Browser</title><h1 class="display-5">Title</h1>
            <meta property="og:title" content="Original"><meta property="og:description" content="Summary">
            <meta property="video:tag" content=" One "><meta property="video:tag" content="One">
            <meta name="twitter:image" content="/image.jpg">"#;
        let bytes = detail(181, html).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("Original"));
        assert_eq!(r.text(), Some("Browser"));
        assert_eq!(r.text(), Some("Summary"));
        assert_eq!(r.strings().unwrap(), [""]);
        assert_eq!(r.strings().unwrap(), ["One"]);
        assert!(r.finish().is_some());
        let bytes = detail(184, html).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("Title"));
        assert_eq!(r.text(), Some("Title"));
        assert_eq!(r.text(), Some("Summary"));
        assert_eq!(r.strings().unwrap(), ["", "/image.jpg"]);
    }

    #[test]
    fn rou_detail_keeps_related_durations_out_of_main_stats() {
        let bytes = detail(
            187,
            r#"<h1>Title</h1><span>1:05</span><a href="/v/1234"><span>2:05</span></a>
            <a href="/s/story">Story</a><a href="/v?tag=one">Category</a>"#,
        )
        .unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("Title"));
        for _ in 0..2 {
            r.text().unwrap();
        }
        r.strings().unwrap();
        r.strings().unwrap();
        r.text().unwrap();
        r.text().unwrap();
        assert_eq!(r.strings().unwrap(), ["1:05"]);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("/v?tag=one"));
        assert_eq!(r.text(), Some("Category"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("/s/story"));
        assert_eq!(r.text(), Some("Story"));
    }

    #[test]
    fn mx_series_keeps_first_base_and_mixed_case_playlist_labels() {
        let bytes = mx_series(
            r##"<base href="/anime/"><base href="https://other.invalid/">
            <h1>Show</h1><a href="#PLAYlist2">HD<span>12</span></a>
            <a href="AB/play/2/1.html">One</a>"##,
        )
        .unwrap();
        let mut r = Reader(&bytes);
        for field in ["Show", "", ""] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("2"));
        assert_eq!(r.text(), Some("HD"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("AB/play/2/1.html"));
        assert_eq!(r.text(), Some("One"));
        assert_eq!(r.text(), Some("/anime/"));
        r.finish().unwrap();
    }

    #[test]
    fn series_links_keep_own_text_and_untrusted_urls_for_host_checks() {
        let bytes = mx_series(
            r##"<h1>Name</h1><p class="desc">简介：Intro</p>
            <a href="#playlist2">HD<span>4</span></a><a href="/play/1">One</a>"##,
        )
        .unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some("Name"));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.text(), Some("Intro"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("2"));
        assert_eq!(r.text(), Some("HD"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("/play/1"));
        assert_eq!(r.text(), Some("One"));
        assert!(r.finish().is_some());
        assert!(mx_series("<title>系统安全验证</title><h1>Name</h1>").is_none());
    }
    #[test]
    fn detail_keeps_safe_relation_labels_and_related_cards() {
        let html = r#"<h1>Example</h1><video class="player" data-poster="/cover"></video>
        <meta property="og:video:duration" content="PT1M5S"><meta property="og:description" content=" About ">
        <time datetime="2026-04-05"></time><a href="/actresses/ranking">ignored</a>
        <a href="/actresses/person?q=1">name</a><a href="/genres/a/b">skip</a>
        <a href="/tags/t/">tag</a><a href="/makers/m">maker</a>
        <div class="thumbnail group"><a href="/w"></a><img alt="work"></div>"#;
        let data = missav_detail(html).unwrap();
        let mut r = Reader(&data);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("Example"));
        assert_eq!(r.text(), Some("/cover"));
        assert_eq!(r.int(), Some(65));
        assert_eq!(r.text(), Some("About"));
        assert_eq!(r.strings(), Some(vec!["2026-04-05"]));
        for fields in [
            vec!["person", "name"],
            vec![],
            vec!["t", "tag"],
            vec!["/makers/m", "maker"],
        ] {
            assert_eq!(r.count(), Some(fields.len() / 2));
            for field in fields {
                assert_eq!(r.text(), Some(field));
            }
        }
        assert_eq!(r.text(), Some("/w"));
        assert_eq!(r.text(), Some("work"));
    }

    #[test]
    fn javmenu_empty_requires_scoped_notice_and_keeps_only_pagination() {
        let html = "<base href='/zh/'><main class='page-content'><p>No results</p></main>
            <a href='/noise'>Other</a><ul class='pagination'><li><a class='page-link' href='?page=3'>3</a></li></ul>";
        let bytes = browse(175, html).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(-1));
        assert_eq!(r.strings(), Some(vec!["?page=3"]));
        r.finish().unwrap();
        assert_eq!(browse(175, "<p>No results</p>"), Some(vec![]));
        let changed = "<main class='page-content'><p>Changed</p></main>";
        for kind in [171, 174, 175] {
            assert_eq!(browse(kind, changed), Some(vec![]));
        }
        assert_eq!(browse(173, changed), None);
    }

    #[test]
    fn javmenu_base_preserves_relative_fields_and_skips_bad_optional_schema() {
        let html = "<base href='/zh/'><script type='application/ld+json'>{bad}</script>
            <meta property='og:image' content='cover.jpg'><h1>Clip</h1>
            <main class='page-content'><div class='card'><a href='actor/A'><h4>Name</h4></a></div></main>";
        let bytes = detail(184, html).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("Clip"));
        assert_eq!((r.text(), r.text()), (Some(""), Some("")));
        assert_eq!(r.strings(), Some(vec!["cover.jpg", ""]));
        assert!(detail(199, html).is_some());
        let directory = public_page::parse(135, html).unwrap();
        let mut r = Reader(&directory);
        assert_eq!((r.text(), r.text()), (Some("actor/A"), Some("Name")));
    }

    #[test]
    fn archive_animation_and_directory_page_frames() {
        let samples = [
            (
                170,
                r#"<div class="video-item"><a href="/video?id=42"><span class="video-item-title">Title</span><span class="duration">00:42</span></a></div><ul class="pagination"><li><a class="page-link" onclick="changePage(9)"></a></li></ul>"#,
            ),
            (
                171,
                r#"<a href="/v/0123456789abcdefghijklmn"><h3>Title</h3><span>00:42</span><span>1.2k 次觀看</span></a>"#,
            ),
            (
                172,
                r#"<main><a href="/anime/123.html" data-original="poster" title="Title"></a></main>"#,
            ),
            (
                173,
                r#"<article><h2>Title</h2><a href="/23/"></a><meta itemprop="duration" content="PT42S"></article>"#,
            ),
            (
                174,
                r#"<div class="list-videos"><div class="item"><h3>Title</h3><a href="/videos/3/"></a><span class="duration">00:42</span></div></div>"#,
            ),
            (
                175,
                r#"<div class="video-list-item"><div class="card"><a href="/ABC-123"></a><div class="card-title">Title</div><span class="time">00:42</span></div></div>"#,
            ),
        ];
        for (op, html) in samples {
            let bytes = browse(op, html).unwrap();
            let mut frame = Reader(&bytes);
            assert_eq!(frame.int(), Some(if op == 170 { 9 } else { -1 }));
            frame.strings().unwrap();
            assert_eq!(frame.text(), Some("Title"));
            assert_eq!(frame.text(), Some(""));
            assert_eq!(frame.int(), Some(if op == 172 { 0 } else { 42 }));
            assert_eq!(frame.long(), Some(if op == 171 { 1200 } else { -1 }));
            let based = browse(op, &format!("<base href='/changed/'>{html}"));
            if op < 172 {
                assert_eq!(based, (op == 171).then(Vec::new));
            } else {
                assert_eq!(based.as_ref(), Some(&bytes));
            }
            if op == 172 {
                let category = format!("<p>暂无简介</p>{html}");
                assert_eq!(browse(172, &category).unwrap(), bytes);
                let empty = browse(136, &format!("<p>No results</p>{html}")).unwrap();
                let mut result = Reader(&empty);
                assert_eq!(result.int(), Some(-1));
                assert_eq!(result.strings(), Some(vec!["/anime/123.html"]));
                assert!(result.finish().is_some());
                assert!(browse(136, "<p>Broken listing</p>").is_none());
                assert!(browse(136, "<title>系统安全验证</title>").is_none());
            } else if (173..=174).contains(&op) {
                // Category pages retain cards. Only searches consult the empty notice.
                assert_eq!(
                    browse(op, &format!("<p>No results</p>{html}")).unwrap(),
                    bytes
                );
            }
        }
    }

    #[test]
    fn rou_loader_without_anchors_preserves_ids_dates_and_quoted_brackets() {
        let item = r#"$R[3]={id:"abcdefghij1234567890",name:"Trip ] } \"spring\"",tags:$R[4]=["a"],duration:81.39,viewCount:42,createdAt:"2025-04-15",coverImageUrl:"\/cover.jpg"}"#;
        let page = |list: &str| {
            format!("<script>$_TSR.router=(latestVideos:$R[2]=[{list}],totalPage:19)</script>")
        };
        let bytes = browse(171, &page(&format!("{item},{item}"))).unwrap();
        let mut result = Reader(&bytes);
        assert_eq!(result.int(), Some(19));
        assert_eq!(result.count(), Some(0));
        assert_eq!(result.text(), Some(""));
        assert_eq!(result.text(), Some("Trip ] } \"spring\""));
        assert_eq!(result.int(), Some(81));
        assert_eq!(result.long(), Some(42));
        assert_eq!(result.int(), Some((-1.0_f32).to_bits() as i32));
        assert_eq!(result.int(), Some(0));
        assert_eq!(result.strings(), Some(vec!["2025-04-15"]));
        assert_eq!(result.strings(), Some(vec!["/cover.jpg"]));
        assert_eq!(result.count(), Some(1));
        assert_eq!(result.text(), Some("/v/abcdefghij1234567890"));
        assert_eq!((result.text(), result.text()), (Some(""), Some("")));
        assert!(result.finish().is_some());
        assert_eq!(browse(171, &page("")).unwrap().len(), 8);
        assert_eq!(browse(171, &page("broken")), Some(vec![]));
        assert_eq!(
            browse(
                171,
                &page(&item.replace("abcdefghij1234567890", "../invalid"))
            ),
            Some(vec![])
        );
    }

    #[test]
    fn prefixed_missav_badge_is_not_the_duration() {
        let html = r#"<div class="missav_media-thumbnail missav_media-group">
            <a href="/demo-1"><img alt="fallback" data-src="/one"></a>
            <span class="missav_media-absolute missav_media-bg-red-800">HD</span>
            <span class="missav_media-absolute">1:02:03</span>
            <div class="missav_media-truncate"><a href="/demo-1">Title</a></div></div>"#;
        let data = parse(151, html).unwrap();
        let mut r = Reader(&data);
        assert_eq!((r.int(), r.int(), r.text()), (Some(-1), Some(-1), Some("")));
        assert_eq!(
            (r.text(), r.text(), r.text()),
            (Some("/demo-1"), Some("Title"), Some("/one"))
        );
        for _ in 0..4 {
            assert_eq!(r.text(), Some(""));
        }
        assert_eq!(
            (r.text(), r.text(), r.int()),
            (Some("HD"), Some(""), Some(3723))
        );
    }

    #[test]
    fn public_cards_and_navigation() {
        let rows = [
            (
                150,
                r#"<h1>List</h1><div class="video-item-container"><a class="video-link" href="/watch?v=12"></a><div class="title">A &amp; B</div><img src="data:tmp" data-src="cover"></div><ul class="pagination"><a href="?page=3"></a></ul>"#,
                "12",
                "A & B",
                "cover",
                3,
            ),
            (
                150,
                r#"<div class="home-rows-videos-wrapper"><a href="/watch?v=42"><img src="/art"><div class="home-rows-videos-title">Series</div></a></div>"#,
                "42",
                "Series",
                "/art",
                -1,
            ),
            (
                153,
                r#"<ul id="playListSection" class="playlistRedesign__list"><li class="playlistRedesign__video"><a href="/view_video.php?viewkey=ph123456"><img src="/art"><span>Episode</span></a></li></ul>"#,
                "ph123456",
                "Episode",
                "/art",
                -1,
            ),
            (
                151,
                r#"<div class="thumbnail group"><a href="/sample"></a><img alt="title" data-src="m.jpg"></div><a href="?page=4"></a>"#,
                "/sample",
                "title",
                "m.jpg",
                4,
            ),
            (
                152,
                r#"<div class="thumbs"><div class="item thumb"><a class="th" href="/video/14/"><img alt="image" src="x"></a></div></div><button class="page-of">Page 2 of 1,200</button>"#,
                "/video/14/",
                "image",
                "x",
                1200,
            ),
            (
                153,
                r#"<div class="pcVideoListItem" data-video-vkey="abc"><a href="?viewkey=abc">Title</a><img data-image="i"></div><li class="page_number"><a href="/">5</a></li>"#,
                "abc",
                "Title",
                "i",
                5,
            ),
            (
                153,
                r#"<div data-video-vkey="abcdefgh"><a href="?viewkey=abcdefgh">mobile</a></div>"#,
                "abcdefgh",
                "mobile",
                "",
                -1,
            ),
        ];
        for (kind, html, key, title, image, last) in rows {
            let output = parse(kind, html).unwrap();
            let mut r = Reader(&output);
            assert_eq!(r.int(), Some(if kind == 152 { 2 } else { -1 }));
            assert_eq!(r.int(), Some(last));
            r.text().unwrap();
            assert_eq!(r.text(), Some(key));
            assert_eq!(r.text(), Some(title));
            assert_eq!(r.text(), Some(image));
            assert_eq!(
                parse(kind, "<html>empty page</html>").is_some(),
                kind == 150
            );
        }
    }
}
