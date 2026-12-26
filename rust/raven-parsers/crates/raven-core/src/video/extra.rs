//! Complete-page adapters and small account/player HTML frames.
use super::listings::{player, public_page};
use crate::{dom, put_int, put_text, wire::Reader, MAX_BYTES};
use reqwest::Url;
use scraper::{ElementRef, Selector};
use std::sync::LazyLock;

macro_rules! css {
    ($s:literal) => {{
        static SELECTOR: LazyLock<Selector> =
            LazyLock::new(|| Selector::parse($s).expect("constant video selector"));
        &*SELECTOR
    }};
}

// Reuse the player and catalog wire formats. The older fast paths decline
// malformed optional schema scripts and documents with an explicit base.
pub(super) fn r34v(html: &str) -> Option<Vec<u8>> {
    if let Some(frame) = player::parse(195, html) {
        return Some(frame);
    }
    let mut doc = dom::document(html)?;
    let invalid: Vec<_> = doc
        .select(css!(r#"script[type="application/ld+json" i]"#))
        .filter(|s| {
            super::metadata::parse(s.text().collect::<String>().trim().as_bytes()).is_none()
        })
        .map(|s| s.id())
        .collect();
    if !invalid.is_empty() {
        for id in invalid {
            doc.tree.get_mut(id)?.detach();
        }
        if let Some(frame) = player::parse(195, &doc.html()) {
            return Some(frame);
        }
    }
    // No usable player. The host distinguishes missing ID from missing streams.
    Some(Vec::new())
}

pub(super) fn rouvideo(html: &str) -> Option<Vec<u8>> {
    if let Some(frame) = public_page::parse(139, html) {
        return Some(frame);
    }
    // /cat reads raw href/src and always resolves against the plugin origin.
    let mut doc = dom::document(html)?;
    let bases: Vec<_> = doc.select(css!("base[href]")).map(|e| e.id()).collect();
    if bases.is_empty() {
        return None;
    }
    for id in bases {
        doc.tree.get_mut(id)?.detach();
    }
    public_page::parse(139, &doc.html())
}

fn single<T>(mut rows: impl Iterator<Item = T>) -> Option<T> {
    let row = rows.next()?;
    rows.next().is_none().then_some(row)
}

fn favorite<'a>(root: ElementRef<'a>, selector: &Selector) -> Option<(&'a str, bool)> {
    let row = single(root.select(selector))?;
    let link = css!("a[data-video-id]");
    let anchor = single(
        [row]
            .into_iter()
            .filter(|e| link.matches(e))
            .chain(row.select(link)),
    )?;
    if anchor.attr("data-fav-type")? != "0" {
        return None;
    }
    let hidden = row
        .value()
        .classes()
        .any(|c| c.eq_ignore_ascii_case("hidden"));
    Some((anchor.attr("data-video-id")?, hidden))
}

fn favorite_state<'a>(root: ElementRef<'a>) -> Option<(&'a str, bool)> {
    let (id, saved) = favorite(root, css!("#add_fav_0"))?;
    let (other, hidden) = favorite(root, css!("#delete_fav_0"))?;
    (id == other && saved != hidden).then_some((id, saved))
}

fn action(form: ElementRef<'_>, base: &Url, expected: &str) -> bool {
    form.attr("action")
        .and_then(|s| base.join(s).ok())
        .is_some_and(|url| url.as_str() == expected)
}

fn watch_later<'a>(root: ElementRef<'a>, base: &Url) -> Option<(&'a str, &'a str, bool)> {
    let form = single(root.select(css!("form#video-save-form")))?;
    let checkbox = single(root.select(css!("input.playlist-checkbox#save")))?;
    if !action(form, base, "https://hanime1.me/save") || checkbox.attr("disabled").is_some() {
        return None;
    }
    Some((
        single(root.select(css!("input#playlist-user-id")))?.attr("value")?,
        single(root.select(css!("input#playlist-video-id")))?.attr("value")?,
        checkbox.attr("checked").is_some(),
    ))
}

fn like_fields<'a>(root: ElementRef<'a>, base: &Url) -> Option<Vec<&'a str>> {
    let form = single(root.select(css!("form")).filter(|f| {
        action(*f, base, "https://hanime1.me/like")
            && f.select(css!("input[name=like-foreign-id i]"))
                .next()
                .is_some()
    }))?;
    [
        css!("input[name=like-foreign-id i][value]"),
        css!("input[name=like-user-id i][value]"),
        css!("input[name=like-status i][value]"),
        css!("input[name=unlike-status i][value]"),
        css!("input[name=likes-count i][value]"),
        css!("input[name=unlikes-count i][value]"),
    ]
    .into_iter()
    .map(|sel| single(form.select(sel))?.attr("value"))
    .collect()
}

