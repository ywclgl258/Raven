use raven_plugin_host::kit;
use raven_shared_engine::{
    compute_jm_strip_count, dedup_chapters_in_order, extract_stream_urls_from_html_or_packed,
    looks_like_png_wrapped_media, merge_dual_language_cards, parse_duration_seconds,
    parse_quality_height, parse_wp_feed, parse_wp_gallery_pages, parse_wp_tags,
    plan_jm_strip_slices, KitOps, ParsedCard, ParsedChapter, WordPressSiteConfig,
    JM_DEFAULT_SCRAMBLE_ID,
};

struct HostKitAdapter;

impl KitOps for HostKitAdapter {
    fn normalize_url(&self, raw: &str) -> String {
        kit::normalize_url(raw)
    }
    fn resolve_url(&self, base: &str, relative: &str) -> Option<String> {
        kit::resolve_url(base, relative)
    }
    fn clean_text(&self, raw: &str) -> String {
        kit::clean_text(raw)
    }
    fn decode_html_entities(&self, raw: &str) -> String {
        kit::decode_html_entities(raw)
    }
    fn deduplicate_image_ext(&self, raw: &str) -> String {
        kit::deduplicate_image_ext(raw)
    }
    fn strip_fragment(&self, raw: &str) -> String {
        kit::strip_fragment(raw)
    }
    fn html_select_text(&self, html: &str, selector: &str) -> Vec<String> {
        kit::html_select_text(html, selector)
    }
    fn html_select_attr(&self, html: &str, selector: &str, attr: &str) -> Vec<String> {
        kit::html_select_attr(html, selector, attr)
    }
    fn html_select_html(&self, html: &str, selector: &str) -> Vec<String> {
        kit::html_select_html(html, selector)
    }
    fn html_select_first_text(&self, html: &str, selector: &str) -> Option<String> {
        kit::html_select_first_text(html, selector)
    }
    fn html_select_first_attr(&self, html: &str, selector: &str, attr: &str) -> Option<String> {
        kit::html_select_first_attr(html, selector, attr)
    }
    fn regex_find(&self, pattern: &str, input: &str, group: u32) -> Option<String> {
        kit::regex_find(pattern, input, group)
    }
    fn regex_find_all(&self, pattern: &str, input: &str, group: u32) -> Vec<String> {
        kit::regex_find_all(pattern, input, group)
    }
    fn base62_unpack_all(&self, html: &str) -> Vec<String> {
        kit::base62_unpack_all(html)
    }
    fn js_extract_brace_object(&self, source: &str, marker: &str) -> Option<String> {
        kit::js_extract_brace_object(source, marker)
    }
    fn js_extract_string_var(&self, source: &str, var_name: &str) -> Option<String> {
        kit::js_extract_string_var(source, var_name)
    }
    fn json_get_string(&self, json: &str, path: &str) -> Option<String> {
        kit::json_get_string(json, path)
    }
    fn json_get_i64(&self, json: &str, path: &str) -> Option<i64> {
        kit::json_get_i64(json, path)
    }
    fn json_get_array(&self, json: &str, path: &str) -> Vec<String> {
        kit::json_get_array(json, path)
    }
    fn md5_hex(&self, input: &str) -> String {
        kit::md5_hex(input)
    }
}

#[test]
fn wordpress_feed_gallery_and_tags() {
    let kit = HostKitAdapter;
    let cfg = WordPressSiteConfig::standard("everia", "https://everia.test");
    let feed_html = r#"
        <html><body>
          <article>
            <h2 class="entry-title"><a href="/post/alpha-set/"> Alpha &amp; Beta </a></h2>
            <img data-lazy-src="https://cdn.everia.test/a.webp.webp" src="data:image/gif;base64,R0lGOD" />
          </article>
          <article>
            <h2 class="entry-title"><a href="/post/alpha-set/">Duplicate</a></h2>
            <img src="https://cdn.everia.test/dup.jpg" />
          </article>
          <a class="next page-numbers" href="/page/2/">Next</a>
        </body></html>
    "#;
    let page = parse_wp_feed(&kit, &cfg, feed_html, 1);
    assert!(page.has_next);
    assert_eq!(page.items.len(), 1);
    assert_eq!(page.items[0].id, "alpha-set");
    assert_eq!(page.items[0].title, "Alpha & Beta");
    assert_eq!(page.items[0].cover_url, "https://cdn.everia.test/a.webp");

    let detail_html = r#"
        <html><body>
          <div class="entry-content">
            <img data-src="https://cdn.everia.test/1.jpg" />
            <img src="https://cdn.everia.test/logo.png" />
            <img src="https://cdn.everia.test/2.webp.webp#frag" />
          </div>
          <div class="page-links">
            <a class="post-page-numbers" href="https://everia.test/post/alpha-set/2/">2</a>
          </div>
          <a rel="tag">Cosplay</a>
          <a rel="tag">cosplay</a>
          <a rel="tag">HD</a>
        </body></html>
    "#;
    let gallery = parse_wp_gallery_pages(&kit, &cfg, detail_html, "https://everia.test/post/alpha-set/");
    assert_eq!(
        gallery.image_urls,
        vec![
            "https://cdn.everia.test/1.jpg",
            "https://cdn.everia.test/2.webp"
        ]
    );
    assert_eq!(
        gallery.pagination_urls,
        vec!["https://everia.test/post/alpha-set/2/"]
    );
    assert_eq!(parse_wp_tags(&kit, detail_html, "a[rel=\"tag\"]"), vec!["Cosplay", "HD"]);
}

