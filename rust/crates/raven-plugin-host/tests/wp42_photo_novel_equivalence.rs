use std::path::PathBuf;
use std::process::Command;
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

    fn text(url: &str, body: &str) -> Result<HostHttpResponse, TransportError> {
        Ok(HostHttpResponse {
            status: 200,
            final_url: url.to_string(),
            headers: vec![("content-type".to_string(), "text/plain; charset=utf-8".to_string())],
            body: body.as_bytes().to_vec(),
        })
    }
}

impl PluginHttpTransport for RoutingMockHttp {
    fn send(&self, req: &HostHttpRequest) -> Result<HostHttpResponse, TransportError> {
        let u = req.url.as_str();

        // 1. 4khd
        if u.contains("www.4khd.com/content/101/sample-set.html") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1 class="entry-title">Sample Set - 4KHD</h1>
                  <div class="entry-content">
                    <img src="https://pic.4khd.com/4KHD-beautifulGirls/01.jpg" />
                    <img src="https://pic.4khd.com/4KHD-beautifulGirls/02.jpg" />
                  </div>
                  <a rel="tag">Cosplay</a>
                </body></html>"#,
            );
        }
        if u.contains("www.4khd.com") {
            return Self::html(
                u,
                r#"<html><body>
                  <li class="wp-block-post">
                    <figure><img src="https://i0.wp.com/pic.4khd.com/thumb.jpg" /></figure>
                    <h2 class="wp-block-post-title"><a href="https://www.4khd.com/content/101/sample-set.html">Sample 4KHD Set</a></h2>
                  </li>
                  <a class="next page-numbers" href="https://www.4khd.com/?query-3-page=2">Next</a>
                </body></html>"#,
            );
        }

        // 2. everia
        if u.contains("everia.club/2025/01/02/sample-everia/") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1 class="entry-title">Sample Everia Album</h1>
                  <div class="entry-content">
                    <figure><img src="https://img.fujibox.top/e1.jpg" /></figure>
                    <figure><img src="https://img.fujibox.top/e2.jpg" /></figure>
                  </div>
                </body></html>"#,
            );
        }
        if u.contains("everia.club") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="rt-holder">
                    <img class="rt-img-responsive" src="https://img.fujibox.top/thumb.jpg" />
                    <h3 class="entry-title"><a href="https://everia.club/2025/01/02/sample-everia/">Sample Everia Album</a></h3>
                  </div>
                </body></html>"#,
            );
        }

        // 3. 4kup
        if u.contains("4kup.net/sample-4kup/") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1 class="entry-title">Sample 4KUp Set</h1>
                  <div id="gallery">
                    <a class="thumb-photo" href="https://blogger.googleusercontent.com/img/orig1.jpg"><img src="https://blogger.googleusercontent.com/img/s200/t1.jpg" /></a>
                    <a class="thumb-photo" href="https://blogger.googleusercontent.com/img/orig2.jpg"><img src="https://blogger.googleusercontent.com/img/s200/t2.jpg" /></a>
                  </div>
                </body></html>"#,
            );
        }
        if u.contains("4kup.net") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="generate-columns-container">
                    <article>
                      <div class="post-thumbnail"><img src="https://blogger.googleusercontent.com/img/thumb.jpg" /></div>
                      <h2 class="entry-title"><a href="https://4kup.net/sample-4kup/">Sample 4KUp Set</a></h2>
                    </article>
                  </div>
                </body></html>"#,
            );
        }

        // 4. galleryepic
        if u.contains("galleryepic.com/en/cosplay/555") {
            return Self::html(
                u,
                r#"<html><head><meta property="og:image" content="https://static.galleryepic.xyz/image/11111111-1111-1111-1111-111111111111" /></head>
                <body>
                  <h1>Epic Cosplay</h1>
                  <a href="/en/coser/1/1">CoserA</a>
                  <a href="/en/character/2">CharB</a>
                  <script>self.__next_f.push([1,"{\"images\":[\"11111111-1111-1111-1111-111111111111\",\"22222222-2222-2222-2222-222222222222\"]}"])</script>
                </body></html>"#,
            );
        }
        if u.contains("galleryepic.com/en/cosers/") {
            return Self::html(
                u,
                r#"<html><body><a href="/en/coser/1/1">CoserA</a></body></html>"#,
            );
        }
        if u.contains("galleryepic.com") {
            return Self::html(
                u,
                r#"<html><body>
                  <a href="/en/cosplay/555">
                    <img src="https://static.galleryepic.xyz/image/11111111-1111-1111-1111-111111111111" />
                    <div><h3>Epic Cosplay</h3><p>Subtitle</p></div>
                    <p>42P / 4S</p>
                  </a>
                  <a href="/en/cosplays/2">2</a>
                </body></html>"#,
            );
        }

        // 5. cosplaytele
        if u.contains("cosplaytele.com/sample-tele/") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1 class="entry-title">Sample Tele Set</h1>
                  <div id="gallery-1">
                    <figure><img src="https://cosplaytele.com/wp-content/uploads/2025/01/1.jpg" /></figure>
                    <figure><img src="https://cosplaytele.com/wp-content/uploads/2025/01/2.jpg" /></figure>
                  </div>
                </body></html>"#,
            );
        }
        if u.contains("cosplaytele.com") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="col post-item">
                    <img class="wp-post-image" src="https://cosplaytele.com/wp-content/uploads/2025/01/thumb.jpg" />
                    <h5 class="post-title"><a href="https://cosplaytele.com/sample-tele/">Sample Tele Set</a></h5>
                  </div>
                </body></html>"#,
            );
        }

        // 6. foamgirl
        if u.contains("foamgirl.net/9876.html") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1>FoamGirl Sample</h1>
                  <div id="image_div">
                    <a class="imageclick-imgbox" href="https://cdn.foamgirl.net/wp-content/uploads/2025/01/1.jpg"><img src="https://cdn.foamgirl.net/wp-content/uploads/2025/01/1-thumb.jpg" /></a>
                    <a class="imageclick-imgbox" href="https://cdn.foamgirl.net/wp-content/uploads/2025/01/2.jpg"><img src="https://cdn.foamgirl.net/wp-content/uploads/2025/01/2-thumb.jpg" /></a>
                  </div>
                </body></html>"#,
            );
        }
        if u.contains("foamgirl.net") {
            return Self::html(
                u,
                r#"<html><body>
                  <ul id="index_ajax_list">
                    <li class="i_list">
                      <a class="thumb-srcbox"><figure><img data-original="https://cdn.foamgirl.net/wp-content/uploads/2025/01/t.jpg" /></figure></a>
                      <div class="case_info"><a class="meta-title" href="https://foamgirl.net/9876.html">FoamGirl Sample</a></div>
                    </li>
                  </ul>
                </body></html>"#,
            );
        }

        // 7. xxcosplay
        if u.contains("xxcosplay.com/albums/raven-cos") {
            return Self::html(
                u,
                r#"<html><head><meta property="og:image" content="https://media.xxcosplay.com/1.jpg" /></head>
                <body><main><article>
                  <header>
                    <h1>Raven XX Album</h1>
                    <a href="/artists/alice">Alice</a>
                    <a href="/tags/maid">Maid</a>
                  </header>
                  <div data-controller="lightbox">
                    <a data-src="https://media.xxcosplay.com/1.jpg"></a>
                    <a data-src="https://media.xxcosplay.com/2.jpg"></a>
                  </div>
                </article></main></body></html>"#,
            );
        }
        if u.contains("xxcosplay.com/artists") {
            return Self::html(
                u,
                r#"<html><body><main><article>
                  <a class="break-inside-avoid" href="/artists/alice"><p>Alice</p></a>
                </article></main></body></html>"#,
            );
        }
        if u.contains("xxcosplay.com") {
            return Self::html(
                u,
                r#"<html><body><main>
                  <a class="break-inside-avoid" href="/albums/raven-cos">
                    <img src="https://media.xxcosplay.com/thumb.jpg" />
                    <h3>Raven XX Album</h3>
                  </a>
                </main></body></html>"#,
            );
        }

        // 8. coswives
        if u.contains("coswives.com/post/wife-set") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1>CosWives Sample</h1>
                  <a class="post-hero-tag" href="/cosplayer/bob">Bob</a>
                  <script>self.__next_f.push([1,"\"imagesArray\":[\"https://media.coswives.com/collections/1.jpg\",\"https://coswives-cdn.b-cdn.net/collections/2.jpg\"]"])</script>
                </body></html>"#,
            );
        }
        if u.contains("coswives.com") {
            return Self::html(
                u,
                r#"<html><body>
                  <article class="post-card">
                    <a class="card-thumb-link" href="/post/wife-set"><img src="https://media.coswives.com/collections/thumb.jpg" /></a>
                    <a class="card-title" href="/post/wife-set">CosWives Sample</a>
                    <span class="card-tag">Featured</span>
                  </article>
                </body></html>"#,
            );
        }

        // 9. cosblay
        if u.contains("cosblay.com/4321.html") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1 class="entry-title">CosBlay Set</h1>
                  <div class="entry-content">
                    <img src="https://c1.cosblay.com/wp-content/uploads/2025/01/a.jpg" />
                    <img src="https://c1.cosblay.com/wp-content/uploads/2025/01/b.jpg" />
                  </div>
                </body></html>"#,
            );
        }
        if u.contains("cosblay.com") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="inside-article">
                    <div class="post-image"><img class="wp-post-image" src="https://c1.cosblay.com/wp-content/uploads/2025/01/t.jpg" /></div>
                    <h2 class="entry-title"><a href="https://cosblay.com/4321.html">CosBlay Set</a></h2>
                  </div>
                </body></html>"#,
            );
        }

        // 10. buondua
        if u.contains("buondua.com/sample-album-777") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1>BuonDua Sample (2 photos)</h1>
                  <div class="article-fulltext">
                    <img src="https://buondua.com/images/1.jpg" />
                    <img src="https://buondua.com/images/2.jpg" />
                  </div>
                  <div class="article-tags"><a href="/tag/cosplay">cosplay</a></div>
                </body></html>"#,
            );
        }
        if u.contains("buondua.com") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="items-row">
                    <h2><a href="https://buondua.com/sample-album-777">BuonDua Sample (2 photos)</a></h2>
                    <img src="https://buondua.com/images/thumb.jpg" />
                  </div>
                  <a href="/hot?start=20">Next</a>
                </body></html>"#,
            );
        }

        // 11. pixibb (multi-host!)
        if u.contains("cosplay.pixibb.com/sample-pixi/") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1>PixiBB Sample</h1>
                  <div class="entry-content">
                    <figure><img src="https://cosplay.pixibb.com/wp-content/uploads/1.jpg" /></figure>
                    <figure><img src="https://cosplay.pixibb.com/wp-content/uploads/2.jpg" /></figure>
                  </div>
                </body></html>"#,
            );
        }
        if u.contains("hub.pixibb.com/models/") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="featured__post-single">
                    <div class="post-thumb"><img src="https://hub.pixibb.com/m1.jpg" /></div>
                    <h3 class="post-title"><a href="https://hub.pixibb.com/model/hana/">Hana</a></h3>
                  </div>
                </body></html>"#,
            );
        }
        if u.contains("hub.pixibb.com") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="featured__post-single">
                    <div class="post-thumb"><img src="https://cosplay.pixibb.com/thumb.jpg" /></div>
                    <h3 class="post-title"><a href="https://cosplay.pixibb.com/sample-pixi/">PixiBB Sample</a></h3>
                  </div>
                </body></html>"#,
            );
        }

        // 12. copynovel (JSON API + TXT)
        if u.contains("api.copy2000.online/api/v3/books") {
            return Self::json(
                u,
                r#"{"code":200,"results":{"total":1,"offset":0,"list":[{"path_word":"raven-ln","name":"Raven CopyNovel","cover":"https://hi77-overseactic.mangafuna.xyz/cover.jpg","datetime_updated":"2026-01-01","theme":[{"path_word":"qihuan","name":"奇幻"}]}]}}"#,
            );
        }
        if u.contains("api.copy2000.online/api/v3/theme/book/count") {
            return Self::json(
                u,
                r#"{"code":200,"results":{"total":1,"offset":0,"list":[{"path_word":"qihuan","name":"奇幻","count":42}]}}"#,
            );
        }
        if u.contains("api.copy2000.online/api/v3/book/raven-ln/volumes") {
            return Self::json(
                u,
                r#"{"code":200,"results":{"list":[{"id":"v1","name":"第一卷","contents":[{"name":"序章","content_type":1,"start_lines":0,"end_lines":2},{"name":"第一章","content_type":1,"start_lines":2,"end_lines":4}]}]}}"#,
            );
        }
        if u.contains("api.copy2000.online/api/v3/book/raven-ln/volume/v1") {
            return Self::json(
                u,
                r#"{"code":200,"results":{"volume":{"id":"v1","name":"第一卷","txt_addr":"https://www.mangacopy.com/txt/v1.txt","prev":"","next":"v2","contents":[{"name":"序章","content_type":1,"start_lines":0,"end_lines":2},{"name":"第一章","content_type":1,"start_lines":2,"end_lines":4}]}}}"#,
            );
        }
        if u.contains("api.copy2000.online/api/v3/book/raven-ln") {
            return Self::json(
                u,
                r#"{"code":200,"results":{"book":{"path_word":"raven-ln","name":"Raven CopyNovel","cover":"https://hi77-overseactic.mangafuna.xyz/cover.jpg","brief":"A light novel summary.","author":[{"path_word":"auth1","name":"Test Author"}],"theme":[{"path_word":"qihuan","name":"奇幻"}]}}}"#,
            );
        }
        if u.contains("www.mangacopy.com/txt/v1.txt") {
            return Self::text(
                u,
                "Line one &amp; intro\nLine two\nChapter one line A\nChapter one line B",
            );
        }

        Err(TransportError::Network(format!("No mock route for {u}")))
    }
}

