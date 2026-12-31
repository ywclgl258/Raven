//! Detail pages share the listing card decoder, structured metadata and public
//! interaction fields. Host validation is applied to every outgoing link.
use super::*;
use crate::dom::balanced;

#[derive(Default)]
struct Summary {
    title: String,
    image: String,
    description: String,
    duration: Option<i32>,
    views: Option<i64>,
    likes: Option<i64>,
    rating: Option<f32>,
    dates: Vec<String>,
}

impl Summary {
    fn emit(self, out: &mut Vec<u8>) -> Option<()> {
        for field in [&self.title, &self.image, &self.description] {
            put_text(out, field);
        }
        put_int(out, self.duration.unwrap_or_default());
        out.extend_from_slice(&self.views.unwrap_or(-1).to_be_bytes());
        out.extend_from_slice(&self.likes.unwrap_or(-1).to_be_bytes());
        out.extend_from_slice(&self.rating.unwrap_or(-1.0).to_be_bytes());
        emit_strings(out, self.dates.iter().map(String::as_str))
    }
}

fn prop(e: ElementRef<'_>, selector: &Selector) -> String {
    attr(e.select(selector).next(), "content")
}

fn count_prop(e: ElementRef<'_>, selector: &Selector) -> Option<i64> {
    let el = e.select(selector).next()?;
    if let Some(raw) = el.attr("content").filter(|s| !s.trim().is_empty()) {
        count(raw)
    } else {
        count(&text(el))
    }
}

fn prefer(first: String, fallback: impl FnOnce() -> String) -> String {
    if first.trim().is_empty() {
        fallback()
    } else {
        first
    }
}

fn script_url(raw: &str) -> Option<String> {
    // Normalize JavaScript-only escapes before decoding JSON escapes and surrogate pairs.
    let mut quoted = String::with_capacity(raw.len() + 2);
    quoted.push('"');
    let mut chars = raw.chars();
    while let Some(ch) = chars.next() {
        match ch {
            '\\' => match chars.next()? {
                'x' => quoted.push_str("\\u00"),
                c @ ('/' | '\\' | '"' | 'n' | 'r' | 'b' | 'f' | 't' | 'u') => {
                    quoted.push('\\');
                    quoted.push(c);
                }
                c => quoted.push(c),
            },
            '"' => quoted.push_str("\\\""),
            c => quoted.push(c),
        }
    }
    quoted.push('"');
    let decoded: String = serde_json::from_str(&quoted).ok()?;
    let url = decoded.trim();
    (url.starts_with("https://") || url.starts_with("http://")).then(|| url.to_owned())
}

