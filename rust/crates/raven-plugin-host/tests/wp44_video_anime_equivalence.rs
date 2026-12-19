use std::path::PathBuf;
use std::process::Command;
use std::sync::Arc;

use raven_plugin_host::{
    AuthMode, FeedRequest, HostHttpRequest, HostHttpResponse, PluginHttpTransport,
    TransportError, WasmPluginHost, WitMediaKind, TARGET_PLUGIN_WASM_BYTES,
};

const ALL_13_SITES: [&str; 13] = [
    "r34v",
    "iwara",
    "missav",
    "rouvideo",
    "pornhub",
    "hohoj",
    "leakgallery",
    "javmenu",
    "cospie",
    "jav_guru",
    "xasiat",
    "huazidm",
    "mxfuns",
];

struct Wp44MockHttp;

impl Wp44MockHttp {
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

impl PluginHttpTransport for Wp44MockHttp {
    fn send(&self, req: &HostHttpRequest) -> Result<HostHttpResponse, TransportError> {
        let u = req.url.as_str();

        // 1. r34v
        if u.contains("rule34video.com/latest-updates") || u.contains("rule34video.com/most-popular") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="thumbs">
                    <div data-video-card-id="345678">
                      <a class="th" href="https://rule34video.com/video/345678/raven-test/" title="R34V Test Video">
                        <img class="thumb" data-rd-src="https://rule34video.com/contents/345678.jpg" alt="R34V Test Video" />
                        <div class="time">05:30</div>
                      </a>
                      <div class="thumb_title">R34V Test Video</div>
                      <div class="video-views-count">12K views</div>
                    </div>
                  </div>
                  <button class="page-of">Page 1 of 3</button>
                </body></html>"#,
            );
        }
        if u.contains("rule34video.com/categories/") {
            return Self::html(
                u,
                r#"<html><body>
                  <div id="list_categories_categories_list_items">
                    <a href="/categories/3d/"><div class="thumb_title">3D</div></a>
                  </div>
                </body></html>"#,
            );
        }
        if u.contains("rule34video.com/video/345678") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1>R34V Test Video</h1>
                  <script>
                    var flashvars = {
                      video_id: '345678',
                      video_title: 'R34V Test Video',
                      video_duration: '330',
                      preview_url: 'https://rule34video.com/contents/345678.jpg',
                      video_url: 'https://rule34video.com/get_file/1/abc/345678_720p.mp4',
                      video_url_text: '720p',
                      video_alt_url: 'https://rule34video.com/get_file/1/abc/345678_1080p.mp4',
                      video_alt_url_text: '1080p'
                    };
                  </script>
                  <div class="vp-desc">Sample description</div>
                  <a href="https://rule34video.com/get_file/1/abc/345678_1080p.mp4?download=true">Download 1080p</a>
                  <a href="/models/raven-artist/">Raven Artist</a>
                  <a href="/tags/3d/">3D</a>
                </body></html>"#,
            );
        }

        // 2. iwara
        if u.contains("files.iwara.tv/file/file-uuid-1") {
            let has_sig = req
                .headers
                .iter()
                .any(|(k, v)| k.eq_ignore_ascii_case("X-Version") && v.len() == 40);
            assert!(has_sig, "expected 40-char SHA-1 X-Version header on iwara file request");
            return Self::json(
                u,
                r#"[
                  {"name":"360","src":{"view":"//files.iwara.tv/v/360.mp4","download":"//files.iwara.tv/d/360.mp4"}},
                  {"name":"Source","src":{"view":"//files.iwara.tv/v/source.mp4","download":"//files.iwara.tv/d/source.mp4"}}
                ]"#,
            );
        }
        if u.contains("api.iwara.tv/video/abc123XYZ/related") {
            return Self::json(u, r#"{"results":[]}"#);
        }
        if u.contains("api.iwara.tv/video/abc123XYZ/comments") {
            return Self::json(
                u,
                r#"{"count":1,"results":[{"id":"c1","body":"Nice dance!","createdAt":"2026-01-01T00:00:00Z","user":{"name":"Viewer"}}]}"#,
            );
        }
        if u.contains("api.iwara.tv/video/abc123XYZ") {
            return Self::json(
                u,
                r#"{
                  "id":"abc123XYZ",
                  "slug":"raven-dance",
                  "title":"Iwara Raven Dance",
                  "body":"MMD showcase",
                  "fileUrl":"https://files.iwara.tv/file/file-uuid-1?expires=1893456000",
                  "file":{"id":"file-uuid-1","duration":210,"height":1080},
                  "user":{"id":"u1","name":"Creator","username":"creator"},
                  "tags":[{"id":"mmd"}]
                }"#,
            );
        }
        if u.contains("api.iwara.tv/videos") {
            return Self::json(
                u,
                r#"{
                  "page":0,"limit":20,"count":25,
                  "results":[{
                    "id":"abc123XYZ",
                    "slug":"raven-dance",
                    "title":"Iwara Raven Dance",
                    "file":{"id":"file-uuid-1","duration":210},
                    "user":{"id":"u1","name":"Creator","username":"creator"},
                    "tags":[{"id":"mmd"}]
                  }]
                }"#,
            );
        }

        // 3. missav (Dean Edwards Base62 packed HLS!)
        if u.contains("missav.ws/new") || u.contains("missav.ws/today-hot") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="thumbnail group">
                    <a href="/en/ssis-001">
                      <img data-src="https://missav.ws/covers/ssis-001.jpg" alt="SSIS-001 Sample" />
                      <span class="absolute">01:30:00</span>
                    </a>
                    <div class="truncate"><a href="/en/ssis-001">SSIS-001 Sample</a></div>
                  </div>
                  <a href="https://missav.ws/new?page=2">2</a>
                </body></html>"#,
            );
        }
        if u.contains("missav.ws/ssis-001") {
            // Unpacks to: var source='https://surrit.com/ssis-001/playlist.m3u8';
            return Self::html(
                u,
                r#"<html>
                  <head>
                    <meta property="og:image" content="https://missav.ws/covers/ssis-001.jpg" />
                    <meta property="og:video:duration" content="5400" />
                  </head>
                  <body>
                    <h1>SSIS-001 Sample</h1>
                    <script>
                      eval(function(p,a,c,k,e,d){e=function(c){return c};if(!''.replace(/^/,String)){while(c--){d[c]=k[c]||c}k=[function(e){return d[e]}];e=function(){return'\\w+'};c=1};while(c--){if(k[c]){p=p.replace(new RegExp('\\b'+e(c)+'\\b','g'),k[c])}}return p}('0 1=\'2://3.4/5-6/7.8\';',9,9,'var|source|https|surrit|com|ssis|001|playlist|m3u8'.split('|'),0,{}))
                    </script>
                    <a href="/genres/drama">Drama</a>
                    <a href="/actresses/sample-actress">Sample Actress</a>
                  </body>
                </html>"#,
            );
        }

        // 4. rouvideo
        if u.contains("rou.video/home") {
            return Self::html(
                u,
                r#"<html><body>
                  <a href="/v/rvid123">
                    <img src="https://rou.video/img/rvid123.jpg" alt="Rou Sample" />
                    <h3>Rou Sample</h3>
                    <span>12:00</span>
                  </a>
                  <a href="/home?page=2">2</a>
                </body></html>"#,
            );
        }
        if u.contains("rou.video/v/rvid123") {
            return Self::html(
                u,
                r#"<html>
                  <head>
                    <meta property="og:image" content="https://rou.video/img/rvid123.jpg" />
                    <meta property="og:video:duration" content="720" />
                  </head>
                  <body>
                    <h1>Rou Sample</h1>
                    <script>window.stream = "https://rou.video/api/hls/rvid123/index.m3u8";</script>
                  </body>
                </html>"#,
            );
        }

        // 5. pornhub
        if u.contains("www.pornhub.com/video?") {
            return Self::html(
                u,
                r#"<html><body>
                  <ul>
                    <li class="pcVideoListItem" data-video-vkey="ph1234567890">
                      <a href="/view_video.php?viewkey=ph1234567890" title="PH Sample">
                        <img data-src="https://www.pornhub.com/img/ph.jpg" />
                      </a>
                      <var class="duration">10:05</var>
                      <span class="title"><a href="/view_video.php?viewkey=ph1234567890">PH Sample</a></span>
                    </li>
                  </ul>
                  <li class="page_number"><a href="/video?o=cm&page=2">2</a></li>
                </body></html>"#,
            );
        }
        if u.contains("www.pornhub.com/view_video.php?viewkey=ph1234567890") {
            return Self::html(
                u,
                r#"<html>
                  <head>
                    <meta property="og:image" content="https://www.pornhub.com/img/ph.jpg" />
                    <meta property="video:duration" content="605" />
                  </head>
                  <body>
                    <h1 class="title"><span>PH Sample</span></h1>
                    <script>
                      var flashvars_1 = {"mediaDefinitions":[{"height":720,"format":"hls","videoUrl":"https://www.pornhub.com/hls/720p.m3u8"},{"height":1080,"format":"mp4","videoUrl":"https://www.pornhub.com/mp4/1080p.mp4"}]};
                    </script>
                  </body>
                </html>"#,
            );
        }

        // 6. hohoj
        if u == "https://hohoj.tv/" {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="video-item">
                    <a href="/video?id=99001">
                      <img src="https://cdn-1.ggjav.com/thumb/99001.jpg" />
                      <div class="video-item-title">HohoJ Sample</div>
                    </a>
                  </div>
                  <ul class="pagination"><li><a class="page-link" onclick="changePage(2)">2</a></li></ul>
                </body></html>"#,
            );
        }
        if u.contains("hohoj.tv/embed?id=99001") {
            return Self::html(
                u,
                r#"<html><body>
                  <video id="my-video"><source src="https://video-7.ggjav.com/99001/index.m3u8" type="application/x-mpegURL" /></video>
                </body></html>"#,
            );
        }
        if u.contains("hohoj.tv/video?id=99001") {
            return Self::html(
                u,
                r#"<html>
                  <head><meta property="og:title" content="HohoJ Sample" /><meta property="og:image" content="https://cdn-1.ggjav.com/thumb/99001.jpg" /></head>
                  <body><div class="player-col"><iframe class="player" src="/embed?id=99001"></iframe></div></body>
                </html>"#,
            );
        }

        // 7. leakgallery
        if u == "https://leakgallery.com/" {
            return Self::html(
                u,
                r#"<html><body>
                  <app-medias-album><div id="scroller">
                    <a class="media-content" href="/demo-creator/sample-clip-4567">
                      <div class="thumbnail-container"><img src="https://cdn.leakgallery.com/t/4567.jpg" /></div>
                      <p class="media-title">LeakGallery Sample</p>
                    </a>
                  </div></app-medias-album>
                </body></html>"#,
            );
        }
        if u.contains("leakgallery.com/demo-creator/sample-clip-4567") {
            return Self::html(
                u,
                r#"<html>
                  <head><meta property="og:title" content="LeakGallery Sample" /><meta property="og:image" content="https://cdn.leakgallery.com/t/4567.jpg" /></head>
                  <body><video><source type="video/mp4" src="https://cdn.leakgallery.com/v/4567.mp4" /></video></body>
                </html>"#,
            );
        }

        // 8. javmenu
        if u.contains("javmenu.com/censored/filter") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="video-list-item"><div class="card">
                    <a href="/zh/ABW-123"><img data-src="https://c0.jdbstatic.com/abw-123.jpg" /></a>
                    <div class="card-title">ABW-123 Sample</div>
                  </div></div>
                  <ul class="pagination"><li><a class="page-link" href="/censored/filter?page=2">2</a></li></ul>
                </body></html>"#,
            );
        }
        if u.contains("javmenu.com/ABW-123") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1>ABW-123 Sample</h1>
                  <div id="primary-player"><video id="seo-main-video" data-m3u8="https://2608.xbv2608.com/abw-123/index.m3u8"></video></div>
                </body></html>"#,
            );
        }

        // 9. cospie
        if u == "https://cospie.xyz/" {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="grid">
                    <a class="card" href="/watch/888"><img src="https://cospie.xyz/t/888.jpg" /><h3>Cospie Sample</h3></a>
                  </div>
                  <a href="/?page=2">Next</a>
                </body></html>"#,
            );
        }
        if u.contains("cospie.xyz/watch/888") {
            return Self::html(
                u,
                r#"<html><head><title>Cospie Sample</title></head><body>
                  <video controls src="https://cospie.xyz/s/888.mp4" poster="https://cospie.xyz/t/888.jpg"></video>
                </body></html>"#,
            );
        }

        // 10. jav_guru
        if u == "https://jav.guru/" {
            return Self::html(
                u,
                r#"<html><body>
                  <article class="grid1">
                    <a href="https://jav.guru/77777/sample-code/" title="JAV.GURU Sample">
                      <img data-original="https://cdn.javguru.cc/77777.jpg" alt="JAV.GURU Sample" />
                    </a>
                    <h2>JAV.GURU Sample</h2>
                  </article>
                  <a href="https://jav.guru/page/2/">Next</a>
                </body></html>"#,
            );
        }
        if u.contains("jav.guru/77777/sample-code") {
            return Self::html(
                u,
                r#"<html><head><meta property="og:image" content="https://cdn.javguru.cc/77777.jpg" /></head><body>
                  <h1>JAV.GURU Sample</h1>
                  <video><source src="https://cdn.javguru.cc/77777/index.m3u8" /></video>
                </body></html>"#,
            );
        }

        // 11. xasiat
        if u.contains("www.xasiat.com/latest-updates") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="list-videos">
                    <div class="item">
                      <a href="https://www.xasiat.com/videos/5555/sample-asian/" title="Xasiat Sample">
                        <img data-original="https://pic.xascdn.li/5555.jpg" alt="Xasiat Sample" />
                      </a>
                      <div class="duration">08:40</div>
                    </div>
                  </div>
                  <div class="pagination"><a href="/latest-updates/2/">2</a></div>
                </body></html>"#,
            );
        }
        if u.contains("www.xasiat.com/videos/5555") {
            return Self::html(
                u,
                r#"<html><head><meta property="og:image" content="https://pic.xascdn.li/5555.jpg" /></head><body>
                  <h1>Xasiat Sample</h1>
                  <script>var kt_player = {video_url: 'https://www.xasiat.com/get_file/5555/720p.mp4'};</script>
                </body></html>"#,
            );
        }

        // 12. huazidm
        if u.contains("www.huazidm.com/api/catalog/items") {
            return Self::json(
                u,
                r#"{
                  "total":48,"pageSize":24,
                  "list":[{"vodId":101,"vodName":"花子测试番","vodPic":"https://cos.hxx2023.cc/101.jpg","vodRemarks":"更新至第12集"}]
                }"#,
            );
        }
        if u.contains("www.huazidm.com/api/catalog/item/101") {
            return Self::json(
                u,
                r#"{
                  "data":{
                    "vodId":101,
                    "vodName":"花子测试番",
                    "vodPic":"https://cos.hxx2023.cc/101.jpg",
                    "vodContent":"Anime summary",
                    "playSources":[{"sourceCode":"main","sourceName":"主线","episodes":[{"name":"第1集"},{"name":"第2集"}]}]
                  }
                }"#,
            );
        }
        if u.contains("www.huazidm.com/api/stream/open") {
            return Self::json(
                u,
                r#"{"ok":true,"kind":"m3u8","playUrl":"https://cos.hxx2023.cc/101/ep1.m3u8"}"#,
            );
        }

        // 13. mxfuns
        if u.contains("www.mxfuns.com/type/1.html") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="stui-vodlist">
                    <a href="/anime/202.html" title="MX测试番" data-original="https://www.mxfuns.com/upload/202.jpg">
                      <span><b>更新至第10集</b></span>
                    </a>
                  </div>
                  <a href="/type/1-2.html">2</a>
                </body></html>"#,
            );
        }
        if u.contains("www.mxfuns.com/anime/202/play/1/1.html") {
            return Self::html(
                u,
                r#"<html><body>
                  <script>var player_aaaa={"id":"202","sid":"1","nid":1,"encrypt":1,"url":"https%3A%2F%2Fas.cfhls.top%2F202%2Fep1.m3u8"};</script>
                </body></html>"#,
            );
        }
        if u.contains("www.mxfuns.com/anime/202.html") {
            return Self::html(
                u,
                r##"<html><body>
                  <h1>MX测试番</h1>
                  <img data-original="https://www.mxfuns.com/upload/202.jpg" />
                  <p class="desc">简介：MX anime summary</p>
                  <a href="#playlist1">优质</a>
                  <a href="/anime/202/play/1/1.html">第1集</a>
                  <a href="/anime/202/play/1/2.html">第2集</a>
                </body></html>"##,
            );
        }

        Err(TransportError::Network(format!("No mock route for {u}")))
    }
}

