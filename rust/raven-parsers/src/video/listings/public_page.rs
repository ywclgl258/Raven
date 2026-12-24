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

pub(in crate::video) fn archive_sources(root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let videos: Vec<_> = root.select(css!("video")).collect();
    put_int(out, videos.len() as i32);
    for video in videos {
        sources(video, out)?;
    }
    // Keep labels scoped to their own script for op 128.
    let scripts: Vec<_> = root
        .select(css!("script:not([src])"))
        .map(|node| node.text().collect::<String>())
        .filter(|script| script.contains("video_"))
        .collect();
    emit_strings(out, scripts.iter().map(String::as_str))?;
    for script in schema_scripts(root) {
        let Some(bytes) = super::super::metadata::parse(script.trim().as_bytes()) else {
            continue;
        };
        if bytes.is_empty() {
            continue;
        }
        let mut row = crate::wire::Reader(&bytes);
        let work = row.text()?;
        let content = row.text()?;
        if !work.trim().is_empty() && !content.trim().is_empty() {
            put_text(out, work);
            put_text(out, content);
        }
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    Some(())
}

pub(in crate::video) fn guru_picker(root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let blocked =
        css!("[download],[disabled],[aria-disabled=true i],[hidden],[aria-hidden=true i],.ad,.ads");
    let mut ids = HashSet::new();
    let mut count = 0_i32;
    put_int(out, 0);
    for a in root.select(css!(
        "a#wp-btn-iframe[data-localize],a.wp-btn-iframe__shortcode[data-localize]"
    )) {
        let id = a.attr("data-localize")?.trim();
        let href = a
            .attr("href")
            .unwrap_or_default()
            .trim()
            .to_ascii_lowercase();
        if id.is_empty()
            || !matches!(
                href.as_str(),
                "" | "#" | "javascript:;" | "javascript:void(0)" | "javascript:void(0);"
            )
            || std::iter::once(a)
                .chain(a.ancestors().filter_map(ElementRef::wrap))
                .any(|e| blocked.matches(&e))
        {
            continue;
        }
        let label = text(a);
        let Some(code) = pattern!(r"(?i)^STREAM\s*([A-Z]{2})$").captures(&label) else {
            continue;
        };
        put_text(out, id);
        put_text(out, &code[1].to_ascii_uppercase());
        ids.insert(id);
        count += 1;
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    out[..4].copy_from_slice(&count.to_be_bytes());
    if ids.is_empty() {
        return Some(());
    }
    // Arbitrary iframes and unbound loader declarations cannot drive requests.
    for script in root.select(css!("script:not([src])")) {
        let data = script.text().collect::<String>();
        if !data.contains("iframe_url") {
            continue;
        }
        for m in pattern!(r"\bvar\s+([a-zA-Z0-9_]+)\s*=\s*\{").captures_iter(&data) {
            if !ids.contains(&m[1]) {
                continue;
            }
            let start = m.get(0)?.end() - 1;
            let Some(raw) = dom::balanced(&data[start..], b'{', b'}') else {
                continue;
            };
            let Ok(obj) = serde_json::from_str::<serde_json::Value>(raw) else {
                continue;
            };
            let Some(encoded) = obj["iframe_url"]
                .as_str()
                .filter(|s| (1..=8192).contains(&s.len()))
            else {
                continue;
            };
            let field = serde_json::to_string(encoded).ok()?;
            put_text(out, &format!("var {}={{\"iframe_url\":{field}}};", &m[1]));
            if out.len() > MAX_BYTES {
                return None;
            }
        }
    }
    Some(())
}

fn embed(root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let mut players = root.select(css!("video#my-video"));
    let (Some(player), None) = (players.next(), players.next()) else {
        put_int(out, 0);
        return Some(());
    };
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
    Some(mx_player_fields(series, source, episode, html).unwrap_or_default())
}

fn mx_player_fields(series: &str, source: &str, episode: i32, html: &str) -> Option<Vec<u8>> {
    let doc = dom::document(html)?;
    let root = doc.root_element();
    if mx_verification(root) {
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
    page_fields(kind, html).or_else(|| (kind == 134).then(Vec::new))
}

fn page_fields(kind: i32, html: &str) -> Option<Vec<u8>> {
    let doc = dom::document(html)?;
    let root = doc.root_element();
    if kind != 135 && root.select(css!("base[href]")).next().is_some() {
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
        let frame = |series: &str, source: &str, episode: i32, html: &str| {
            let mut data = Vec::new();
            put_text(&mut data, series);
            put_text(&mut data, source);
            put_int(&mut data, episode);
            put_text(&mut data, html);
            mx_player(Reader(&data))
        };
        let parse = |series: &str, source: &str, episode: i32, html: &str| {
            let frame = frame(series, source, episode, html)?;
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
        for bad in [
            format!("<title>系统安全验证</title>{html}"),
            "<script>player_aaaa={broken}</script>".to_owned(),
        ] {
            assert_eq!(frame("ab12", "3", 2, &bad), Some(vec![]));
        }
        assert_eq!(mx_player(Reader(&[])), None);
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
    fn hohoj_categories_keep_relative_links_in_order_and_allow_empty_lists() {
        let empty = parse(134, "<a href='/video?id=1'>Video</a>").unwrap();
        assert_eq!(empty, 0_i32.to_be_bytes());
        let html = r#"<a href="/main_ctg?id=1&amp;name=A+B">A</a>
            <a href="./main_ctg?id=2&amp;name=C%2FD">C</a>
            <a href="https://hohoj.tv/main_ctg?id=3&amp;name=E">E</a>"#;
        let frame = parse(134, html).unwrap();
        let mut r = Reader(&frame);
        assert_eq!(r.int(), Some(3));
        assert_eq!(r.text(), Some("/main_ctg?id=1&name=A+B"));
        assert_eq!(r.text(), Some("./main_ctg?id=2&name=C%2FD"));
        assert_eq!(r.text(), Some("https://hohoj.tv/main_ctg?id=3&name=E"));
        assert!(r.finish().is_some());
        assert_eq!(
            parse(134, "<base href='https://example.org/'>"),
            Some(vec![])
        );
    }

    #[test]
    fn hohoj_detail_requires_one_primary_iframe_and_keeps_title_fallbacks() {
        let direct = "<iframe class=player src='/embed?id=1'></iframe>";
        let wrapped = format!("<div class=hh-player>{direct}</div>");
        let multiple = format!("{direct}{wrapped}");
        let srcdoc = "<iframe class=player src='/embed?id=2' srcdoc=''></iframe>";
        for (children, expected) in [
            ("", ""),
            (srcdoc, ""),
            (direct, "/embed?id=1"),
            (wrapped.as_str(), "/embed?id=1"),
            (multiple.as_str(), ""),
        ] {
            let html = format!("<title>Page</title><div class=player-col>{children}</div>");
            let frame = detail(197, &html).unwrap();
            let mut r = Reader(&frame);
            assert_eq!(r.text(), Some(expected));
            assert_eq!(r.int(), Some(0));
            assert_eq!(r.text(), Some(""));
            assert_eq!(r.text(), Some("Page"));
        }
    }

    #[test]
    fn hohoj_detail_keeps_schema_open_graph_heading_tags_and_related_cards() {
        let html = r#"<title>Page</title>
            <script type="application/ld+json">{"@type":"VideoObject","name":"Schema"}</script>
            <meta property="og:title" content="A &amp; B">
            <meta property="og:image" content="/cover.jpg">
            <meta property="og:description" content="Summary">
            <meta property="video:tag" content="Tag"><meta property="video:tag" content="Tag">
            <h1 class="hh-watch__title">Heading</h1>
            <div class="video-item"><a href="/video?id=2">
                <span class="video-item-title">Related</span></a></div>"#;
        let frame = detail(197, html).unwrap();
        let mut r = Reader(&frame);
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.int(), Some(1));
        for field in ["", "", "Schema", "", "", ""] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.long(), Some(-1));
        for field in ["A & B", "Heading", "Summary"] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("/cover.jpg"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("Tag"));
        assert_eq!(r.text(), Some("Related"));
    }

    #[test]
    fn hohoj_embed_ignores_scripts_without_a_unique_primary_video() {
        let script = r#"<script>var video=document.getElementById('my-video');
            var videoSrc='one.m3u8'; hls.loadSource(videoSrc); hls.attachMedia(video);</script>"#;
        let player = "<video id=my-video src='direct.m3u8'></video>";
        for html in [
            format!("<video src='other.m3u8'></video>{script}"),
            format!("{player}{player}{script}"),
        ] {
            assert_eq!(parse(198, &html).unwrap(), 0_i32.to_be_bytes());
        }
    }

    #[test]
    fn hohoj_sources_are_scoped_to_one_primary_video() {
        let rows = parse(198, r#"<video id="my-video" src="direct"><source type="video/mp4" src="alt"></video>
        <video src="other"></video>
        <script>var videoSrc='unrelated';</script>
        <script src="/ad.js">var video=document.getElementById('my-video'); var videoSrc='ad';hls.attachMedia(video);hls.loadSource(videoSrc);</script>
        <script>var video=document.getElementById('my-video'); const videoSrc="one\/two";hls.attachMedia(video);hls.loadSource(videoSrc);</script>"#).unwrap();
        let mut r = Reader(&rows);
        assert_eq!(r.int(), Some(2));
        for v in ["direct", "", "alt", "video/mp4", r"one\/two"] {
            assert_eq!(r.text(), Some(v));
        }
        assert!(r.finish().is_some());
    }

    #[test]
    fn incomplete_menu_player_does_not_become_a_metadata_page() {
        assert!(detail(199, "<h1>Test</h1><div id=primary-player></div>").is_none());
    }
}