fn profile_link(root: ElementRef<'_>, origin: Url) -> (Url, Option<Url>) {
    let base = root
        .select(css!("base[href]"))
        .next()
        .and_then(|e| origin.join(e.attr("href")?).ok())
        .unwrap_or(origin);
    let profile = single(root.select(css!("a#user-modal-trigger[href]")))
        .and_then(|a| base.join(a.attr("href")?).ok());
    (base, profile)
}

fn hanime(root: ElementRef<'_>, watch: bool, out: &mut Vec<u8>) -> Option<()> {
    let (base, profile) = profile_link(root, Url::parse("https://hanime1.me/").ok()?);
    put_text(out, profile.as_ref().map_or("", Url::as_str));
    if watch {
        let csrf = single(root.select(css!("meta[name=csrf-token i]")))
            .and_then(|e| e.attr("content"))
            .unwrap_or_default();
        put_text(out, csrf);
        let later = watch_later(root, &base);
        put_int(out, i32::from(later.is_some()));
        if let Some((uid, id, saved)) = later {
            put_text(out, uid);
            put_text(out, id);
            put_int(out, i32::from(saved));
        }
        let likes = like_fields(root, &base);
        put_int(out, i32::from(likes.is_some()));
        if let Some(fields) = likes {
            for value in fields {
                put_text(out, value);
            }
        }
    }
    Some(())
}

