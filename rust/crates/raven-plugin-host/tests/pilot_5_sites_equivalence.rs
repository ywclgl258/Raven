use std::path::PathBuf;
use std::sync::Arc;

use raven_plugin_host::{
    AuthMode, FeedRequest, HostHttpRequest, HostHttpResponse, PluginHttpTransport,
    TransportError, WasmPluginHost, WitMediaKind, TARGET_PLUGIN_WASM_BYTES,
};

struct RoutingMockHttp;

impl RoutingMockHttp {
    fn html(url: &str, body: &str) -> Result<HostHttpResponse, TransportError> {
        Ok(HostHttpResponse {
            status: 200,
            final_url: url.to_string(),
            headers: vec![("content-type".to_string(), "text/html; charset=utf-8".to_string())],
            body: body.as_bytes().to_vec(),
        })
    }

    fn json(url: &str, body: &str) -> Result<HostHttpResponse, TransportError> {
        Ok(HostHttpResponse {
            status: 200,
            final_url: url.to_string(),
            headers: vec![("content-type".to_string(), "application/json".to_string())],
            body: body.as_bytes().to_vec(),
        })
    }
}

impl PluginHttpTransport for RoutingMockHttp {
    fn send(&self, req: &HostHttpRequest) -> Result<HostHttpResponse, TransportError> {
        let u = req.url.as_str();

        // --- hanime1 ---
        if u.contains("hanime1.me/search") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="video-item-container">
                    <a class="video-link" href="https://hanime1.me/watch?v=12345">
                      <img class="main-thumb" src="https://vdownload.hembed.com/thumb/12345.jpg" />
                      <div class="duration">12:34</div>
                      <div class="title">Raven Sample Episode</div>
                    </a>
                  </div>
                  <ul class="pagination"><li><a href="https://hanime1.me/search?page=2">2</a></li></ul>
                </body></html>"#,
            );
        }
        if u.contains("hanime1.me/watch?v=12345") {
            return Self::html(
                u,
                r#"<html>
                  <head>
                    <meta property="og:image" content="https://vdownload.hembed.com/cover/12345.jpg" />
                    <meta property="og:video:duration" content="754" />
                  </head>
                  <body>
                    <h4 id="shareBtn-title">Raven Sample Episode</h4>
                    <video id="player" poster="https://vdownload.hembed.com/cover/12345.jpg">
                      <source src="https://vdownload.hembed.com/12345-480p.mp4" type="video/mp4" size="480" />
                      <source src="https://vdownload.hembed.com/12345-1080p.mp4" type="video/mp4" size="1080" />
                    </video>
                    <div class="video-caption-text">Episode description text</div>
                    <a id="video-artist-name">Studio Raven</a>
                    <div class="single-video-tag"><a href="/search?tags[]=Original">Original</a></div>
                  </body>
                </html>"#,
            );
        }

        // --- ehentai ---
        if u.contains("e-hentai.org/g/12345/abcdef1234") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1 id="gn">Raven Gallery EN</h1>
                  <h1 id="gj">渡鸦图集</h1>
                  <div id="gdn"><a>uploader1</a></div>
                  <div id="gdd"><table><tr><td class="gdt1">Length:</td><td class="gdt2">2 pages</td></tr></table></div>
                  <div id="taglist"><table><tr><td class="tc">artist:</td><td><a href="/tag/artist:raven">raven</a></td></tr></table></div>
                  <div id="gdt">
                    <a href="https://e-hentai.org/s/aa11bb22cc/12345-1"><img src="https://ehgt.org/t/1.jpg" /></a>
                    <a href="https://e-hentai.org/s/dd33ee44ff/12345-2"><img src="https://ehgt.org/t/2.jpg" /></a>
                  </div>
                </body></html>"#,
            );
        }
        if u.contains("e-hentai.org/s/aa11bb22cc/12345-1") {
            return Self::html(
                u,
                r#"<html><body>
                  <img id="img" src="https://hath.network/h/page1.jpg" />
                  <a href="https://e-hentai.org/fullimg/12345/1/orig.jpg">Download original</a>
                  <a onclick="return nl('999-888')">Reload</a>
                </body></html>"#,
            );
        }
        if u.contains("e-hentai.org") {
            return Self::html(
                u,
                r#"<html><body>
                  <table class="itg gltc">
                    <tr>
                      <td class="gl1c"><div class="cn">Doujinshi</div></td>
                      <td class="gl2c"><div class="glthumb"><img src="https://ehgt.org/t/12345.jpg" /></div></td>
                      <td class="gl3c glname"><a href="https://e-hentai.org/g/12345/abcdef1234/"><div class="glink">Raven Gallery EN</div><div class="gt" title="artist:raven">raven</div></a></td>
                      <td class="gl4c"><div>2 pages</div></td>
                    </tr>
                  </table>
                  <a id="dnext" href="https://e-hentai.org/?next=12344">Next</a>
                </body></html>"#,
            );
        }

        // --- jmcomic ---
        if u.contains("/album/421926") {
            return Self::html(
                u,
                r#"<html>
                  <head><meta name="description" content="JM description" /></head>
                  <body>
                    <h1 id="book-name">JM Sample Comic</h1>
                    <img itemprop="image" data-original="https://cdn-msp.jmcomic-zzz.one/media/albums/421926.jpg" />
                    <span data-type="author"><a>JM Author</a></span>
                    <span data-type="tags"><a>Action</a></span>
                    <div id="episode-block"><ul class="episode">
                      <li><a href="/photo/421926">Chapter 1</a></li>
                      <li><a href="/photo/421927">Chapter 2</a></li>
                    </ul></div>
                  </body>
                </html>"#,
            );
        }
        if u.contains("/photo/421926") {
            return Self::html(
                u,
                r#"<html><head><title>JM Sample Comic Chapter 1</title></head><body>
                  <h1 class="pull-left">JM Sample Comic Chapter 1</h1>
                  <script>var aid = 421926; var scramble_id = 220980;</script>
                  <img id="album_photo_00001.jpg" data-original="https://cdn-msp.jmcomic-zzz.one/media/photos/421926/00001.webp" />
                  <img id="album_photo_00002.jpg" data-original="https://cdn-msp.jmcomic-zzz.one/media/photos/421926/00002.webp" />
                </body></html>"#,
            );
        }

        // --- asmr100 ---
        if u.contains("/api/tracks/1234567") {
            return Self::json(
                u,
                r#"[
                  {
                    "type": "folder",
                    "title": "MP3",
                    "children": [
                      {
                        "type": "audio",
                        "title": "01_welcome.mp3",
                        "duration": 125.0,
                        "mediaStreamUrl": "https://kiko-play-niptan.one/audio/01.mp3",
                        "mediaDownloadUrl": "https://kiko-play-niptan.one/audio/01_dl.mp3"
                      },
                      {
                        "type": "text",
                        "title": "01_welcome.vtt",
                        "mediaStreamUrl": "https://kiko-play-niptan.one/sub/01.vtt"
                      }
                    ]
                  }
                ]"#,
            );
        }
        if u.contains("/api/work/1234567") {
            return Self::json(
                u,
                r#"{
                  "id": 1234567,
                  "source_id": "RJ01234567",
                  "title": "Raven Audio Drama",
                  "name": "Circle Raven",
                  "mainCoverUrl": "https://kiko-play-niptan.one/cover.jpg",
                  "duration": 125,
                  "tags": [{"name": "Whisper", "i18n": {"zh-cn": {"name": "耳语"}}}],
                  "vas": [{"name": "VA One"}]
                }"#,
            );
        }
        if u.contains("/api/circles") {
            return Self::json(
                u,
                r#"[{"id": 1, "name": "Circle Raven", "count": 42}]"#,
            );
        }
        if u.contains("/api/works") || u.contains("/api/search") {
            return Self::json(
                u,
                r#"{
                  "works": [{
                    "id": 1234567,
                    "source_id": "RJ01234567",
                    "title": "Raven Audio Drama",
                    "name": "Circle Raven",
                    "mainCoverUrl": "https://kiko-play-niptan.one/cover.jpg",
                    "duration": 125,
                    "tags": [],
                    "vas": []
                  }],
                  "pagination": {"currentPage": 1, "pageSize": 24, "totalCount": 1}
                }"#,
            );
        }

        // --- linovelib ---
        if u.contains("linovelib.com/novel/2547/catalog") {
            return Self::html(
                u,
                r#"<html><body>
                  <div id="volume-list">
                    <div class="volume clearfix">
                      <div class="v-line">Volume 1</div>
                      <ul class="chapter-list clearfix">
                        <li class="col-4"><a href="/novel/2547/123456.html">Prologue</a></li>
                        <li class="col-4"><a href="/novel/2547/123457.html">Chapter 1</a></li>
                      </ul>
                    </div>
                  </div>
                </body></html>"#,
            );
        }
        if u.contains("linovelib.com/novel/2547/123456.html") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1 id="atitle">Prologue</h1>
                  <div id="TextContent" class="bcontent">
                    <p>First paragraph of the novel.</p>
                    <img data-src="https://img3.readpai.com/illust/1.jpg" />
                    <p>Second paragraph.</p>
                  </div>
                  <div class="mlfy_page">
                    <a href="/novel/2547/123455.html">上一章</a>
                    <a href="/novel/2547/123457.html">下一章</a>
                  </div>
                </body></html>"#,
            );
        }
        if u.contains("linovelib.com/novel/2547.html") {
            return Self::html(
                u,
                r#"<html>
                  <head>
                    <meta property="og:novel:book_name" content="Raven Light Novel" />
                    <meta property="og:novel:author" content="Novel Author" />
                    <meta property="og:novel:tags" content="Fantasy,Drama" />
                  </head>
                  <body>
                    <h1 class="book-name">Raven Light Novel</h1>
                    <div class="book-img"><img src="https://img3.readpai.com/cover/2547.jpg" /></div>
                    <div class="book-dec"><p>Novel summary text.</p></div>
                    <div class="book-label"><span><a>Fantasy</a><a>Drama</a></span></div>
                  </body>
                </html>"#,
            );
        }
        if u.contains("linovelib.com") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="rank_d_list">
                    <div class="rank_d_book_img"><a href="/novel/2547.html"><img data-original="https://img3.readpai.com/cover/2547.jpg" /></a></div>
                    <div class="rank_d_book_intro">
                      <div class="rank_d_b_name"><a href="/novel/2547.html">Raven Light Novel</a></div>
                      <div class="rank_d_b_cate"><a>Novel Author</a></div>
                      <div class="rank_d_b_info">Short summary</div>
                    </div>
                  </div>
                  <div class="pages"><a href="/top/lastupdate/2.html">下一页</a></div>
                </body></html>"#,
            );
        }

        Err(TransportError::Network(format!("No mock route for {u}")))
    }
}