fn wasm_path(id: &str) -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join(format!("../../target/wasm-wp44/wasm32-wasip2/release/{id}.wasm"))
}

fn load_plugin(host: &WasmPluginHost, id: &str) -> (PathBuf, usize) {
    let path = wasm_path(id);
    if !path.exists() {
        let manifest = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join(format!("../../plugins/{id}/Cargo.toml"));
        let target_dir = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../target/wasm-wp44");
        let status = Command::new("cargo")
            .args([
                "build",
                "--manifest-path",
                manifest.to_str().expect("manifest path"),
                "--target",
                "wasm32-wasip2",
                "--release",
                "--target-dir",
                target_dir.to_str().expect("target dir"),
            ])
            .status()
            .expect("spawn cargo build");
        assert!(status.success(), "failed to auto-build plugin {id}");
    }
    let bytes = std::fs::read(&path)
        .unwrap_or_else(|e| panic!("missing built wasm {}: {e}", path.display()));
    assert!(
        bytes.len() < TARGET_PLUGIN_WASM_BYTES,
        "plugin {id} exceeded target budget: {} >= {TARGET_PLUGIN_WASM_BYTES}",
        bytes.len()
    );
    let summary = host.load_component(&bytes).expect("load component");
    let expected_id = if id == "jav_guru" { "javguru" } else { id };
    assert_eq!(summary.id, expected_id);
    (path, bytes.len())
}