fn ensure_and_load(host: &WasmPluginHost, dir: &str, expected_id: &str) -> usize {
    let rust_root = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../..");
    let target_dir = rust_root.join("target/wasm-wp42");
    let wasm_path = target_dir.join(format!("wasm32-wasip2/release/{dir}.wasm"));
    if !wasm_path.exists() {
        let manifest = rust_root.join(format!("plugins/{dir}/Cargo.toml"));
        let status = Command::new("cargo")
            .args([
                "build",
                "--manifest-path",
                &manifest.to_string_lossy(),
                "--target",
                "wasm32-wasip2",
                "--release",
                "--target-dir",
                &target_dir.to_string_lossy(),
            ])
            .status()
            .expect("spawn cargo build");
        assert!(status.success(), "cargo build failed for {dir}");
    }
    let bytes = std::fs::read(&wasm_path)
        .unwrap_or_else(|e| panic!("missing built wasm {}: {e}", wasm_path.display()));
    assert!(
        bytes.len() < TARGET_PLUGIN_WASM_BYTES,
        "plugin {dir} exceeded 256KB budget: {} >= {TARGET_PLUGIN_WASM_BYTES}",
        bytes.len()
    );
    let summary = host.load_component(&bytes).expect("load component");
    assert_eq!(summary.id, expected_id);
    bytes.len()
}

