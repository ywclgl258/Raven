//! Public directory cards, primary-player declarations and episode identity.
//! The site adapters validate every URL against the final origin and work ID.
use super::*;

fn sources(player: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let offset = out.len();
    put_int(out, 0);
    let mut n = 0i32;
    for node in std::iter::once(player).chain(
        player
            .child_elements()
            .filter(|n| n.value().name() == "source"),
    ) {
        let Some(src) = node.attr("src").filter(|s| !s.trim().is_empty()) else {
            continue;
        };
        put_text(out, src);
        put_text(out, node.attr("type").unwrap_or_default());
        n += 1;
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    out[offset..offset + 4].copy_from_slice(&n.to_be_bytes());
    Some(())
}

pub(super) fn iframe(root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let mut frames = root.select(css!(
        "div.player-col > iframe.player[src]:not([srcdoc]), div.player-col > .hh-player > iframe.player[src]:not([srcdoc])"
    ));
    let first = frames.next();
    let src = if frames.next().is_none() {
        first.and_then(|n| n.attr("src"))
    } else {
        None
    };
    put_text(out, src.unwrap_or_default());
    Some(())
}

pub(super) fn menu(root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    if let Some(player) = root
        .select(css!("#primary-player video#seo-main-video"))
        .next()
    {
        put_int(out, 1);
        for attr in ["data-m3u8", "data-poster", "poster"] {
            put_text(out, player.attr(attr).unwrap_or_default());
        }
        sources(player, out)?;
    } else {
        if root
            .select(css!("#primary-player,video#seo-main-video"))
            .next()
            .is_some()
        {
            // A broken player must use the normal error path, never a metadata-only result.
            return None;
        }
        put_int(out, 0);
        put_text(
            out,
            &attr(root.select(css!("link[rel=canonical i]")).next(), "href"),
        );
        put_text(
            out,
            &attr(
                root.select(css!(r#"meta[property="og:url" i]"#)).next(),
                "content",
            ),
        );
    }
    anchors(root, css!(".code a[href]"), None, out)
}

fn embed(root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let mut players = root.select(css!("video#my-video"));
    let player = players.next()?;
    if players.next().is_some() {
        return None;
    }
    sources(player, out)?;
    for script in root.select(css!("script:not([src])")) {
        let code = script.text().collect::<String>();
        if !pattern!(r#"\bvar\s+video\s*=\s*document\.getElementById\(\s*['"]my-video['"]\s*\)"#)
            .is_match(&code)
            || !pattern!(r"\bhls\.loadSource\(\s*videoSrc\s*\)").is_match(&code)
            || !pattern!(r"\bhls\.attachMedia\(\s*video\s*\)").is_match(&code)
        {
            continue;
        }
        // Accept literal assignments only. Keep JS escaping with the shared host decoder.
        let Some(m) = pattern!(r#"\bvideoSrc\b\s*=\s*(?:"((?:\\.|[^"\\])*)"|'((?:\\.|[^'\\])*)')"#)
            .captures(&code)
        else {
            continue;
        };
        put_text(out, m.get(1).or_else(|| m.get(2))?.as_str());
    }
    Some(())
}

// URLDecoder decodes the entire component, preserving embedded '&' and
// returning the original value on an incomplete percent escape.
pub(super) fn component(raw: &str) -> String {
    let bytes = raw.as_bytes();
    if raw.match_indices('%').any(|(i, _)| {
        !bytes
            .get(i + 1..i + 3)
            .is_some_and(|digits| digits.iter().all(u8::is_ascii_hexdigit))
    }) {
        return raw.to_owned();
    }
    let field = format!("v={}", raw.replace('&', "%26"));
    form_urlencoded::parse(field.as_bytes())
        .next()
        .map(|(_, v)| v.into_owned())
        .unwrap_or_default()
}

// Only parse the public, literal player declaration for the requested episode.
// Returning an empty URL retains the original web player as the only option.
pub(in crate::video) fn mx_player(mut r: crate::wire::Reader<'_>) -> Option<Vec<u8>> {
    let series = r.text()?;
    let source = r.text()?;
    let episode = r.int()?;
    let html = r.text()?;
    r.finish()?;
    let doc = dom::document(html)?;
    let root = doc.root_element();
    if first(root, css!("title")).contains("系统安全验证") {
        return None;
    }
    let mut url = String::new();
    for node in root.select(css!("script:not([src])")) {
        let script = node.text().collect::<String>();
        let Some((_, suffix)) = script.split_once("player_aaaa=") else {
            continue;
        };
        let Some(start) = suffix.find('{') else {
            continue;
        };
        let Some(raw) = dom::balanced(&suffix[start..], b'{', b'}') else {
            continue;
        };
        let player: serde_json::Value = serde_json::from_str(raw).ok()?;
        let field = |name: &str| albums::scalar(&player[name]);
        if field("id").trim() == series
            && field("sid").trim() == source
            && field("nid").parse::<i32>().ok() == Some(episode)
        {
            let target = field("url");
            url = match field("encrypt").parse::<i32>().ok() {
                Some(0) => target.trim().to_owned(),
                Some(1) => component(target.trim()),
                _ => String::new(),
            };
        }
        break;
    }
    let mut out = Vec::new();
    put_text(&mut out, &url);
    Some(out)
}

fn rou_directory(root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let mut categories = 0;
    let mut scans = 0usize;
    for (section, selector) in [
        (0, css!(r#"a[href*="series?tag=" i]"#)),
        (1, css!(r#"a[href*="tag=" i]"#)),
        (2, css!(r#"a[href^="/t/"]"#)),
        (3, css!(r#"a[href^="/s/" i],a[href*="rou.video/s/" i]"#)),
    ] {
        if matches!(section, 1 | 2) && categories != 0 {
            continue;
        }
        let series = section == 3;
        let mut seen = HashSet::new();
        for a in root.select(selector) {
            scans += a.descendants().count();
            if scans > MAX_BYTES {
                return None;
            }
            let href = a.attr("href")?;
            let (id, mut title) = if series {
                (href.to_owned(), first(a, css!("h3,h4")))
            } else if section == 2 {
                let raw = href
                    .strip_prefix("/t/")?
                    .split(['?', '#'])
                    .next()?
                    .trim_end_matches('/');
                if raw.contains('/') {
                    continue;
                }
                let tag = component(&raw.replace('+', "%2B")).trim().to_owned();
                if tag.is_empty() || tag.contains('/') || matches!(tag.as_str(), "." | "..") {
                    continue;
                }
                (tag, String::new())
            } else {
                let Some((_, rest)) = href.split_once("tag=") else {
                    continue;
                };
                let tag = component(rest.split(['&', '#']).next()?).trim().to_owned();
                if tag.is_empty() {
                    continue;
                }
                categories += 1;
                (tag, String::new())
            };
            if !seen.insert(id.clone()) {
                continue;
            }
            if title.is_empty() {
                title = clean(&dom::rich_text(a)?);
            }
            if title.is_empty() {
                title = if series {
                    "系列".to_string()
                } else {
                    id.clone()
                };
            }
            let thumbnail = thumbnail(a.select(css!("img")).next(), &["src", "data-src"]);
            let item_count = a.select(css!("span")).find_map(|node| count(&text(node)));
            put_int(out, if section == 2 { 2 } else { i32::from(series) });
            for value in [&id, &title, &thumbnail] {
                put_text(out, value);
            }
            out.extend(item_count.unwrap_or(-1).to_be_bytes());
            if out.len() > MAX_BYTES {
                return None;
            }
        }
    }
    Some(())
}

pub(in crate::video) fn parse(kind: i32, html: &str) -> Option<Vec<u8>> {
    let doc = dom::document(html)?;
    let root = doc.root_element();
    if root.select(css!("base[href]")).next().is_some() {
        return None;
    }
    let mut out = Vec::new();
    match kind {
        134 => emit_strings(
            &mut out,
            root.select(css!(r#"a[href*="/main_ctg?" i]"#))
                .filter_map(|n| n.attr("href")),
        )?,
        135 => {
            for card in root.select(css!(".page-content .card")) {
                let Some(href) = card
                    .select(css!("a[href]"))
                    .next()
                    .and_then(|a| a.attr("href"))
                else {
                    continue;
                };
                let name = first(card, css!("h4,.series-card-text"));
                if name.is_empty() {
                    continue;
                }
                let img = card.select(css!("img")).next();
                for v in [href, &name, &attr(img, "data-src"), &attr(img, "src")] {
                    put_text(&mut out, v);
                }
                if out.len() > MAX_BYTES {
                    return None;
                }
            }
        }
        139 => rou_directory(root, &mut out)?,
        198 => embed(root, &mut out)?,
        _ => return None,
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::wire::Reader;

    #[test]
    fn mx_public_player_requires_matching_series_source_and_episode() {
        let parse = |series: &str, source: &str, episode: i32, html: &str| {
            let mut data = Vec::new();
            put_text(&mut data, series);
            put_text(&mut data, source);
            put_int(&mut data, episode);
            put_text(&mut data, html);
            let frame = mx_player(Reader(&data))?;
            let mut result = Reader(&frame);
            let url = result.text()?.to_owned();
            result.finish()?;
            Some(url)
        };
        let html = r#"<script src="/ad">player_aaaa={}</script>
            <script>var player_aaaa={"id":"ab12","sid":3,"nid":"2","encrypt":1,
            "url":"https%3A%2F%2Fexample.org%2Fa.m3u8%3Fx%3D1&y=2"}</script>"#;
        assert_eq!(
            parse("ab12", "3", 2, html).as_deref(),
            Some("https://example.org/a.m3u8?x=1&y=2")
        );
        for (key, source, n) in [("ab11", "3", 2), ("ab12", "4", 2), ("ab12", "3", 1)] {
            assert_eq!(parse(key, source, n, html).as_deref(), Some(""));
        }
        assert_eq!(
            parse(
                "ab12",
                "3",
                2,
                &html.replace("\"encrypt\":1", "\"encrypt\":2")
            )
            .as_deref(),
            Some("")
        );
        assert!(parse(
            "ab12",
            "3",
            2,
            &format!("<title>系统安全验证</title>{html}")
        )
        .is_none());
        assert!(parse("ab12", "3", 2, "<script>player_aaaa={broken}</script>").is_none());
    }

    #[test]
    fn rou_directory_prefers_primary_tags_then_series() {
        let html = r#"<a href="/v?tag=unrelated">Skip</a>
            <a href="/series?tag=cat+one&amp;order=recent">Cat <span>2.5K</span></a>
            <a href="/series?tag=cat%20one">Duplicate</a>
            <a href="/s/xyz"><img src="data:image/png,abc" data-src="/p.jpg"><h3>Story</h3><span>8</span></a>"#;
        let frame = parse(139, html).unwrap();
        let mut r = Reader(&frame);
        assert_eq!(
            (r.int(), r.text(), r.text(), r.text(), r.long()),
            (
                Some(0),
                Some("cat one"),
                Some("Cat 2.5K"),
                Some(""),
                Some(2500)
            )
        );
        assert_eq!(
            (r.int(), r.text(), r.text(), r.text(), r.long()),
            (
                Some(1),
                Some("/s/xyz"),
                Some("Story"),
                Some("/p.jpg"),
                Some(8)
            )
        );
        assert!(r.finish().is_some());
        assert_eq!(component("bad%2+key"), "bad%2+key");
        let rows = parse(
            139,
            r#"<a href="/t/%E7%8C%AB+dog?order=recent">Cat</a>
            <a href="/t/%E7%8C%AB%2Bdog">Duplicate</a><a href="/t/%2Fother">Invalid</a>"#,
        )
        .unwrap();
        let mut r = Reader(&rows);
        assert_eq!(
            (r.int(), r.text(), r.text(), r.text(), r.long()),
            (Some(2), Some("猫+dog"), Some("Cat"), Some(""), Some(-1))
        );
        assert!(r.finish().is_some());
    }

    #[test]
    fn sources_are_scoped_to_one_primary_video() {
        let rows = parse(198, r#"<video id="my-video" src="direct"><source type="video/mp4" src="alt"></video>
        <video src="other"></video>
        <script>var videoSrc='unrelated';</script>
        <script>var video=document.getElementById('my-video'); const videoSrc="one\/two";hls.attachMedia(video);hls.loadSource(videoSrc);</script>"#).unwrap();
        let mut r = Reader(&rows);
        assert_eq!(r.int(), Some(2));
        for v in ["direct", "", "alt", "video/mp4", r"one\/two"] {
            assert_eq!(r.text(), Some(v));
        }
        assert!(r.finish().is_some());
        assert!(parse(
            198,
            "<video id=my-video></video><video id=my-video></video>"
        )
        .is_none());
    }

    #[test]
    fn incomplete_menu_player_does_not_become_a_metadata_page() {
        assert!(detail(199, "<h1>Test</h1><div id=primary-player></div>").is_none());
        let bytes=detail(197,"<div class=player-col><iframe class=player src='one'></iframe><iframe class=player src='two'></iframe></div>").unwrap();
        assert_eq!(Reader(&bytes).text(), Some(""));
    }
}
