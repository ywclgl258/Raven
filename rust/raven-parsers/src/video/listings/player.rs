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
    let mut sources = root.select(css!("video source[src]")).collect::<Vec<_>>();
    if sources.is_empty() {
        sources.extend(root.select(css!("video[src]")));
    }
    // Script-only players use the compatibility parser.
    if sources.is_empty() {
        return None;
    }
    put_int(out, sources.len() as i32);
    for source in sources {
        for key in ["src", "type", "size"] {
            put_text(out, source.attr(key).unwrap_or_default().trim());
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
    let mut definitions = Vec::new();
    for script in scripts.iter().filter(|s| s.contains("mediaDefinitions")) {
        let mut remaining = script.as_str();
        while let Some((_, tail)) = remaining.split_once("mediaDefinitions") {
            let section = balanced(tail, b'[', b']')?;
            definitions.extend(super::super::streams::definitions(section.as_bytes())?);
            remaining = tail.split_once(section)?.1;
            if definitions.len() > MAX_BYTES {
                return None;
            }
        }
    }
    // Unstructured JavaScript definitions need the compatibility parser.
    if definitions.is_empty() {
        return None;
    }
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
    fn read_all_player_layouts() {
        let a =
            r#"<video src="x.mp4"></video><div class="single-video-tag"><a>Series (12)</a></div>"#;
        let b = r#"<script>let flashvars = {video_id: '1', video_url:"/a.mp4"};</script><div class="vp-group__title">Tags</div><a href="/tags/topic">Topic</a>"#;
        let c = r#"<script>var vars={"mediaDefinitions":[{"format":"mp4","videoUrl":"https://example.invalid/a.mp4"}]};</script><div class="tagsWrapper"><a href="/tags/topic">Topic</a></div>"#;
        for (kind, page) in [(194, a), (195, b), (196, c)] {
            assert!(parse(kind, page).is_some());
            assert!(parse(kind, "<h1>No player</h1>").is_none());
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