fn load_pilot(host: &WasmPluginHost, id: &str) -> usize {
    let wasm_path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join(format!("../../../shared/core-bridge/build/generated/wasm-plugins/v2-plugins/{id}.wasm"));
    let bytes = std::fs::read(&wasm_path)
        .unwrap_or_else(|e| panic!("missing built pilot wasm {}: {e}", wasm_path.display()));
    assert!(
        bytes.len() < TARGET_PLUGIN_WASM_BYTES,
        "pilot {id} exceeded target budget: {} >= {TARGET_PLUGIN_WASM_BYTES}",
        bytes.len()
    );
    let summary = host.load_component(&bytes).expect("load pilot component");
    assert_eq!(summary.id, id);
    bytes.len()
}

fn empty_req(section_id: &str) -> FeedRequest {
    FeedRequest {
        section_id: section_id.to_string(),
        query: None,
        sort: "recent".to_string(),
        page: 1,
        language: "all".to_string(),
        media_kind: None,
        filters: vec![],
    }
}

#[test]
fn all_5_pilot_sites_pass_v1_fixture_equivalence() {
    let host = WasmPluginHost::with_options(None, Some(Arc::new(RoutingMockHttp)), None)
        .expect("create plugin host");

    for id in ["hanime1", "ehentai", "jmcomic", "asmr100", "linovelib"] {
        let size = load_pilot(&host, id);
        eprintln!("pilot {id}: {:.2} KB ({size} bytes)", size as f64 / 1024.0);
    }

    // 1. hanime1
    let h_desc = host.descriptor("hanime1").unwrap();
    assert_eq!(h_desc.primary_kind, WitMediaKind::Video);
    assert_eq!(host.call_get_auth_mode("hanime1").unwrap(), AuthMode::WebviewCookie);
    let h_link = host
        .call_resolve_link("hanime1", "https://hanime1.me/watch?v=12345")
        .unwrap()
        .unwrap()
        .expect("hanime link");
    assert_eq!(h_link.target_id, "12345");
    let h_home = host.call_load_home("hanime1", "all", None).unwrap().unwrap();
    assert!(!h_home.sections[0].items.is_empty());
    let h_detail = host
        .call_load_video_detail("hanime1", "https://hanime1.me/watch?v=12345")
        .unwrap()
        .unwrap();
    assert_eq!(h_detail.streams.len(), 2);
    assert_eq!(h_detail.streams[0].quality_height, Some(1080));
    assert_eq!(h_detail.streams[1].quality_height, Some(480));
    assert!(h_detail.description.contains("Episode description"));

    // 2. ehentai
    let e_desc = host.descriptor("ehentai").unwrap();
    assert_eq!(e_desc.primary_kind, WitMediaKind::Comic);
    assert_eq!(e_desc.account_bucket, "ehentai");
    assert_eq!(host.call_get_auth_mode("ehentai").unwrap(), AuthMode::WebviewCookie);
    let e_cookies = host.call_default_cookies("ehentai", "e-hentai.org").unwrap();
    assert!(e_cookies.iter().any(|(k, v)| k == "nw" && v == "1"));
    let e_link = host
        .call_resolve_link("ehentai", "https://e-hentai.org/g/12345/abcdef1234/")
        .unwrap()
        .unwrap()
        .expect("eh link");
    assert_eq!(e_link.target_id, "12345/abcdef1234");
    let e_home = host.call_load_home("ehentai", "all", None).unwrap().unwrap();
    assert_eq!(e_home.sections[0].items[0].id, "12345/abcdef1234");
    let e_detail = host
        .call_load_gallery_detail("ehentai", "https://e-hentai.org/g/12345/abcdef1234/")
        .unwrap()
        .unwrap();
    assert_eq!(e_detail.pages.len(), 2);
    let e_page = host
        .call_load_gallery_page("ehentai", "https://e-hentai.org/s/aa11bb22cc/12345-1", true, false)
        .unwrap()
        .unwrap();
    assert_eq!(e_page.image_url, "https://e-hentai.org/fullimg/12345/1/orig.jpg");
    assert_eq!(e_page.original_url.as_deref(), Some("https://e-hentai.org/fullimg/12345/1/orig.jpg"));
    assert!(e_page.headers.iter().any(|kv| kv.key == "x-eh-nl" && kv.value == "999-888"));
    let e_page_std = host
        .call_load_gallery_page("ehentai", "https://e-hentai.org/s/aa11bb22cc/12345-1", false, false)
        .unwrap()
        .unwrap();
    assert_eq!(e_page_std.image_url, "https://hath.network/h/page1.jpg");
    let e_reload = host
        .call_reload_url_on_error("ehentai", "https://e-hentai.org/s/aa11bb22cc/12345-1", 403)
        .unwrap();
    assert!(e_reload.as_deref().is_some_and(|u| u.contains("nl=reload")));

    // 3. jmcomic
    let j_desc = host.descriptor("jmcomic").unwrap();
    assert_eq!(j_desc.primary_kind, WitMediaKind::Comic);
    assert!(j_desc.supported_kinds.contains(&WitMediaKind::SerialComic));
    let j_link = host
        .call_resolve_link("jmcomic", "https://jmcomic-zzz.one/album/421926")
        .unwrap()
        .unwrap()
        .expect("jm link");
    assert_eq!(j_link.target_id, "421926");
    let j_detail = host
        .call_load_gallery_detail("jmcomic", "https://jmcomic-zzz.one/album/421926")
        .unwrap()
        .unwrap();
    assert_eq!(j_detail.item.title, "JM Sample Comic");
    let j_series = host
        .call_load_series("jmcomic", "https://jmcomic-zzz.one/album/421926")
        .unwrap()
        .unwrap();
    assert_eq!(j_series.chapters.len(), 2);

    let s_none = host.call_plan_unscramble("jmcomic", 100_000, "00001", 100, 105).unwrap();
    assert_eq!(s_none.len(), 1);
    assert_eq!(s_none[0].height, 105);

    let s_ten = host.call_plan_unscramble("jmcomic", 250_000, "00001", 100, 105).unwrap();
    assert_eq!(s_ten.len(), 10);
    assert_eq!(s_ten[0].source_top, 90);
    assert_eq!(s_ten[1].source_top, 80);
    assert_eq!(s_ten[9].source_top, 0);
    assert_eq!(s_ten.iter().map(|s| s.height).sum::<u32>(), 105);

    let s_mod8 = host.call_plan_unscramble("jmcomic", 500_000, "00001", 100, 105).unwrap();
    assert!((2..=16).contains(&s_mod8.len()) && s_mod8.len() % 2 == 0);

    // 4. asmr100
    let a_desc = host.descriptor("asmr100").unwrap();
    assert_eq!(a_desc.primary_kind, WitMediaKind::Audio);
    assert_eq!(host.call_get_auth_mode("asmr100").unwrap(), AuthMode::Jwt);
    let a_link = host
        .call_resolve_link("asmr100", "https://www.asmr-100.com/work/RJ01234567")
        .unwrap()
        .unwrap()
        .expect("asmr link");
    assert_eq!(a_link.target_id, "RJ01234567");
    let a_home = host.call_load_home("asmr100", "all", None).unwrap().unwrap();
    assert_eq!(a_home.sections[0].items[0].title, "Raven Audio Drama");
    let a_detail = host
        .call_load_video_detail("asmr100", "https://www.asmr-100.com/work/RJ01234567")
        .unwrap()
        .unwrap();
    assert_eq!(a_detail.streams.len(), 1);
    assert_eq!(a_detail.subtitles.len(), 1);
    assert!(a_detail.subtitles[0].url.ends_with("01.vtt"));
    let a_dir = host.call_load_directory("asmr100", "circles", 1).unwrap().unwrap();
    assert_eq!(a_dir.entries[0].name, "Circle Raven");

    // 5. linovelib
    let l_desc = host.descriptor("linovelib").unwrap();
    assert_eq!(l_desc.primary_kind, WitMediaKind::Novel);
    let l_link = host
        .call_resolve_link("linovelib", "https://www.linovelib.com/novel/2547/123456.html")
        .unwrap()
        .unwrap()
        .expect("linovelib link");
    assert_eq!(l_link.target_id, "2547");
    let l_feed = host.call_load_feed("linovelib", &empty_req("lastupdate")).unwrap().unwrap();
    assert_eq!(l_feed.items[0].title, "Raven Light Novel");
    let l_detail = host
        .call_load_novel_detail("linovelib", "https://www.linovelib.com/novel/2547.html")
        .unwrap()
        .unwrap();
    assert_eq!(l_detail.volumes.len(), 1);
    assert_eq!(l_detail.volumes[0].chapters.len(), 2);
    let l_chap = host
        .call_load_novel_chapter("linovelib", "https://www.linovelib.com/novel/2547/123456.html")
        .unwrap()
        .unwrap();
    assert!(l_chap.paragraphs.iter().any(|p| p.contains("First paragraph")));
    assert_eq!(l_chap.image_urls, vec!["https://img3.readpai.com/illust/1.jpg"]);
    assert_eq!(l_chap.prev_chapter_id.as_deref(), Some("123455"));
    assert_eq!(l_chap.next_chapter_id.as_deref(), Some("123457"));
}