fn empty_req(section_id: &str) -> FeedRequest {
    FeedRequest {
        section_id: section_id.to_string(),
        query: None,
        sort: "default".to_string(),
        page: 1,
        language: "all".to_string(),
        media_kind: None,
        filters: vec![],
    }
}

fn build_png_with_trailing(trailing: &[u8]) -> Vec<u8> {
    let mut out = vec![0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A];
    // IHDR (13 bytes, zeroed dummy)
    out.extend_from_slice(&13u32.to_be_bytes());
    out.extend_from_slice(b"IHDR");
    out.extend_from_slice(&[0u8; 13]);
    out.extend_from_slice(&0u32.to_be_bytes()); // dummy CRC
    // IEND (0 bytes)
    out.extend_from_slice(&0u32.to_be_bytes());
    out.extend_from_slice(b"IEND");
    out.extend_from_slice(&0u32.to_be_bytes()); // dummy CRC
    out.extend_from_slice(trailing);
    out
}

mod rou_media_probe {
    use wasmtime::component::{bindgen, Component, HasSelf, Linker, ResourceTable};
    use wasmtime::{Config, Engine, Store};
    use wasmtime_wasi::{WasiCtx, WasiCtxView, WasiView};

    bindgen!({
        path: "../../wit",
        world: "site-world",
    });