#[test]
fn comic_jm_strip_math_chapters_and_dual_language_merge() {
    let kit = HostKitAdapter;
    assert_eq!(compute_jm_strip_count(&kit, 100_000, JM_DEFAULT_SCRAMBLE_ID, "00001"), 0);
    assert_eq!(compute_jm_strip_count(&kit, 250_000, JM_DEFAULT_SCRAMBLE_ID, "00001"), 10);
    let mod10 = compute_jm_strip_count(&kit, 300_000, JM_DEFAULT_SCRAMBLE_ID, "00001");
    assert!((2..=20).contains(&mod10) && mod10 % 2 == 0);
    let mod8 = compute_jm_strip_count(&kit, 500_000, JM_DEFAULT_SCRAMBLE_ID, "00001");
    assert!((2..=16).contains(&mod8) && mod8 % 2 == 0);

    let slices = plan_jm_strip_slices(100, 105, 10);
    assert_eq!(slices.len(), 10);
    assert_eq!(slices[0].height, 15);
    assert_eq!(slices[0].destination_top, 0);
    assert_eq!(slices[0].source_top, 90);
    assert_eq!(slices[1].source_top, 80);
    assert_eq!(slices[9].source_top, 0);
    assert_eq!(slices.iter().map(|s| s.height).sum::<u32>(), 105);

    let chapters = dedup_chapters_in_order(vec![
        ParsedChapter { id: "c1".into(), title: "Ch 1".into(), url: "/1".into(), order: 9, updated_label: None },
        ParsedChapter { id: "c1".into(), title: "Ch 1 dup".into(), url: "/1".into(), order: 9, updated_label: None },
        ParsedChapter { id: "c2".into(), title: "Ch 2".into(), url: "/2".into(), order: 9, updated_label: None },
    ]);
    assert_eq!(chapters.len(), 2);
    assert_eq!(chapters[1].order, 1);

    let card = |id: &str| ParsedCard {
        site_id: "wnacg".into(),
        id: id.into(),
        title: id.into(),
        url: format!("https://wnacg.test/{id}"),
        cover_url: String::new(),
        subtitle: None,
        duration_seconds: None,
        page_count: None,
        tags: vec![],
    };
    let merged = merge_dual_language_cards(vec![card("1"), card("2")], vec![card("2"), card("3")]);
    let ids: Vec<&str> = merged.iter().map(|c| c.id.as_str()).collect();
    assert_eq!(ids, vec!["1", "2", "3"]);
}

#[test]
fn video_duration_quality_stream_extraction_and_png_probe() {
    let kit = HostKitAdapter;
    assert_eq!(parse_duration_seconds("12:34"), Some(754));
    assert_eq!(parse_duration_seconds("01:02:03"), Some(3723));
    assert_eq!(parse_duration_seconds("5m20s"), Some(320));
    assert_eq!(parse_quality_height("4K UHD"), Some(2160));
    assert_eq!(parse_quality_height("1080p"), Some(1080));
    assert_eq!(parse_quality_height("HD"), Some(720));

    let packed = r#"eval(function(p,a,c,k,e,d){return p}('0="1://2.3/4/5.6";',7,7,'var_src|https|cdn|example|1080p|master|m3u8'.split('|'),0,{}))"#;
    let html = format!(
        r#"<script>const low = "https://cdn.example/480p/video.mp4"; {packed}</script>"#
    );
    let streams = extract_stream_urls_from_html_or_packed(&kit, &html, "https://example.com/");
    assert_eq!(streams.len(), 2);
    assert!(streams[0].is_hls);
    assert_eq!(streams[0].quality_height, Some(1080));
    assert_eq!(streams[1].quality_height, Some(480));

    assert!(looks_like_png_wrapped_media(&[0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00]));
    assert!(!looks_like_png_wrapped_media(b"not-a-png"));
}