fn req(section_id: &str) -> FeedRequest {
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
fn wp42_all_12_photo_and_novel_plugins_pass_equivalence() {
    let host = WasmPluginHost::with_options(None, Some(Arc::new(RoutingMockHttp)), None)
        .expect("create plugin host");

    let specs = [
        ("fourkhd", "4khd"),
        ("everia", "everia"),
        ("fourkup", "4kup"),
        ("galleryepic", "galleryepic"),
        ("cosplaytele", "cosplaytele"),
        ("foamgirl", "foamgirl"),
        ("xxcosplay", "xxcosplay"),
        ("coswives", "coswives"),
        ("cosblay", "cosblay"),
        ("buondua", "buondua"),
        ("pixibb", "pixibb"),
        ("copynovel", "copynovel"),
    ];
    for (dir, id) in specs {
        let size = ensure_and_load(&host, dir, id);
        eprintln!("wp42 {dir} ({id}): {:.2} KB ({size} bytes)", size as f64 / 1024.0);
    }

    // 1. 4khd
    assert_eq!(host.descriptor("4khd").unwrap().primary_kind, WitMediaKind::Photo);
    let l = host.call_resolve_link("4khd", "https://www.4khd.com/content/101/sample-set.html/2").unwrap().unwrap().unwrap();
    assert_eq!(l.target_id, "sample-set");
    assert_eq!(l.canonical_url, "https://www.4khd.com/content/101/sample-set.html");
    assert_eq!(host.call_load_home("4khd", "all", None).unwrap().unwrap().sections[0].items.len(), 1);
    assert_eq!(host.call_load_gallery_detail("4khd", "https://www.4khd.com/content/101/sample-set.html").unwrap().unwrap().pages.len(), 2);

    // 2. everia
    assert_eq!(host.descriptor("everia").unwrap().primary_kind, WitMediaKind::Photo);
    let l = host.call_resolve_link("everia", "https://everia.club/2025/01/02/sample-everia/2/").unwrap().unwrap().unwrap();
    assert_eq!(l.target_id, "sample-everia");
    assert_eq!(host.call_load_feed("everia", &req("latest")).unwrap().unwrap().items.len(), 1);
    assert_eq!(host.call_load_gallery_detail("everia", "https://everia.club/2025/01/02/sample-everia/").unwrap().unwrap().pages.len(), 2);

    // 3. 4kup
    assert_eq!(host.descriptor("4kup").unwrap().primary_kind, WitMediaKind::Photo);
    let l = host.call_resolve_link("4kup", "https://4kup.net/sample-4kup/3/").unwrap().unwrap().unwrap();
    assert_eq!(l.target_id, "sample-4kup");
    assert_eq!(host.call_load_home("4kup", "all", None).unwrap().unwrap().sections[0].items.len(), 1);
    let d = host.call_load_gallery_detail("4kup", "https://4kup.net/sample-4kup/").unwrap().unwrap();
    assert_eq!(d.pages.len(), 2);
    assert!(d.pages[0].page_url.contains("orig1.jpg"));

    // 4. galleryepic
    assert_eq!(host.descriptor("galleryepic").unwrap().primary_kind, WitMediaKind::Photo);
    let l = host.call_resolve_link("galleryepic", "https://galleryepic.com/en/cosplay/555/").unwrap().unwrap().unwrap();
    assert_eq!(l.target_id, "555");
    assert_eq!(host.call_load_feed("galleryepic", &req("latest")).unwrap().unwrap().items[0].page_count, Some(42));
    assert_eq!(host.call_load_gallery_detail("galleryepic", "https://galleryepic.com/en/cosplay/555").unwrap().unwrap().pages.len(), 2);
    assert_eq!(host.call_load_directory("galleryepic", "cosers", 1).unwrap().unwrap().entries[0].name, "CoserA");

    // 5. cosplaytele
    assert_eq!(host.descriptor("cosplaytele").unwrap().primary_kind, WitMediaKind::Photo);
    let l = host.call_resolve_link("cosplaytele", "https://cosplaytele.com/sample-tele/2/").unwrap().unwrap().unwrap();
    assert_eq!(l.target_id, "sample-tele");
    assert_eq!(host.call_load_home("cosplaytele", "all", None).unwrap().unwrap().sections[0].items.len(), 1);
    assert_eq!(host.call_load_gallery_detail("cosplaytele", "https://cosplaytele.com/sample-tele/").unwrap().unwrap().pages.len(), 2);

    // 6. foamgirl
    assert_eq!(host.descriptor("foamgirl").unwrap().primary_kind, WitMediaKind::Photo);
    let l = host.call_resolve_link("foamgirl", "https://foamgirl.net/9876_2.html").unwrap().unwrap().unwrap();
    assert_eq!(l.target_id, "9876");
    assert_eq!(l.canonical_url, "https://foamgirl.net/9876.html");
    assert_eq!(host.call_load_home("foamgirl", "all", None).unwrap().unwrap().sections[0].items.len(), 1);
    assert_eq!(host.call_load_gallery_detail("foamgirl", "https://foamgirl.net/9876.html").unwrap().unwrap().pages.len(), 2);

    // 7. xxcosplay
    assert_eq!(host.descriptor("xxcosplay").unwrap().primary_kind, WitMediaKind::Photo);
    let l = host.call_resolve_link("xxcosplay", "https://xxcosplay.com/albums/raven-cos").unwrap().unwrap().unwrap();
    assert_eq!(l.target_id, "raven-cos");
    assert_eq!(host.call_load_home("xxcosplay", "all", None).unwrap().unwrap().sections[0].items.len(), 1);
    let d = host.call_load_gallery_detail("xxcosplay", "https://xxcosplay.com/albums/raven-cos").unwrap().unwrap();
    assert_eq!(d.pages.len(), 2);
    assert_eq!(d.authors, vec!["Alice"]);
    assert_eq!(host.call_load_directory("xxcosplay", "artists", 1).unwrap().unwrap().entries[0].name, "Alice");

    // 8. coswives
    assert_eq!(host.descriptor("coswives").unwrap().primary_kind, WitMediaKind::Photo);
    let l = host.call_resolve_link("coswives", "https://coswives.com/post/wife-set").unwrap().unwrap().unwrap();
    assert_eq!(l.target_id, "wife-set");
    assert_eq!(host.call_load_home("coswives", "all", None).unwrap().unwrap().sections[0].items.len(), 1);
    assert_eq!(host.call_load_gallery_detail("coswives", "https://coswives.com/post/wife-set").unwrap().unwrap().pages.len(), 2);

    // 9. cosblay
    assert_eq!(host.descriptor("cosblay").unwrap().primary_kind, WitMediaKind::Photo);
    let l = host.call_resolve_link("cosblay", "https://cosblay.com/4321.html/2").unwrap().unwrap().unwrap();
    assert_eq!(l.target_id, "4321");
    assert_eq!(host.call_load_home("cosblay", "all", None).unwrap().unwrap().sections[0].items.len(), 1);
    assert_eq!(host.call_load_gallery_detail("cosblay", "https://cosblay.com/4321.html").unwrap().unwrap().pages.len(), 2);

    // 10. buondua
    assert_eq!(host.descriptor("buondua").unwrap().primary_kind, WitMediaKind::Photo);
    let l = host.call_resolve_link("buondua", "https://buondua.com/sample-album-777").unwrap().unwrap().unwrap();
    assert_eq!(l.target_id, "777");
    let f = host.call_load_feed("buondua", &req("hot")).unwrap().unwrap();
    assert_eq!(f.items.len(), 1);
    assert!(f.has_next);
    assert_eq!(host.call_load_gallery_detail("buondua", "https://buondua.com/sample-album-777").unwrap().unwrap().pages.len(), 2);

    // 11. pixibb (multi-host!)
    let p_desc = host.descriptor("pixibb").unwrap();
    assert_eq!(p_desc.primary_kind, WitMediaKind::Photo);
    assert!(p_desc.allowed_hosts.contains(&"www.pixieugirls.com".to_string()));
    let l1 = host.call_resolve_link("pixibb", "https://cosplay.pixibb.com/sample-pixi/").unwrap().unwrap().unwrap();
    assert_eq!(l1.target_id, "cosplay.pixibb.com:sample-pixi");
    assert_eq!(l1.kind, WitMediaKind::Photo);
    let l2 = host.call_resolve_link("pixibb", "https://sexy.pixibb.com/demo/videos/").unwrap().unwrap().unwrap();
    assert_eq!(l2.kind, WitMediaKind::Video);
    assert_eq!(host.call_load_home("pixibb", "all", None).unwrap().unwrap().sections[0].items.len(), 1);
    assert_eq!(host.call_load_gallery_detail("pixibb", "https://cosplay.pixibb.com/sample-pixi/").unwrap().unwrap().pages.len(), 2);
    assert_eq!(host.call_load_directory("pixibb", "models", 1).unwrap().unwrap().entries[0].name, "Hana");

    // 12. copynovel
    let c_desc = host.descriptor("copynovel").unwrap();
    assert_eq!(c_desc.primary_kind, WitMediaKind::Novel);
    assert_eq!(c_desc.account_bucket, "mangacopy");
    assert_eq!(host.call_get_auth_mode("copynovel").unwrap(), AuthMode::Jwt);
    let l = host.call_resolve_link("copynovel", "https://www.mangacopy.com/book/raven-ln/volume/v1-e0").unwrap().unwrap().unwrap();
    assert_eq!(l.target_id, "raven-ln");
    let c_home = host.call_load_home("copynovel", "all", None).unwrap().unwrap();
    assert_eq!(c_home.sections[0].items[0].title, "Raven CopyNovel");
    let c_detail = host.call_load_novel_detail("copynovel", "https://www.mangacopy.com/book/raven-ln").unwrap().unwrap();
    assert_eq!(c_detail.volumes.len(), 1);
    assert_eq!(c_detail.volumes[0].chapters.len(), 2);
    let c_chap = host.call_load_novel_chapter("copynovel", "https://www.mangacopy.com/book/raven-ln/volume/v1-e0").unwrap().unwrap();
    assert_eq!(c_chap.paragraphs, vec!["Line one & intro", "Line two"]);
    assert_eq!(c_chap.next_chapter_id.as_deref(), Some("v1-e1"));
    assert_eq!(host.call_load_directory("copynovel", "themes", 1).unwrap().unwrap().entries[0].slug, "qihuan");
}