    struct ProbeState {
        wasi: WasiCtx,
        table: ResourceTable,
    }

    impl WasiView for ProbeState {
        fn ctx(&mut self) -> WasiCtxView<'_> {
            WasiCtxView {
                ctx: &mut self.wasi,
                table: &mut self.table,
            }
        }
    }

    impl raven::plugin::types::Host for ProbeState {}
    impl raven::plugin::host_kit::Host for ProbeState {
        fn normalize_url(&mut self, raw: String) -> String { raw }
        fn resolve_url(&mut self, _b: String, r: String) -> Option<String> { Some(r) }
        fn clean_text(&mut self, raw: String) -> String { raw }
        fn decode_html_entities(&mut self, raw: String) -> String { raw }
        fn encode_path_segment(&mut self, raw: String) -> String { raw }
        fn encode_query_param(&mut self, raw: String) -> String { raw }
        fn decode_url_component(&mut self, raw: String) -> String { raw }
        fn deduplicate_image_ext(&mut self, raw: String) -> String { raw }
        fn strip_fragment(&mut self, raw: String) -> String { raw }
        fn html_select_text(&mut self, _h: String, _s: String) -> Vec<String> { vec![] }
        fn html_select_attr(&mut self, _h: String, _s: String, _a: String) -> Vec<String> { vec![] }
        fn html_select_html(&mut self, _h: String, _s: String) -> Vec<String> { vec![] }
        fn html_select_first_text(&mut self, _h: String, _s: String) -> Option<String> { None }
        fn html_select_first_attr(&mut self, _h: String, _s: String, _a: String) -> Option<String> { None }
        fn regex_find(&mut self, _p: String, _i: String, _g: u32) -> Option<String> { None }
        fn regex_find_all(&mut self, _p: String, _i: String, _g: u32) -> Vec<String> { vec![] }
        fn regex_replace_all(&mut self, _p: String, i: String, _r: String) -> String { i }
        fn base62_unpack(&mut self, s: String) -> String { s }
        fn base62_unpack_all(&mut self, _h: String) -> Vec<String> { vec![] }
        fn js_extract_brace_object(&mut self, _s: String, _m: String) -> Option<String> { None }
        fn js_extract_string_var(&mut self, _s: String, _v: String) -> Option<String> { None }
        fn js_unescape_string(&mut self, r: String) -> String { r }
        fn json_get_string(&mut self, _j: String, _p: String) -> Option<String> { None }
        fn json_get_i64(&mut self, _j: String, _p: String) -> Option<i64> { None }
        fn json_get_bool(&mut self, _j: String, _p: String) -> Option<bool> { None }
        fn json_get_array(&mut self, _j: String, _p: String) -> Vec<String> { vec![] }
        fn md5_hex(&mut self, _i: String) -> String { String::new() }
        fn sha256_hex(&mut self, _i: String) -> String { String::new() }
        fn hmac_sha256_hex(&mut self, _k: String, _i: String) -> String { String::new() }
        fn base64_encode(&mut self, _i: Vec<u8>) -> String { String::new() }
        fn base64_decode(&mut self, _i: String) -> Option<Vec<u8>> { None }
        fn aes256_gcm_decrypt(&mut self, _k: Vec<u8>, _n: Vec<u8>, _c: Vec<u8>, _a: Vec<u8>) -> Option<Vec<u8>> { None }
    }
    impl raven::plugin::host_http::Host for ProbeState {
        fn send(&mut self, _r: raven::plugin::types::HttpRequest) -> Result<raven::plugin::types::HttpResponse, raven::plugin::types::PluginError> {
            Err(raven::plugin::types::PluginError {
                code: raven::plugin::types::PluginErrorCode::Unsupported,
                detail: "unused".to_string(),
                retry_after_secs: None,
            })
        }
    }
    impl raven::plugin::host_session::Host for ProbeState {
        fn get_secret(&mut self, _k: String) -> Option<String> { None }
        fn put_secret(&mut self, _k: String, _v: String) -> Result<(), raven::plugin::types::PluginError> { Ok(()) }
        fn delete_secret(&mut self, _k: String) -> Result<(), raven::plugin::types::PluginError> { Ok(()) }
    }

    pub fn test_unwrap_media(wasm_bytes: &[u8], payload: &[u8]) -> (u32, bool, Vec<u8>, Option<String>) {
        let mut cfg = Config::new();
        cfg.wasm_component_model(true);
        let engine = Engine::new(&cfg).expect("engine");
        let component = Component::new(&engine, wasm_bytes).expect("component");
        let mut linker = Linker::new(&engine);
        wasmtime_wasi::p2::add_to_linker_sync(&mut linker).expect("wasi linker");
        SiteWorld::add_to_linker::<_, HasSelf<_>>(&mut linker, |s| s).expect("wit linker");
        let mut store = Store::new(
            &engine,
            ProbeState {
                wasi: WasiCtx::builder().build(),
                table: ResourceTable::new(),
            },
        );
        let inst = SiteWorld::instantiate(&mut store, &component, &linker).expect("instantiate");
        let probe = inst.raven_plugin_media().call_probe_media_bytes(&mut store).expect("probe");
        let should_buf = inst
            .raven_plugin_media()
            .call_should_buffer_media(&mut store, &payload[..8], Some(payload.len() as u64))
            .expect("should_buffer");
        let unwrapped = inst
            .raven_plugin_media()
            .call_unwrap_media(&mut store, payload)
            .expect("call unwrap")
            .expect("unwrap ok");
        (probe, should_buf, unwrapped.payload, unwrapped.content_type)
    }
}