pub(super) fn snippet(mut reader: Reader<'_>) -> Option<Vec<u8>> {
    let mode = reader.int()?;
    let html = reader.text()?;
    let mut doc = dom::document(html)?;
    let root = doc.root_element();
    let mut out = Vec::new();
    match mode {
        10 => put_text(
            &mut out,
            root.select(css!("base[href]"))
                .next()
                .and_then(|node| node.attr("href"))
                .unwrap_or_default(),
        ),
        11 | 12 => super::listings::empty_page(root, mode == 11, &mut out)?,
        13 => public_page::archive_sources(root, &mut out)?,
        14 => public_page::guru_picker(root, &mut out)?,
        15 => put_int(&mut out, super::listings::mx_verification(root).into()),
        16 => super::listings::menu_preview(root, &mut out),
        17 | 18 => super::listings::directory::index_cards(root, mode, &mut out)?,

        // Op 137 reads raw links against rou.video and requires well-formed optional
        // scripts. Return only a changed document so the shared detail decoder can
        // still consume its usual frame, including TanStack and related cards.
        9 => {
            let remove: Vec<_> = root
                .select(css!(
                    r#"base[href],script:not([src]),script[type="application/ld+json" i]"#
                ))
                .filter(|node| {
                    if node.value().name() == "base" {
                        return true;
                    }
                    let data = node.text().collect::<String>();
                    if node
                        .attr("type")
                        .is_some_and(|t| t.eq_ignore_ascii_case("application/ld+json"))
                    {
                        return super::metadata::parse(data.trim().as_bytes()).is_none();
                    }
                    data.contains("_TSR.router")
                        && (super::catalog::rou_metadata(&mut Vec::new(), &data).is_none()
                            || (super::catalog::rou_list_start(&data).is_some()
                                && super::catalog::rou_catalog(&data, |_| Some(())).is_none()))
                })
                .map(|node| node.id())
                .collect();
            if !remove.is_empty() {
                for id in remove {
                    doc.tree.get_mut(id)?.detach();
                }
                put_text(&mut out, &doc.html());
            }
        }
        0 => {
            if let Some(script) = root
                .select(css!(r#"script[type="application/json" i]:not([src])"#))
                .next()
            {
                put_text(&mut out, &script.text().collect::<String>());
            }
        }
        1 => put_text(&mut out, &dom::rich_text(root)?),
        2 | 4 => {
            let sel = if mode == 2 {
                css!("input[name=_token i]")
            } else {
                css!("input[name=remember_me_csrf_token i]")
            };
            let token = root
                .select(sel)
                .next()
                .and_then(|e| e.attr("value"))
                .unwrap_or_default();
            put_text(&mut out, token);
        }
        3 | 7 => hanime(root, mode == 7, &mut out)?,
        8 => {
            let origin = Url::parse(reader.text()?).ok()?;
            let final_path = reader.text()?;
            let (_, profile) = profile_link(root, origin);
            let uid = profile
                .as_ref()
                .filter(|url| {
                    url.scheme() == "https"
                        && url.username().is_empty()
                        && url.password().is_none()
                        && matches!(url.host_str(), Some("hanime1.me" | "www.hanime1.me"))
                })
                .and_then(|url| url.path().trim_end_matches('/').strip_prefix("/user/"))
                .filter(|id| !id.is_empty() && id.bytes().all(|b| b.is_ascii_digit()))
                .unwrap_or_default();
            let auth_form = root
                .select(css!("form[action*='/login' i] input[type=password i]"))
                .next()
                .is_some();
            put_text(&mut out, uid);
            put_int(&mut out, auth_form.into());
            put_int(&mut out, (final_path == "/login").into());
            put_int(&mut out, super::listings::hanime_challenge(html).into());
            // Preserve identity evidence even when every card is damaged.
            let status = out.len();
            put_int(&mut out, 0);
            let valid = super::listings::hanime_account(root, &mut out)?;
            out[status..status + 4].copy_from_slice(&i32::from(valid).to_be_bytes());
        }
        5 => {
            let error = root
                .select(css!(".generic-error,.alert-error"))
                .next()
                .and_then(dom::rich_text)
                .unwrap_or_default();
            put_text(&mut out, &error);
        }
        6 => {
            let (id, saved) = favorite_state(root).unwrap_or_default();
            put_text(&mut out, id);
            put_int(&mut out, i32::from(saved));
        }
        _ => return None,
    }
    reader.finish()?;
    (out.len() <= MAX_BYTES).then_some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::video::run;

    fn frame(mode: i32, html: &str) -> Vec<u8> {
        let mut packet = mode.to_be_bytes().to_vec();
        put_text(&mut packet, html);
        run(429, &packet).unwrap()
    }

    fn field(mode: i32, html: &str) -> String {
        let bytes = frame(mode, html);
        let mut reader = Reader(&bytes);
        let value = reader.text().unwrap().to_owned();
        reader.finish().unwrap();
        value
    }

    #[test]
    fn detail_preserves_player_metadata_groups_comments_and_related() {
        let html = br#"<link rel="canonical" href="/video/12/">
            <script type="application/ld+json">invalid</script>
            <script>var flashvars={video_id:'12',video_url:'/v.mp4',preview_url:'/a.jpg'}</script>
            <h1>A &amp; B</h1><div class="vp-desc">One<br>Two</div>
            <span class="item_info">01:10</span><span class="item_info">2.5K views</span>
            <div class="likes-count">42</div><time>2025-01-02</time>
            <a href="/1080p.mp4?download=true">Download</a>
            <div class="vp-group__title">Artists</div><a href="/models/studio/">Studio</a>
            <div class="vp-group__title">Tags</div><a href="/tags/tag/">Tag</a>
            <div id="tab_comments"><div class="comment"><span class="author">Me</span><p class="text">Hello</p></div></div>
            <div id="custom_list_videos_related_videos_items"><div class="item thumb">
            <a href="/video/13/" title="Next"></a></div></div>"#;
        let bytes = run(427, html).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("A & B"));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.text(), Some("One\nTwo"));
        assert_eq!(r.int(), Some(70));
        assert_eq!((r.long(), r.long()), (Some(2500), Some(42)));
        assert_eq!(r.int(), Some((-1.0f32).to_bits() as i32));
        assert_eq!(r.strings().unwrap(), ["2025-01-02"]);
        assert_eq!((r.text(), r.text()), (Some("/video/12/"), Some("")));
        assert_eq!(r.int(), Some(3));
        for value in [
            "video_id",
            "12",
            "video_url",
            "/v.mp4",
            "preview_url",
            "/a.jpg",
        ] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(1));
        assert_eq!(
            (r.text(), r.text()),
            (Some("/1080p.mp4?download=true"), Some("1080p"))
        );
        assert_eq!(r.int(), Some(2));
        for value in [
            "artist",
            "studio",
            "Studio",
            "/models/studio/",
            "",
            "tag",
            "tag",
            "Tag",
            "/tags/tag/",
            "",
        ] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(1));
        for value in ["row:0", "Me", "Hello", "", ""] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.long(), Some(-1));
        assert_eq!((r.text(), r.text()), (Some("/video/13/"), Some("Next")));
        assert!(run(427, b"<h1>Unavailable</h1>").unwrap().is_empty());
    }

    #[test]
    fn detail_keeps_valid_schema_after_broken_script() {
        let html = br#"<script type="application/ld+json">{</script>
            <script type="application/ld+json">{"@type":"VideoObject","name":"Fallback"}</script>
            <script>var flashvars={video_url:'/v.mp4'}</script>"#;
        let bytes = run(427, html).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(1));
        assert_eq!(
            (r.text(), r.text(), r.text()),
            (Some(""), Some(""), Some("Fallback"))
        );
    }

    #[test]
    fn rou_detail_keeps_metadata_categories_series_and_related_after_cleanup() {
        let html = r#"<base href="https://other.invalid/"><script type="application/ld+json">{</script>
            <meta property="og:image" content="/poster.jpg"><meta property="og:description" content="Summary">
            <h1>Title &amp; More</h1><span>2:03</span><a href="/v?tag=one">One</a>
            <a href="/s/abcdefghijklmnop">Story</a>
            <script>_TSR.router={video:$R[1]={id:"1234567890abcdef",name:"Selected"},
            relatedVideos:$R[2]=[$R[3]={id:"abcdefghijklmnop",nameZh:"Next"}]}</script>"#;
        let cleaned = field(9, html);
        assert!(frame(9, &cleaned).is_empty());
        let bytes = run(137, cleaned.as_bytes()).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(2));
        assert_eq!((r.text(), r.text()), (Some("id"), Some("1234567890abcdef")));
        assert_eq!((r.text(), r.text()), (Some("name"), Some("Selected")));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("Title & More"));
        assert_eq!((r.text(), r.text()), (Some(""), Some("Summary")));
        assert_eq!(r.strings(), Some(vec!["/poster.jpg"]));
        assert_eq!(r.strings(), Some(vec![]));
        assert_eq!((r.text(), r.text()), (Some(""), Some("")));
        assert_eq!(r.strings(), Some(vec!["2:03"]));
        assert_eq!(
            (r.int(), r.text(), r.text()),
            (Some(1), Some("/v?tag=one"), Some("One"))
        );
        assert_eq!(
            (r.int(), r.text(), r.text()),
            (Some(1), Some("/s/abcdefghijklmnop"), Some("Story"))
        );
        assert_eq!(r.text(), Some("Next"));
    }

    #[test]
    fn catalog_ignores_base_and_prefers_series_tags() {
        let html = br#"<base href="https://other.invalid/"><a href="/v?tag=skip">Skip</a>
            <a href="/series?tag=cat+one">Cat <span>2.5K</span></a>
            <a href="/series?tag=cat%20one">Duplicate</a>
            <a href="/s/abcdefghij1234567890"><img src="data:x" data-src="/a.jpg"><h4>Story</h4><span>5</span></a>"#;
        let bytes = run(428, html).unwrap();
        let mut r = Reader(&bytes);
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
                Some("/s/abcdefghij1234567890"),
                Some("Story"),
                Some("/a.jpg"),
                Some(5)
            )
        );
        r.finish().unwrap();
        let bytes = run(
            428,
            br#"<a href="/t/%2Fbad">Bad</a><a href="/t/cat+dog"></a>"#,
        )
        .unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(
            (r.int(), r.text(), r.text()),
            (Some(2), Some("cat+dog"), Some("cat+dog"))
        );
    }

    #[test]
    fn raw_script_and_visible_text_have_different_entity_rules() {
        let html = r#"<script type="application/json" src="">skip</script><script type="application/json"> ["&amp;"] </script><script type="application/json">later</script>"#;
        assert_eq!(field(0, html), r#" ["&amp;"] "#);
        assert!(frame(0, "<script>unrelated</script>").is_empty());
        assert_eq!(
            field(
                1,
                "<style>omit</style><p>A&nbsp;&amp; B</p><p>C<br>D<script>omit</script></p>"
            ),
            "A & B C D"
        );
        assert_eq!(field(1, ""), "");
    }

    #[test]
    fn login_uses_first_token_and_first_error_in_document_order() {
        let html = "<input name=_token value='a&amp;b'><input name=_token value=other><input name=remember_me_csrf_token value=x>";
        assert_eq!(field(2, html), "a&b");
        assert_eq!(field(4, html), "x");
        assert_eq!(
            field(2, "<input name=_token><input name=_token value=x>"),
            ""
        );
        assert_eq!(field(4, ""), "");
        assert_eq!(
            field(
                5,
                "<p class=alert-error>Too <b>many</b> requests</p><p class=generic-error>later</p>"
            ),
            "Too many requests"
        );
        assert_eq!(field(5, "<p>ok</p>"), "");
    }

    const PROFILE: &str = "<a id=user-modal-trigger href='/user/42'>Me</a>";

    fn account(html: &str, path: &str) -> Vec<u8> {
        let mut packet = 8i32.to_be_bytes().to_vec();
        for value in [html, "https://hanime1.me/user/42/saves", path] {
            put_text(&mut packet, value);
        }
        run(429, &packet).unwrap()
    }

    #[test]
    fn account_requires_one_trusted_profile_and_separates_login_and_challenge() {
        for header in [
            PROFILE.repeat(2),
            format!("<base href='https://other.invalid/'>{PROFILE}"),
            PROFILE.replace("42", "42/likes"),
            PROFILE.replace("user-modal-trigger", "author"),
        ] {
            let bytes = account(&header, "/login");
            assert_eq!(Reader(&bytes).text(), Some(""));
        }
        let bytes = account(
            "<form action=/login><input type=password></form>Just a moment",
            "/login",
        );
        let mut r = Reader(&bytes);
        assert_eq!(
            (r.text(), r.int(), r.int(), r.int()),
            (Some(""), Some(1), Some(1), Some(1))
        );
    }

    #[test]
    fn account_distinguishes_empty_ads_broken_and_mixed_lists() {
        let valid = "<div class=video-item-container title=Card><a class=video-link href='/watch?v=7&amp;list=private'></a></div>";
        for (body, ok, card) in [
            ("".to_owned(), 1, false),
            (
                "<div class=video-item-container><a href=/ads>ad</a></div>".to_owned(),
                1,
                false,
            ),
            (valid.replace("title=Card", ""), 0, false),
            (valid.replace("href=", "missing="), 0, false),
            (valid.replace("/watch?v=7&amp;list=private", ""), 0, false),
            (format!("{}{valid}", valid.replace("v=7", "v=x")), 1, true),
        ] {
            let html = format!("{PROFILE}<div class=horizontal-row-title><h3>Saves</h3></div>{body}<ul class=pagination><a href='?page=5'></a></ul>");
            let bytes = account(&html, "/user/42/saves");
            let mut r = Reader(&bytes);
            assert_eq!(r.text(), Some("42"));
            for n in [0, 0, 0, ok, -1, 5] {
                assert_eq!(r.int(), Some(n));
            }
            assert_eq!(r.text(), Some("Saves"));
            if card {
                assert_eq!((r.text(), r.text()), (Some("7"), Some("Card")));
            } else {
                r.finish().unwrap();
            }
        }
    }

    #[test]
    fn profile_requires_one_link_and_preserves_foreign_origin_for_host_check() {
        assert_eq!(field(3, PROFILE), "https://hanime1.me/user/42");
        assert_eq!(field(3, &PROFILE.repeat(2)), "");
        assert_eq!(field(3, "<a id=user-modal-trigger>Me</a>"), "");
        assert_eq!(
            field(3, &format!("<base href='https://other.invalid/'>{PROFILE}")),
            "https://other.invalid/user/42"
        );
    }

    #[test]
    fn favorites_require_opposite_states_matching_ids_and_unique_links() {
        let add =
            "<div id=add_fav_0 class='x hidden'><a data-video-id=7 data-fav-type=0></a></div>";
        let delete = "<a id=delete_fav_0 data-video-id=7 data-fav-type=0></a>";
        let html = format!("{add}{delete}");
        let bytes = frame(6, &html);
        let mut r = Reader(&bytes);
        assert_eq!((r.text(), r.int()), (Some("7"), Some(1)));
        r.finish().unwrap();
        for bad in [
            format!("{html}{delete}"),
            html.replace("hidden", "shown"),
            html.replacen("id=7", "id=8", 1),
            html.replace("type=0", "type=1"),
            html.replace("</div>", "<a data-video-id=7></a></div>"),
        ] {
            assert_eq!(frame(6, &bad), vec![0; 8]);
        }
    }

    #[test]
    fn watch_forms_are_independent_and_duplicate_tokens_are_invalid() {
        let token = "<meta name=csrf-token content='a&amp;b'>";
        let html = format!("{PROFILE}{token}<form id=video-save-form action=/save>
            <input id=playlist-user-id value=42><input id=playlist-video-id value=7>
            <input id=save class=playlist-checkbox checked></form>
            <form action=/like><input name=like-foreign-id value=7><input name=like-user-id value=42>
            <input name=like-status value=1><input name=unlike-status value=''>
            <input name=likes-count value=4><input name=unlikes-count value=0></form>");
        let bytes = frame(7, &html);
        let mut r = Reader(&bytes);
        assert_eq!(
            (r.text(), r.text()),
            (Some("https://hanime1.me/user/42"), Some("a&b"))
        );
        assert_eq!(
            (r.int(), r.text(), r.text(), r.int()),
            (Some(1), Some("42"), Some("7"), Some(1))
        );
        assert_eq!(r.int(), Some(1));
        for s in ["7", "42", "1", "", "4", "0"] {
            assert_eq!(r.text(), Some(s));
        }
        r.finish().unwrap();
        let bad = html
            .replace("checked", "disabled")
            .replace("action=/like", "action=https://other.invalid/like");
        let bytes = frame(7, &format!("{PROFILE}{token}{bad}"));
        let mut r = Reader(&bytes);
        assert_eq!(
            (r.text(), r.text(), r.int(), r.int()),
            (Some(""), Some(""), Some(0), Some(0))
        );
        r.finish().unwrap();
    }

    #[test]
    fn base_and_verification_follow_the_first_element() {
        assert_eq!(field(10, "<base href='/one/'><base href='/two/'>"), "/one/");
        assert_eq!(
            frame(15, "<title>系统安全验&#35777;</title>"),
            1_i32.to_be_bytes()
        );
        assert_eq!(
            frame(15, "<title>MX</title><p>系统安全验证</p>"),
            0_i32.to_be_bytes()
        );
    }

    #[test]
    fn search_redirect_preview_is_independent_of_player_validity() {
        let bytes = frame(16, "<meta name='twitter:image' content='preview.jpg'><h1>A &amp; B</h1><div id='primary-player'></div>");
        let mut r = Reader(&bytes);
        assert_eq!(
            (r.text(), r.text(), r.text()),
            (Some("A & B"), Some(""), Some("preview.jpg"))
        );
        r.finish().unwrap();
    }

    #[test]
    fn search_notices_preserve_navigation_and_ignore_script_text() {
        let html = "<aside>No videos</aside><a href='/page/2/'>Next</a>";
        assert_eq!(frame(11, html), 0_i32.to_be_bytes());
        assert_eq!(
            frame(12, "<script>No results</script>"),
            0_i32.to_be_bytes()
        );
        let bytes = frame(12, html);
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.strings(), Some(vec!["/page/2/"]));
        r.finish().unwrap();
    }

    #[test]
    fn archive_keeps_typed_sources_inline_configs_and_bound_schema_pairs() {
        let bytes = frame(
            13,
            r#"<video src="one.mp4"><source src="two" type="video/mp4"></video>
            <script src="/ad">video_url:'ad'</script><script>video_url:'three'</script>
            <script type="application/ld+json">{bad}</script>
            <script type="application/ld+json">{"@type":"VideoObject","contentUrl":"unbound"}</script>
            <script type="application/ld+json">{"@type":"VideoObject","url":"/42/","contentUrl":"four"}</script>"#,
        );
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(2));
        for value in ["one.mp4", "", "two", "video/mp4"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.strings(), Some(vec!["video_url:'three'"]));
        assert_eq!((r.text(), r.text()), (Some("/42/"), Some("four")));
        r.finish().unwrap();
    }

    #[test]
    fn mirror_declarations_require_a_visible_bound_button() {
        let bytes = frame(
            14,
            r#"<a id="wp-btn-iframe" data-localize="main">Stream <b>SB</b></a>
            <div class="ads"><a id="wp-btn-iframe" data-localize="ad">STREAM VO</a></div>
            <a id="wp-btn-iframe" href="/file" data-localize="file">STREAM LU</a>
            <iframe src="/ad"></iframe><script src="x">var main={"iframe_url":"ignored"};</script>
            <script>var ad={"iframe_url":"ignored"};var main={bad};var main={"iframe_url":"YQ=="};</script>"#,
        );
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(1));
        assert_eq!((r.text(), r.text()), (Some("main"), Some("SB")));
        assert_eq!(r.text(), Some(r#"var main={"iframe_url":"YQ=="};"#));
        r.finish().unwrap();
    }

    #[test]
    fn snippets_reject_bad_frames() {
        assert!(run(429, &[0; 7]).is_none());
        assert!(run(429, &[0; 9]).is_none());
        assert!(run(429, &[0, 0, 0, 8, 0, 0, 0, 0]).is_none());
    }
}