fn hanime_script_source(root: ElementRef<'_>) -> Option<String> {
    let assignment = pattern!(r#"\bsource\s*=\s*(?:"((?:\\.|[^"\\])*)"|'((?:\\.|[^'\\])*)')"#);
    root.select(css!("script")).find_map(|script| {
        let data = script.text().collect::<String>();
        let m = assignment.captures(&data)?;
        script_url(m.get(1).or_else(|| m.get(2))?.as_str())
    })
}

fn hanime_page(root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let player = root.select(css!("video#player")).next();
    let meta = root
        .select(css!("div.video-details-wrapper"))
        .map(text)
        .find(|s| s.contains("觀看次數"))
        .unwrap_or_default();
    let likes = first(
        root,
        css!("#video-like-btn, .video-like-btn, button[data-action=like i]"),
    );
    let caption = root
        .select(css!(r#"div[class^="video-caption-text" i]"#))
        .next();
    let description = caption
        .map(|node| {
            let own = node
                .children()
                .filter_map(|n| n.value().as_text().map(|t| t.text.as_ref()))
                .collect::<String>();
            prefer(clean(&own), || text(node))
        })
        .unwrap_or_default();
    let pct = pattern!(r"\d{1,3}(?:\.\d+)?%");
    Summary {
        title: prefer(first(root, css!("#shareBtn-title")), || {
            first(root, css!("h1"))
        }),
        image: prefer(attr(player, "poster"), || {
            prop(root, css!(r#"meta[property="og:image" i]"#))
        }),
        description,
        duration: duration(prop(root, css!(r#"meta[property="og:video:duration" i]"#)).trim()),
        views: pattern!(r"觀看次數：(\S+)")
            .captures(&meta)
            .and_then(|c| count(&c[1])),
        likes: if likes.contains('%') {
            None
        } else {
            count(&likes)
        },
        rating: pct
            .find(&likes)
            .or_else(|| pct.find(&meta))
            .and_then(|m| stars(m.as_str())),
        dates: pattern!(r"\d{4}-\d{2}-\d{2}")
            .find(&meta)
            .map(|m| m.as_str().to_owned())
            .into_iter()
            .collect(),
    }
    .emit(out)?;
    let mut sources = root
        .select(css!("video source[src], video source[data-src]"))
        .collect::<Vec<_>>();
    if sources.is_empty() {
        sources.extend(root.select(css!("video[src], video[data-src]")));
    }
    fn source_url<'a>(s: ElementRef<'a>) -> &'a str {
        s.attr("src")
            .map(str::trim)
            .filter(|v| !v.is_empty())
            .or_else(|| s.attr("data-src").map(str::trim).filter(|v| !v.is_empty()))
            .unwrap_or_default()
    }
    sources.retain(|s| {
        let url = source_url(*s);
        !url.is_empty() && !pattern!(r"(?i)^(?:blob|data|javascript|file):").is_match(url)
    });
    if sources.is_empty() {
        let url = hanime_script_source(root)?;
        put_int(out, 1);
        put_text(out, &url);
        put_text(out, "");
        put_text(out, "");
    } else {
        put_int(out, sources.len() as i32);
        for source in sources {
            put_text(out, source_url(source));
            for key in ["type", "size"] {
                put_text(out, source.attr(key).unwrap_or_default().trim());
            }
        }
    }
    let mut links = Links::default();
    if let Some(artist) = root.select(css!("#video-artist-name")).next() {
        let name = text(artist);
        if !name.is_empty() {
            let href = attr(Some(artist), "href")
                .replace('[', "%5B")
                .replace(']', "%5D");
            let avatar = attr(
                root.select(css!("img#video-artist-avatar, .video-artist-avatar img"))
                    .next(),
                "src",
            );
            links.push("brand", &name, &name, &href, &avatar)?;
        }
    }
    let trailing = pattern!(
        r"(?:\(\s*(?:\p{Nd}+|\p{Nd}{1,3}(?:[,，]\p{Nd}{3})+)\s*\)|（\s*(?:\p{Nd}+|\p{Nd}{1,3}(?:[,，]\p{Nd}{3})+)\s*）)$"
    );
    let mut seen = HashSet::new();
    for a in root.select(css!("div.single-video-tag > a")) {
        let href = a.attr("href").unwrap_or_default().split('#').next()?;
        let query = href.split_once('?').map_or("", |(_, q)| q);
        let tag = form_urlencoded::parse(query.as_bytes())
            .find(|(key, v)| key == "tags[]" && !v.trim().is_empty())
            .map(|(_, v)| v.trim().to_owned())
            .unwrap_or_else(|| trailing.replace(&text(a), "").trim_end().to_owned());
        if tag.is_empty()
            || tag.eq_ignore_ascii_case("add")
            || tag.eq_ignore_ascii_case("remove")
            || !seen.insert(tag.clone())
        {
            continue;
        }
        let label = tag
            .strip_prefix('#')
            .map(str::trim)
            .filter(|v| !v.is_empty())
            .unwrap_or(&tag);
        links.push("tag", &tag, label, "", "")?;
    }
    seen.clear();
    for a in root.select(css!(r#"a[href*="genre=" i]"#)) {
        let Some(m) = pattern!(r"[?&]genre=([^&#]+)").captures(a.attr("href")?) else {
            continue;
        };
        let slug = clean(
            &form_urlencoded::parse(format!("g={}", &m[1]).as_bytes())
                .next()?
                .1,
        );
        if !slug.is_empty() && seen.insert(slug.clone()) {
            links.push("category", &slug, &prefer(text(a), || slug.clone()), "", "")?;
        }
    }
    links.emit(out);
    Some(())
}

#[derive(Default)]
struct Links {
    count: i32,
    bytes: Vec<u8>,
}
impl Links {
    fn push(&mut self, kind: &str, slug: &str, label: &str, url: &str, avatar: &str) -> Option<()> {
        for field in [kind, slug, label, url, avatar] {
            if self.bytes.len() + 4 + field.len() > MAX_BYTES {
                return None;
            }
            put_text(&mut self.bytes, field);
        }
        self.count += 1;
        Some(())
    }
    fn emit(self, out: &mut Vec<u8>) {
        put_int(out, self.count);
        out.extend(self.bytes);
    }
}

fn r34v_page(root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let clock = pattern!(r"^\d+:\d{2}(:\d{2})?$");
    let spans = root
        .select(css!("span.item_info"))
        .map(text)
        .filter(|s| !s.is_empty())
        .collect::<Vec<_>>();
    let length = spans.iter().find(|s| clock.is_match(s));
    let mut date = prop(root, css!("meta[itemprop=uploadDate i]"));
    if date.trim().is_empty() {
        date = first(root, css!(".vp-date,time"));
    }
    let dates = if date.is_empty() {
        spans
            .iter()
            .filter(|s| !clock.is_match(s))
            .cloned()
            .collect()
    } else {
        vec![date]
    };
    let description = root
        .select(css!(".vp-desc,.js-vp-desc"))
        .next()
        .map(|d| {
            let mut body = String::new();
            for n in d.descendants() {
                if let Some(t) = n.value().as_text() {
                    body.push_str(t);
                } else if n.value().as_element().is_some_and(|e| e.name() == "br") {
                    body.push('\n');
                }
            }
            body.trim().to_owned()
        })
        .unwrap_or_default();
    Summary {
        title: first(root, css!("h1")),
        image: String::new(),
        description,
        duration: length.and_then(|s| duration(s)),
        views: count_prop(
            root,
            css!(".video-views-count, .views-count, meta[itemprop=interactionCount i]"),
        )
        .or_else(|| {
            spans.iter().find_map(|s| {
                pattern!(r"(?i)([\d,]+(?:\.\d+)?\s*[kKmMbB]?)\s*(?:views|次)")
                    .captures(s)
                    .and_then(|c| count(&c[1]))
            })
        }),
        likes: count(&first(
            root,
            css!(".btn_like .count,.likes-count,.fav-count"),
        )),
        rating: stars(&first(
            root,
            css!(".voters,.rating,.video-card-meta__rating"),
        )),
        dates,
    }
    .emit(out)?;
    let canonical = prefer(
        attr(root.select(css!("link[rel=canonical i]")).next(), "href"),
        || prop(root, css!(r#"meta[property="og:url" i]"#)),
    );
    put_text(out, &canonical);
    put_text(out, &prop(root, css!("meta[itemprop=duration i]")));
    let mut variables = Vec::new();
    for script in root.select(css!("script")) {
        let data = script.text().collect::<String>();
        let Some((_, tail)) = data.split_once("flashvars") else {
            continue;
        };
        let Some(object) = balanced(tail, b'{', b'}') else {
            continue;
        };
        variables = super::super::streams::flashvars(object);
        if !variables.is_empty() {
            break;
        }
    }
    if variables.is_empty() {
        return None;
    }
    let mut fields = crate::wire::Reader(&variables);
    let mut pairs = Vec::new();
    while !fields.0.is_empty() {
        pairs.push((fields.text()?, fields.text()?));
    }
    put_int(out, pairs.len() as i32);
    out.extend(variables);
    let downloads = root.select(css!(r#"a[href*="download=true" i]"#));
    put_int(out, downloads.clone().count() as i32);
    for a in downloads {
        let href = a.attr("href")?;
        put_text(out, href);
        let label = pattern!(r"(?i)(\d{3,4})p?\.mp4")
            .captures(href)
            .map(|c| format!("{}p", &c[1]))
            .or_else(|| {
                pattern!(r"(?i)\d{3,4}p")
                    .find(&text(a))
                    .map(|m| m.as_str().to_owned())
            })
            .unwrap_or_else(|| "原画".into());
        put_text(out, &label);
    }
    r34v_links(root, out)
}

fn r34v_links(root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let mut links = Links::default();
    let mut seen = HashSet::new();
    for heading in root.select(css!(".vp-group__title")) {
        let kind = match text(heading).to_lowercase().as_str() {
            "characters" => "character",
            "categories" => "category",
            "channel" | "channels" => "channel",
            "artists" | "artist" => "artist",
            "tags" => "tag",
            _ => continue,
        };
        for group in heading
            .next_siblings()
            .filter_map(ElementRef::wrap)
            .take_while(|n| {
                !n.value()
                    .classes()
                    .any(|s| s.eq_ignore_ascii_case("vp-group__title"))
            })
        {
            for a in group.select(css!("a[href]")).chain(
                [group]
                    .into_iter()
                    .filter(|e| e.value().name() == "a" && e.attr("href").is_some()),
            ) {
                let href = a.attr("href")?;
                let Some(m) =
                    pattern!(r"/(?:characters|categories|models|tags|channels)/([^/?#]+)/?")
                        .captures(href)
                else {
                    continue;
                };
                let slug = m.get(1)?.as_str();
                if (kind == "category" && seen.contains(&("channel", slug)))
                    || !seen.insert((kind, slug))
                {
                    continue;
                }
                links.push(
                    kind,
                    slug,
                    &prefer(text(a), || slug.replace('-', " ")),
                    &href.replace("/characters/", "/tags/"),
                    "",
                )?;
            }
        }
    }
    if links.count == 0 {
        for (kind, sel) in [
            (
                "tag",
                css!(r#"[data-suggest-type=tag i] a[href*="/tags/" i]"#),
            ),
            (
                "category",
                css!(r#"[data-suggest-type=category i] a[href*="/categories/" i]"#),
            ),
            (
                "artist",
                css!(r#"[data-suggest-type=model i] a[href*="/models/" i]"#),
            ),
        ] {
            for a in root.select(sel) {
                let href = a.attr("href")?;
                let slug = href
                    .split(['?', '#'])
                    .next()?
                    .trim_end_matches('/')
                    .rsplit('/')
                    .next()?;
                if !slug.is_empty() && seen.insert((kind, slug)) {
                    links.push(kind, slug, &prefer(text(a), || slug.to_owned()), href, "")?;
                }
            }
        }
    }
    links.emit(out);
    Some(())
}

fn hub_definitions(scripts: &[String]) -> Option<Vec<u8>> {
    let marked = scripts.iter().any(|s| s.contains("mediaDefinitions"));
    let mut definitions = Vec::new();
    let mut loose = Vec::new();
    for script in scripts
        .iter()
        .filter(|s| !marked || s.contains("mediaDefinitions"))
    {
        let mut remaining = script.as_str();
        while let Some((_, tail)) = remaining.split_once("mediaDefinitions") {
            let Some(section) = balanced(tail, b'[', b']') else {
                break;
            };
            let start = remaining.len() - tail.len() + tail.find('[')?;
            loose.push((&remaining[..start], false));
            if let Some(bytes) = super::super::streams::definitions(section.as_bytes()) {
                definitions.extend(bytes);
                if definitions.len() > MAX_BYTES {
                    return None;
                }
            } else {
                loose.push((section, true));
            }
            remaining = &remaining[start + section.len()..];
        }
        loose.push((remaining, false));
    }

    // Keep structured entries first: the frame reader retains the first URL per label.
    let video = pattern!(r#"\bvideoUrl\b["']?\s*:\s*(?:"((?:\\.|[^"\\])+)"|'((?:\\.|[^'\\])+)')"#);
    let format = pattern!(r#"(?i)\bformat\b["']?\s*:\s*["']?(mp4|hls)\b"#);
    let height = pattern!(r#"\bheight\b["']?\s*:\s*["']?(\d+)"#);
    let quality = pattern!(r#"\bquality\b["']?\s*:\s*["']?(\d+)p?"#);
    let mut playlist = None;
    for (object, in_array) in loose
        .into_iter()
        .flat_map(|(s, in_array)| s.split(['{', '}']).map(move |part| (part, in_array)))
    {
        if !object.contains("videoUrl") {
            continue;
        }
        let tier = height
            .captures(object)
            .or_else(|| quality.captures(object))
            .and_then(|c| c[1].parse::<i32>().ok());
        let kind = format.captures(object).map(|c| c[1].to_ascii_lowercase());
        for m in video.captures_iter(object) {
            let Some(url) = script_url(m.get(1).or_else(|| m.get(2))?.as_str()) else {
                continue;
            };
            let hls = url
                .split(['?', '#'])
                .next()?
                .to_ascii_lowercase()
                .ends_with(".m3u8");
            if !in_array && kind.is_none() && tier.is_none() {
                if hls {
                    playlist.get_or_insert(url);
                }
                continue;
            }
            put_int(&mut definitions, tier.unwrap_or_default());
            put_text(
                &mut definitions,
                kind.as_deref().unwrap_or(if hls { "hls" } else { "mp4" }),
            );
            put_text(&mut definitions, &url);
            if definitions.len() > MAX_BYTES {
                return None;
            }
        }
    }
    if definitions.is_empty() {
        put_int(&mut definitions, 0);
        put_text(&mut definitions, "hls");
        put_text(&mut definitions, &playlist?);
    }
    Some(definitions)
}

fn hub_page(root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let scripts: Vec<_> = root
        .select(css!("script"))
        .map(|s| s.text().collect::<String>())
        .collect();
    let length = prefer(
        prop(
            root,
            css!(r#"meta[property="video:duration" i], meta[property="og:video:duration" i]"#),
        ),
        || {
            scripts
                .iter()
                .find_map(|s| {
                    pattern!(r#""video_duration"\s*:\s*"?(\d+)"?"#)
                        .captures(s)
                        .map(|c| c[1].to_owned())
                })
                .unwrap_or_default()
        },
    );
    Summary {
        title: prefer(first(root, css!("h1.title span,h1.title")), || {
            clean(&prop(root, css!(r#"meta[property="og:title" i]"#)))
        }),
        image: prop(root, css!(r#"meta[property="og:image" i]"#)),
        description: clean(&prop(root, css!(r#"meta[property="og:description" i]"#))),
        duration: duration(length.trim()),
        views: count_prop(
            root,
            css!("div.views span.count,.views .count,meta[itemprop=interactionCount i]"),
        ),
        likes: count(&first(root, css!("span.votesUp,.votesUp"))),
        rating: stars(&first(
            root,
            css!("span.percent,.ratingPercent,.votes-fav-wrap .percent"),
        )),
        dates: vec![prefer(
            prop(root, css!("meta[itemprop=uploadDate i]")),
            || first(root, css!("div.videoInfo,.video-info-row .date,time")),
        )],
    }
    .emit(out)?;
    let vtt = scripts
        .iter()
        .find_map(|s| {
            pattern!(r#"(?i)"(?:vtt|thumbsVtt|thumbnailsVtt)"\s*:\s*"(https?:[^"]+\.vtt[^"]*)""#)
                .captures(s)
                .map(|c| c[1].to_owned())
        })
        .unwrap_or_default();
    put_text(out, &vtt);
    let definitions = hub_definitions(&scripts)?;
    let mut r = crate::wire::Reader(&definitions);
    let mut count = 0;
    while !r.0.is_empty() {
        r.int()?;
        r.text()?;
        r.text()?;
        count += 1;
    }
    put_int(out, count);
    out.extend(definitions);
    let scope=css!(".video-detailed-info,.video-info-row,.pornstarsWrapper,.categoriesWrapper,.tagsWrapper,.video-action-tab,.userInfo");
    let mut links = Links::default();
    for (kind, sel) in [
        (
            "performer",
            css!(
                r#"a[href*="/pornstar/" i], a[href*="/model/" i], a[href*="/channels/" i], a[href*="/users/" i]"#
            ),
        ),
        (
            "category",
            css!(r#"a[href*="categories/" i], a[href*="video?c=" i]"#),
        ),
        ("tag", css!(r#"a[href*="tags/" i]"#)),
    ] {
        let scoped = |a: ElementRef<'_>| {
            a.ancestors()
                .filter_map(ElementRef::wrap)
                .any(|parent| scope.matches(&parent))
        };
        let use_scope = root.select(sel).any(scoped);
        for a in root.select(sel).filter(|a| !use_scope || scoped(*a)) {
            let href = a.attr("href")?;
            let label = text(a);
            if label.is_empty() {
                continue;
            }
            let slug = match kind {
                "performer" => "",
                "category" => href
                    .split_once("categories/")
                    .or_else(|| href.split_once("c="))
                    .map(|(_, v)| v)
                    .unwrap_or_default()
                    .split(['&', '?'])
                    .next()?
                    .trim_end_matches('/'),
                _ => href
                    .split_once("tags/")
                    .map_or(href, |(_, v)| v)
                    .split(['?', '#'])
                    .next()?
                    .trim_end_matches('/'),
            };
            if kind != "performer" && slug.trim().is_empty() {
                continue;
            }
            let avatar = if kind == "performer" {
                let img = a.select(css!("img")).next();
                prefer(attr(img, "data-src"), || attr(img, "src"))
            } else {
                String::new()
            };
            links.push(kind, slug, &label, href, &avatar)?;
        }
    }
    links.emit(out);
    Some(())
}

fn comments(kind: i32, root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let (selector,author,body,time,likes)=match kind {
        194=>(
            css!("#comment-tabcontent .comment-item,#comment-tabcontent .video-comment,.comment-index-text,.comment-list .comment"),
            css!(r#".comment-author,.author,.username,a[href*="channel" i]"#),
            css!(".comment-body,.comment-text,.content,p"),css!(".comment-date,.date,time,.timestamp"),css!(".comment-likes,.like-count,.likes"),
        ),
        195=>(
            css!("#tab_comments .comment_item,#tab_comments .comment-item,#tab_comments .comment"),
            css!(r#"a[href*="/members/" i],.comment_author,.author"#),
            css!(".comment_text,.comment-text,.text,.message"),css!(".comment_date,.date,time"),css!(".comment_likes,.rating,.likes"),
        ),
        _=>(
            css!(".commentBlock"),css!(".usernameLink,.usernameWrap a,.userName"),css!(".commentMessage span,.commentMessage"),
            css!(".date,.commentDate"),css!(".voteTotal,.likes"),
        )
    };
    let offset = out.len();
    put_int(out, 0);
    let mut total = 0_i32;
    for (i, row) in root.select(selector).enumerate() {
        let content = first(row, body);
        let name = first(row, author);
        if content.is_empty() || (name.is_empty() && kind == 195) {
            continue;
        }
        let img = row.select(css!("img")).next();
        let avatar = match kind {
            194 => attr(img, "src"),
            195 => thumbnail(img, &["data-rd-src", "src", "data-rd-jpg", "data-src"]),
            _ => prefer(attr(img, "data-src"), || attr(img, "src")),
        };
        let id = row
            .attr("data-comment-id")
            .filter(|s| !s.trim().is_empty())
            .or_else(|| {
                row.attr("id")
                    .filter(|s| kind == 196 && !s.trim().is_empty())
            });
        let id = id.map(str::to_owned).unwrap_or_else(|| format!("row:{i}"));
        for field in [
            &id,
            &prefer(name, || "用户".into()),
            &content,
            &first(row, time),
            &avatar,
        ] {
            if out.len() + 4 + field.len() > MAX_BYTES {
                return None;
            }
            put_text(out, field);
        }
        out.extend_from_slice(&count(&first(row, likes)).unwrap_or(-1).to_be_bytes());
        total += 1;
        if total == 100 {
            break;
        }
    }
    out[offset..offset + 4].copy_from_slice(&total.to_be_bytes());
    Some(())
}

pub(in crate::video) fn parse(kind: i32, html: &str) -> Option<Vec<u8>> {
    player_fields(kind, html).or_else(|| (kind == 194).then(Vec::new))
}

fn player_fields(kind: i32, html: &str) -> Option<Vec<u8>> {
    let doc = dom::document(html)?;
    let root = doc.root_element();
    let mut out = Vec::new();
    emit_schema(root, &mut out)?;
    match kind {
        194 => hanime_page(root, &mut out)?,
        195 => r34v_page(root, &mut out)?,
        196 => hub_page(root, &mut out)?,
        _ => return None,
    }
    comments(kind, root, &mut out)?;
    match kind {
        194 => {
            if let Some(scope) = root.select(css!("#related-tabcontent")).next() {
                emit_cards(150, scope, &mut out)?;
            }
        }
        195 => {
            if let Some(scope) = root
                .select(css!("#custom_list_videos_related_videos_items"))
                .next()
            {
                emit_cards(152, scope, &mut out)?;
            }
        }
        _ => emit_cards(153, root, &mut out)?,
    }
    (out.len() <= MAX_BYTES).then_some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hanime_script_source_requires_a_url_and_yields_to_video() {
        let script =
            r#"<script>const source = 'https://cdn.hanime.test/fallback/720.mp4';</script>"#;
        assert_eq!(
            parse(194, script),
            parse(
                194,
                r#"<video src="https://cdn.hanime.test/fallback/720.mp4"></video>"#
            )
        );
        assert!(!parse(194, script).unwrap().is_empty());
        assert_eq!(
            parse(194, &format!(r#"<video src="blob:local"></video>{script}"#)),
            parse(194, script)
        );
        let direct = r#"<video src="/main.mp4"></video>"#;
        assert_eq!(parse(194, &format!("{script}{direct}")), parse(194, direct));
        assert_eq!(
            parse(
                194,
                r#"<video></video><script>let source="https:\/\/cdn.test\/a.m3u8?a=1\u0026b=\x32";</script>"#
            ),
            parse(
                194,
                r#"<video src="https://cdn.test/a.m3u8?a=1&amp;b=2"></video>"#
            )
        );
        assert_eq!(parse(194, "<video></video>"), Some(vec![]));
        assert_eq!(
            parse(194, "<script>source='javascript:bad'</script>"),
            Some(vec![])
        );
    }

    #[test]
    fn hanime_supports_data_src_and_prefers_src() {
        let data_src = r#"<video id="player"><source data-src="https://vdownload.hembed.com/410117-720p.mp4" type="video/mp4" size="720"></video>"#;
        let src = r#"<video id="player"><source src="https://vdownload.hembed.com/410117-720p.mp4" type="video/mp4" size="720"></video>"#;
        assert!(!parse(194, data_src).unwrap().is_empty());
        assert_eq!(parse(194, data_src), parse(194, src));

        let both = r#"<video id="player"><source src="https://vdownload.hembed.com/primary-1080p.mp4" data-src="https://vdownload.hembed.com/lazy-720p.mp4" type="video/mp4" size="1080"></video>"#;
        let expected = r#"<video id="player"><source src="https://vdownload.hembed.com/primary-1080p.mp4" type="video/mp4" size="1080"></video>"#;
        assert_eq!(parse(194, both), parse(194, expected));
    }

    #[test]
    fn hub_combines_structured_and_loose_definitions_in_marker_scope() {
        let html = r#"<script>{"height":240,"format":"mp4","videoUrl":"https://ad.test/a.mp4"}</script>
            <script>mediaDefinitions = [{"height":720,"format":"mp4","videoUrl":"https://cdn.test/a.mp4"}];
            mediaDefinitions.push({"height":1080,"format":"hls","videoUrl":"https:\/\/cdn.test\/b.m3u8",});</script>
            <script>mediaDefinitions = [{videoUrl:'https://cdn.test/c.mp4',quality:'480p',format:'mp4'},
            {videoUrl:"https://cdn.test/d.mp4"}]</script>"#;
        let expected = r#"<script>mediaDefinitions = [
            {"height":720,"format":"mp4","videoUrl":"https://cdn.test/a.mp4"},
            {"height":1080,"format":"hls","videoUrl":"https://cdn.test/b.m3u8"},
            {"height":480,"format":"mp4","videoUrl":"https://cdn.test/c.mp4"},
            {"videoUrl":"https://cdn.test/d.mp4"}]</script>"#;
        assert!(parse(196, html).is_some());
        assert_eq!(parse(196, html), parse(196, expected));
    }

    #[test]
    fn hub_without_marker_uses_playlist_only_as_last_resort() {
        let playlist = r#"<script>{"videoUrl":"https:\/\/cdn.test\/auto.m3u8?t=1"}</script>"#;
        let direct =
            r#"<script>{"height":720,"format":"mp4","videoUrl":"https://cdn.test/a.mp4"}</script>"#;
        assert!(parse(196, playlist).is_some());
        assert!(parse(196, direct).is_some());
        assert_eq!(
            parse(196, &format!("{playlist}{direct}")),
            parse(196, direct)
        );
        assert!(parse(
            196,
            r#"<script>mediaDefinitions=[{videoUrl:'file:///a.mp4',format:'mp4'}]</script>"#
        )
        .is_none());
    }

    #[test]
    fn read_all_player_layouts() {
        let a =
            r#"<video src="x.mp4"></video><div class="single-video-tag"><a>Series (12)</a></div>"#;
        let b = r#"<script>let flashvars = {video_id: '1', video_url:"/a.mp4"};</script><div class="vp-group__title">Tags</div><a href="/tags/topic">Topic</a>"#;
        let c = r#"<script>var vars={"mediaDefinitions":[{"format":"mp4","videoUrl":"https://example.invalid/a.mp4"}]};</script><div class="tagsWrapper"><a href="/tags/topic">Topic</a></div>"#;
        for (kind, page) in [(194, a), (195, b), (196, c)] {
            assert!(!parse(kind, page).unwrap().is_empty());
            assert_eq!(
                parse(kind, "<h1>No player</h1>"),
                (kind == 194).then(Vec::new)
            );
        }
    }

    #[test]
    fn balanced_ignores_delimiters_in_strings_and_requires_complete_object() {
        assert_eq!(
            balanced(r#"var a = {s:"}a",b:{c:'d'}};"#, b'{', b'}'),
            Some(r#"{s:"}a",b:{c:'d'}}"#)
        );
        assert_eq!(balanced(r#"var a = {s:"}a""#, b'{', b'}'), None);
    }
}