#[test]
fn all_13_wp44_video_anime_plugins_pass_equivalence() {
    let host = WasmPluginHost::with_options(None, Some(Arc::new(Wp44MockHttp)), None)
        .expect("create plugin host");

    let mut rou_path = PathBuf::new();
    for id in ALL_13_SITES {
        let (path, size) = load_plugin(&host, id);
        eprintln!("wp44 {id}: {:.2} KB ({size} bytes)", size as f64 / 1024.0);
        if id == "rouvideo" {
            rou_path = path;
        }
    }

    // 1. r34v
    let d = host.descriptor("r34v").unwrap();
    assert_eq!(d.primary_kind, WitMediaKind::Video);
    assert_eq!(d.base_url, "https://rule34video.com");
    assert_eq!(host.call_get_auth_mode("r34v").unwrap(), AuthMode::WebviewCookie);
    let link = host.call_resolve_link("r34v", "https://rule34video.com/video/345678/raven-test/").unwrap().unwrap().unwrap();
    assert_eq!(link.target_id, "345678");
    let home = host.call_load_home("r34v", "all", None).unwrap().unwrap();
    assert_eq!(home.sections[0].items[0].id, "345678");
    let detail = host.call_load_video_detail("r34v", "https://rule34video.com/video/345678/raven-test/").unwrap().unwrap();
    assert_eq!(detail.streams.len(), 2);
    assert_eq!(detail.streams[0].quality_height, Some(1080));
    assert_eq!(detail.download_streams.len(), 1);
    let dir = host.call_load_directory("r34v", "categories", 1).unwrap().unwrap();
    assert_eq!(dir.entries[0].slug, "3d");

    // 2. iwara
    let d = host.descriptor("iwara").unwrap();
    assert_eq!(d.base_url, "https://www.iwara.tv");
    assert_eq!(host.call_get_auth_mode("iwara").unwrap(), AuthMode::Jwt);
    let link = host.call_resolve_link("iwara", "https://www.iwara.tv/video/abc123XYZ/raven-dance").unwrap().unwrap().unwrap();
    assert_eq!(link.target_id, "abc123XYZ");
    let home = host.call_load_home("iwara", "all", None).unwrap().unwrap();
    assert_eq!(home.sections[0].items[0].title, "Iwara Raven Dance");
    let detail = host.call_load_video_detail("iwara", "https://www.iwara.tv/video/abc123XYZ/raven-dance").unwrap().unwrap();
    assert_eq!(detail.streams.len(), 2);
    assert!(detail.streams[0].url.contains("source.mp4"));
    let comments = host.call_load_comments("iwara", "abc123XYZ", 1).unwrap().unwrap();
    assert_eq!(comments.comments[0].body, "Nice dance!");

    // 3. missav (mirror host + Base62 packed HLS)
    let d = host.descriptor("missav").unwrap();
    assert_eq!(d.base_url, "https://missav.ws");
    assert!(d.allowed_hosts.contains(&"missav.media".to_string()));
    let link = host.call_resolve_link("missav", "https://missav.media/cn/ssis-001").unwrap().unwrap().unwrap();
    assert_eq!(link.target_id, "ssis-001");
    assert_eq!(link.canonical_url, "https://missav.ws/ssis-001");
    let home = host.call_load_home("missav", "all", None).unwrap().unwrap();
    assert_eq!(home.sections[0].items[0].id, "ssis-001");
    let detail = host.call_load_video_detail("missav", "https://missav.media/cn/ssis-001").unwrap().unwrap();
    assert!(detail.streams.iter().any(|s| s.is_hls && s.url == "https://surrit.com/ssis-001/playlist.m3u8"));

    // 4. rouvideo (feed/detail + PNG trailing payload unwrap)
    let d = host.descriptor("rouvideo").unwrap();
    assert_eq!(d.base_url, "https://rou.video");
    assert!(d.capabilities.media_unwrap);
    let link = host.call_resolve_link("rouvideo", "https://rou.video/v/rvid123").unwrap().unwrap().unwrap();
    assert_eq!(link.target_id, "rvid123");
    let home = host.call_load_home("rouvideo", "all", None).unwrap().unwrap();
    assert_eq!(home.sections[0].items[0].id, "rvid123");
    let detail = host.call_load_video_detail("rouvideo", "https://rou.video/v/rvid123").unwrap().unwrap();
    assert!(detail.streams[0].is_hls);
    let m3u8_payload = b"#EXTM3U\n#EXT-X-VERSION:3\nsegment0.ts\n";
    let wrapped = build_png_with_trailing(m3u8_payload);
    let rou_bytes = std::fs::read(&rou_path).expect("read rouvideo wasm");
    let (probe, should_buf, unwrapped, ct) = rou_media_probe::test_unwrap_media(&rou_bytes, &wrapped);
    assert_eq!(probe, 8);
    assert!(should_buf);
    assert_eq!(unwrapped, m3u8_payload);
    assert_eq!(ct.as_deref(), Some("application/vnd.apple.mpegurl"));

    // 5. pornhub
    let d = host.descriptor("pornhub").unwrap();
    assert_eq!(d.base_url, "https://www.pornhub.com");
    let link = host.call_resolve_link("pornhub", "https://www.pornhub.com/view_video.php?viewkey=ph1234567890").unwrap().unwrap().unwrap();
    assert_eq!(link.target_id, "ph1234567890");
    let home = host.call_load_home("pornhub", "all", None).unwrap().unwrap();
    assert_eq!(home.sections[0].items[0].id, "ph1234567890");
    let detail = host.call_load_video_detail("pornhub", "https://www.pornhub.com/view_video.php?viewkey=ph1234567890").unwrap().unwrap();
    assert_eq!(detail.streams.len(), 2);
    assert!(detail.streams[0].is_hls);
    assert_eq!(detail.download_streams.len(), 1);

    // 6. hohoj
    let d = host.descriptor("hohoj").unwrap();
    assert_eq!(d.base_url, "https://hohoj.tv");
    let link = host.call_resolve_link("hohoj", "https://hohoj.tv/video?id=99001").unwrap().unwrap().unwrap();
    assert_eq!(link.target_id, "99001");
    let feed = host.call_load_feed("hohoj", &empty_req("home")).unwrap().unwrap();
    assert_eq!(feed.items[0].id, "99001");
    let detail = host.call_load_video_detail("hohoj", "https://hohoj.tv/video?id=99001").unwrap().unwrap();
    assert!(detail.streams[0].is_hls);

    // 7. leakgallery
    let d = host.descriptor("leakgallery").unwrap();
    assert_eq!(d.base_url, "https://leakgallery.com");
    let link = host.call_resolve_link("leakgallery", "https://leakgallery.com/demo-creator/sample-clip-4567").unwrap().unwrap().unwrap();
    assert_eq!(link.target_id, "4567");
    let feed = host.call_load_feed("leakgallery", &empty_req("home")).unwrap().unwrap();
    assert_eq!(feed.items[0].id, "4567");
    let detail = host.call_load_video_detail("leakgallery", "https://leakgallery.com/demo-creator/sample-clip-4567").unwrap().unwrap();
    assert_eq!(detail.streams[0].url, "https://cdn.leakgallery.com/v/4567.mp4");

    // 8. javmenu
    let d = host.descriptor("javmenu").unwrap();
    assert_eq!(d.base_url, "https://javmenu.com");
    let link = host.call_resolve_link("javmenu", "https://javmenu.com/zh/ABW-123").unwrap().unwrap().unwrap();
    assert_eq!(link.target_id, "ABW-123");
    let feed = host.call_load_feed("javmenu", &empty_req("censored")).unwrap().unwrap();
    assert_eq!(feed.items[0].id, "ABW-123");
    let detail = host.call_load_video_detail("javmenu", "https://javmenu.com/ABW-123").unwrap().unwrap();
    assert!(detail.streams[0].is_hls);

    // 9. cospie
    let d = host.descriptor("cospie").unwrap();
    assert_eq!(d.base_url, "https://cospie.xyz");
    let link = host.call_resolve_link("cospie", "https://cospie.xyz/watch/888").unwrap().unwrap().unwrap();
    assert_eq!(link.target_id, "888");
    let feed = host.call_load_feed("cospie", &empty_req("home")).unwrap().unwrap();
    assert_eq!(feed.items[0].id, "888");
    let detail = host.call_load_video_detail("cospie", "https://cospie.xyz/watch/888").unwrap().unwrap();
    assert_eq!(detail.streams[0].url, "https://cospie.xyz/s/888.mp4");

    // 10. jav_guru (canonical SiteId is "javguru")
    let d = host.descriptor("javguru").unwrap();
    assert_eq!(d.base_url, "https://jav.guru");
    let link = host.call_resolve_link("javguru", "https://jav.guru/77777/sample-code/").unwrap().unwrap().unwrap();
    assert_eq!(link.target_id, "77777");
    let feed = host.call_load_feed("javguru", &empty_req("latest")).unwrap().unwrap();
    assert_eq!(feed.items[0].id, "77777");
    let detail = host.call_load_video_detail("javguru", "https://jav.guru/77777/sample-code/").unwrap().unwrap();
    assert!(detail.streams[0].is_hls);

    // 11. xasiat
    let d = host.descriptor("xasiat").unwrap();
    assert_eq!(d.base_url, "https://www.xasiat.com");
    let link = host.call_resolve_link("xasiat", "https://www.xasiat.com/videos/5555/sample-asian/").unwrap().unwrap().unwrap();
    assert_eq!(link.target_id, "5555");
    let feed = host.call_load_feed("xasiat", &empty_req("latest-updates")).unwrap().unwrap();
    assert_eq!(feed.items[0].id, "5555");
    let detail = host.call_load_video_detail("xasiat", "https://www.xasiat.com/videos/5555/sample-asian/").unwrap().unwrap();
    assert_eq!(detail.streams[0].url, "https://www.xasiat.com/get_file/5555/720p.mp4");

    // 12. huazidm
    let d = host.descriptor("huazidm").unwrap();
    assert_eq!(d.base_url, "https://www.huazidm.com");
    let link = host.call_resolve_link("huazidm", "https://www.huazidm.com/anime/101?from=main&ep=1").unwrap().unwrap().unwrap();
    assert_eq!(link.target_id, "101:main:1");
    let feed = host.call_load_feed("huazidm", &empty_req("latest")).unwrap().unwrap();
    assert_eq!(feed.items[0].id, "101");
    let detail = host.call_load_video_detail("huazidm", "https://www.huazidm.com/anime/101").unwrap().unwrap();
    assert_eq!(detail.related.len(), 2);
    assert!(detail.streams[0].is_hls);

    // 13. mxfuns
    let d = host.descriptor("mxfuns").unwrap();
    assert_eq!(d.base_url, "https://www.mxfuns.com");
    let link = host.call_resolve_link("mxfuns", "https://www.mxfuns.com/anime/202/play/1/1.html").unwrap().unwrap().unwrap();
    assert_eq!(link.target_id, "202:1:1");
    let feed = host.call_load_feed("mxfuns", &empty_req("1")).unwrap().unwrap();
    assert_eq!(feed.items[0].id, "202");
    let detail = host.call_load_video_detail("mxfuns", "https://www.mxfuns.com/anime/202.html").unwrap().unwrap();
    assert_eq!(detail.related.len(), 2);
    assert_eq!(detail.streams[0].url, "https://as.cfhls.top/202/ep1.m3u8");
}
