use std::path::PathBuf;
use std::process::Command;
use std::sync::Arc;

use raven_plugin_host::{
    AuthMode, FeedRequest, HostHttpRequest, HostHttpResponse, PluginHttpTransport,
    TransportError, WasmPluginHost, WitMediaKind, TARGET_PLUGIN_WASM_BYTES,
};

struct Wp43MockHttp;

impl Wp43MockHttp {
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

    fn bin(url: &str, bytes: Vec<u8>) -> Result<HostHttpResponse, TransportError> {
        Ok(HostHttpResponse {
            status: 200,
            final_url: url.to_string(),
            headers: vec![("content-type".to_string(), "application/octet-stream".to_string())],
            body: bytes,
        })
    }
}

impl PluginHttpTransport for Wp43MockHttp {
    fn send(&self, req: &HostHttpRequest) -> Result<HostHttpResponse, TransportError> {
        let u = req.url.as_str();

        // --- 1. exhentai ---
        if u.contains("exhentai.org/g/77777/deadbeef12") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1 id="gn">ExRaven Gallery EN</h1>
                  <h1 id="gj">里站渡鸦图集</h1>
                  <div id="gdn"><a>exuploader</a></div>
                  <div id="gdd"><table><tr><td class="gdt1">Length:</td><td class="gdt2">2 pages</td></tr></table></div>
                  <div id="taglist"><table><tr><td><a href="/tag/artist:exraven">exraven</a></td></tr></table></div>
                  <div id="gdt">
                    <a href="https://exhentai.org/s/aa11bb22cc/77777-1"><img src="https://exhentai.org/t/aa/11/1.jpg" /></a>
                    <a href="https://exhentai.org/s/dd33ee44ff/77777-2"><img src="https://exhentai.org/t/dd/33/2.jpg" /></a>
                  </div>
                </body></html>"#,
            );
        }
        if u.contains("exhentai.org/s/aa11bb22cc/77777-1") {
            return Self::html(
                u,
                r#"<html><body>
                  <img id="img" src="https://hath.network/h/expage1.jpg" />
                  <a href="https://exhentai.org/fullimg/77777/1/orig.png">Download original</a>
                  <a onclick="return nl('123-456')">Reload</a>
                </body></html>"#,
            );
        }
        if u.contains("exhentai.org") {
            return Self::html(
                u,
                r#"<html><body>
                  <table class="itg gltc">
                    <tr>
                      <td class="gl1c"><div class="cn">Doujinshi</div></td>
                      <td class="gl2c"><div class="glthumb"><img src="https://exhentai.org/t/77/77/cover.jpg" /></div></td>
                      <td class="gl3c glname"><a href="https://exhentai.org/g/77777/deadbeef12/"><div class="glink">ExRaven Gallery EN</div><div class="gt" title="artist:exraven">exraven</div></a></td>
                      <td class="gl4c"><div>2 pages</div></td>
                    </tr>
                  </table>
                  <a id="dnext" href="https://exhentai.org/?next=77776">Next</a>
                </body></html>"#,
            );
        }

        // --- 2. nhentai ---
        if u.contains("nhentai.net/api/v2/cdn") {
            return Self::json(
                u,
                r#"{"image_servers":["https://i1.nhentai.net"],"thumb_servers":["https://t1.nhentai.net"]}"#,
            );
        }
        if u.contains("nhentai.net/api/v2/galleries/555123") {
            return Self::json(
                u,
                r#"{
                  "id": 555123,
                  "media_id": "999888",
                  "english_title": "NH Sample Gallery",
                  "japanese_title": "NH サンプル",
                  "thumbnail": {"path": "galleries/999888/thumb.jpg.jpg"},
                  "num_pages": 2,
                  "pages": [
                    {"number": 1, "path": "galleries/999888/1.webp"},
                    {"number": 2, "path": "galleries/999888/2.jpg"}
                  ],
                  "tags": [
                    {"type": "artist", "name": "raven_art"},
                    {"type": "language", "name": "chinese"}
                  ]
                }"#,
            );
        }
        if u.contains("nhentai.net/api/v2/galleries") || u.contains("nhentai.net/api/v2/search") {
            return Self::json(
                u,
                r#"{
                  "num_pages": 3,
                  "result": [{
                    "id": 555123,
                    "media_id": "999888",
                    "english_title": "NH Sample Gallery",
                    "thumbnail": {"path": "galleries/999888/thumb.jpg"},
                    "num_pages": 2,
                    "tags": [{"type": "tag", "name": "full color"}]
                  }]
                }"#,
            );
        }

        // --- 3. hitomi ---
        if u.contains("ltn.gold-usergeneratedcontent.net/gg.js") {
            return Self::html(
                u,
                "var o = 0; function gg() { return { b: '1700000000/', s: function(h){} }; }",
            );
        }
        if u.contains("ltn.gold-usergeneratedcontent.net/index-") {
            let mut bytes = Vec::new();
            bytes.extend_from_slice(&2880123u32.to_be_bytes());
            return Self::bin(u, bytes);
        }
        if u.contains("ltn.gold-usergeneratedcontent.net/galleries/2880123.js") {
            let hash = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abc12f";
            return Self::html(
                u,
                &format!(
                    r#"var galleryinfo = {{"id":"2880123","title":"Hitomi Raven Sample","japanese_title":"ヒトミ渡鸦","type":"doujinshi","language":"chinese","artists":[{{"artist":"hitomi_artist"}}],"tags":[{{"tag":"color","female":1}}],"files":[{{"hash":"{hash}","width":1000,"height":1400}},{{"hash":"{hash}","width":1000,"height":1400}}]}};"#
                ),
            );
        }

        // --- 4. wnacg ---
        if u.contains("wnacg.com/photos-slide-aid-9001.html") {
            return Self::html(
                u,
                r#"<script>mReader.initData({ "page_url": ["//img2.wnimg1.ru/data/9001/01.jpg", "//img5.wnimg1.ru/data/9001/02.jpg", "/themes/weitu/images/bg/shoucang.jpg"] });</script>"#,
            );
        }
        if u.contains("wnacg.com/photos-index-aid-9001.html") {
            return Self::html(
                u,
                r#"<html><body>
                  <h2>WNACG Raven Gallery</h2>
                  <div class="uwthumb"><img src="//t2.wnimg1.ru/data/9001/cover.jpg" /></div>
                  <div class="uwuinfo"><p>wn_uploader</p></div>
                  <div class="addtags"><a class="tagshow">全彩</a></div>
                  <a href="/photos-slide-aid-9001.html">Slide Mode</a>
                </body></html>"#,
            );
        }
        if u.contains("wnacg.com/albums-index-page-") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="gallary_item">
                    <div class="title"><a href="/photos-index-aid-9001.html">WNACG Raven Gallery</a></div>
                    <img src="//t2.wnimg1.ru/data/9001/cover.jpg" />
                    <div class="info_col">2張圖片 2026-12-01</div>
                  </div>
                  <div class="paginator"><span class="thispage">1</span><a href="/albums-index-page-2.html">2</a></div>
                </body></html>"#,
            );
        }

        // --- 5. mangacopy ---
        if u.contains("api.copy202601.com/api/v3/comics") {
            return Self::json(
                u,
                r#"{"code":200,"results":{"total":1,"list":[{"name":"Copy Raven","path_word":"copy-raven","cover":"https://mangafunb.fun/copy.jpg","datetime_updated":"2026-12-01","author":[{"name":"CopyAuthor"}],"theme":[{"name":"冒险"}]}]}}"#,
            );
        }
        if u.contains("api.copy202601.com/api/v3/comic2/copy-raven") {
            return Self::json(
                u,
                r#"{"code":200,"results":{"comic":{"name":"Copy Raven","path_word":"copy-raven","cover":"https://mangafunb.fun/copy.jpg","brief":"Copy summary","status":{"display":"已完结"},"author":[{"name":"CopyAuthor"}],"theme":[{"name":"冒险"}]}}}"#,
            );
        }
        if u.contains("api.copy202601.com/api/v3/comic/copy-raven/group/default/chapters") {
            return Self::json(
                u,
                r#"{"code":200,"results":{"total":2,"offset":0,"list":[{"uuid":"ch-uuid-1","name":"第1话","datetime_created":"2026-12-01"},{"uuid":"ch-uuid-2","name":"第2话","datetime_created":"2026-12-02"}]}}"#,
            );
        }
        if u.contains("api.copy202601.com/api/v3/comic/copy-raven/chapter2/ch-uuid-1") {
            return Self::json(
                u,
                r#"{"code":200,"results":{"chapter":{"name":"第1话","contents":[{"url":"https://mangafunb.fun/p2.webp"},{"url":"https://mangafunb.fun/p1.webp"}],"words":[1,0]}}}"#,
            );
        }

        // --- 6. relamanhua ---
        if u.contains("mapi.hotmangasg.com/api/v3/comics") {
            return Self::json(
                u,
                r#"{"code":200,"results":{"total":1,"list":[{"name":"Rela Raven","path_word":"rela-raven","cover":"https://mangafunc.fun/rela.jpg","datetime_updated":"2026-12-01"}]}}"#,
            );
        }
        if u.contains("mapi.hotmangasg.com/api/v3/comic2/rela-raven") {
            return Self::json(
                u,
                r#"{"code":200,"results":{"comic":{"name":"Rela Raven","path_word":"rela-raven","cover":"https://mangafunc.fun/rela.jpg","brief":"Rela brief","status":{"display":"连载中"},"author":[{"name":"RelaAuthor"}],"theme":[{"name":"恋爱"}]}}}"#,
            );
        }
        if u.contains("mapi.hotmangasg.com/api/v3/comic/rela-raven/group/default/chapters") {
            return Self::json(
                u,
                r#"{"code":200,"results":{"total":1,"list":[{"uuid":"rela-ch-1","name":"第1话"}]}}"#,
            );
        }
        if u.contains("mapi.hotmangasg.com/api/v3/comic/rela-raven/chapter/rela-ch-1") {
            return Self::json(
                u,
                r#"{"code":200,"results":{"chapter":{"name":"第1话","contents":[{"url":"https://mangafunc.fun/r1.webp"}]}}}"#,
            );
        }

        // --- 7. manwa2 ---
        if u.contains("manwauu.cc/api/cate") {
            return Self::json(
                u,
                r#"{"code":200,"data":{"total":1,"list":[{"id":404,"title":"Manwa Raven","pic":"/cover/404.jpg","tags":"热血,校园","status":1}]}}"#,
            );
        }
        if u.contains("manwauu.cc/api/comic/404/chapters") {
            return Self::json(
                u,
                r#"{"code":200,"data":[{"id":4041,"title":"第1话","updateTime":"2026-12-01"}]}"#,
            );
        }
        if u.contains("manwauu.cc/api/comic/404") {
            return Self::json(
                u,
                r#"{"code":200,"data":{"id":404,"title":"Manwa Raven","cover":"/cover/404.jpg","author":"MWAuthor","tags":"热血","status":1,"intro":"Manwa intro"}}"#,
            );
        }
        if u.contains("manwauu.cc/api/comic/image/4041") {
            return Self::json(
                u,
                r#"{"code":200,"data":{"images":[{"url":"/en_images/4041/01.webp"},{"url":"/en_images/4041/02.webp"}]}}"#,
            );
        }

        // --- 8. baozimh ---
        if u.contains("tw.webmota.com/api/bzmhq/amp_comic_list") {
            return Self::json(
                u,
                r#"{"items":[{"comic_id":"bz-raven","name":"Baozi Raven","topic_img":"bz-raven.jpg","author":"BZAuthor","type_names":["玄幻"]}],"next":"2"}"#,
            );
        }
        if u.contains("tw.webmota.com/comic/bz-raven") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1 class="comics-detail__title">Baozi Raven</h1>
                  <h2 class="comics-detail__author">BZAuthor</h2>
                  <p class="comics-detail__desc">Baozi description</p>
                  <div class="tag-list"><span class="tag">连载中</span><span class="tag">玄幻</span></div>
                  <div id="chapter-items">
                    <div class="comics-chapters"><a href="/comic/chapter/bz-raven/0_0.html">第1话</a></div>
                  </div>
                </body></html>"#,
            );
        }
        if u.contains("tw.webmota.com/comic/chapter/bz-raven/0_0.html") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="chapter-img">
                    <img class="comic-contain__item" data-src="https://s1.bzcdn.net/bz-raven/1.jpg" />
                    <img class="comic-contain__item" src="https://s2.bzcdn.net/bz-raven/2.jpg" />
                  </div>
                </body></html>"#,
            );
        }

        // --- 9. hipmh ---
        if u.contains("hipapi1.s3file.top/v1/mangas") {
            return Self::json(
                u,
                r#"{"code":200,"data":{"total_pages":2,"items":[{"mid":"bTo100-raven","title":"HipMH Raven","vertical_image_url":"cov/100.jpg","tags":[{"name":"冒險"}]}]}}"#,
            );
        }
        if u.contains("m.hipmh.com/works/bTo100-raven") {
            return Self::html(
                u,
                r#"<html><head><meta property="og:title" content="HipMH Raven" /><meta property="og:image" content="cov/100.jpg" /></head><body>
                  <div id="chapters-config" data-mid="bTo100"></div>
                  <a href="/author/hip-author">HipAuthor</a>
                  <div id="d-tab-info"><a href="/genre/adv">冒險</a></div>
                  <div id="d-info-content"><p>HipMH synopsis</p></div>
                </body></html>"#,
            );
        }
        if u.contains("hipapi1.s3file.top/v1/manga/chapters") {
            return Self::json(
                u,
                r#"{"code":200,"data":{"page":1,"total_pages":1,"items":[{"hid":"hid-001","title":"第1話"}]}}"#,
            );
        }
        if u.contains("hipapi1.s3file.top/v2/chapter") {
            return Self::json(
                u,
                r#"{"code":200,"data":{"chapter_title":"第1話","line":2,"images":["/imgs/01.webp","/imgs/02.webp"]}}"#,
            );
        }

        // --- 10. guazimanhua ---
        if u.contains("www.guazimanhua.com/category.php") {
            return Self::html(
                u,
                r#"<html><body>
                  <div class="comic-card">
                    <a href="/comic.php?id=808" title="Guazi Raven"><img data-src="https://img.guazicdn.com/cover/808.jpg" /><h3 class="title">Guazi Raven</h3></a>
                  </div>
                  <a href="/category.php?sort=update&page=2">下一页</a>
                </body></html>"#,
            );
        }
        if u.contains("www.guazimanhua.com/comic.php?id=808") {
            return Self::html(
                u,
                r#"<html><body>
                  <h1>Guazi Raven</h1>
                  <p class="comic-intro">Guazi intro</p>
                  <div class="author"><a href="/author/1">GZAuthor</a></div>
                  <a href="/chapter.php?id=80801">第1话</a>
                </body></html>"#,
            );
        }
        if u.contains("www.guazimanhua.com/chapter.php?id=80801") {
            return Self::html(
                u,
                r#"<html><head><title>Guazi Raven 第1话漫画在线阅读</title></head><body>
                  <div class="comic-page-stream">
                    <img class="reading-image" data-src="https://img.guazicdn.com/th/comics/chapters/808/01.jpg" />
                    <img class="reading-image" src="https://img.guazicdn.com/th/comics/chapters/808/02.jpg" />
                  </div>
                </body></html>"#,
            );
        }

        Err(TransportError::Network(format!("No WP-4.3 mock route for {u}")))
    }
}

fn load_wp43(host: &WasmPluginHost, id: &str) -> usize {
    let manifest_dir = PathBuf::from(env!("CARGO_MANIFEST_DIR"));
    let target_dir = manifest_dir.join("../../target/wasm-wp43");
    let wasm_path = target_dir.join(format!("wasm32-wasip2/release/{id}.wasm"));
    if !wasm_path.exists() {
        let status = Command::new("cargo")
            .args([
                "build",
                "--manifest-path",
                &manifest_dir
                    .join(format!("../../plugins/{id}/Cargo.toml"))
                    .to_string_lossy(),
                "--target",
                "wasm32-wasip2",
                "--release",
                "--target-dir",
                &target_dir.to_string_lossy(),
            ])
            .status()
            .expect("spawn cargo build");
        assert!(status.success(), "failed to build {id}");
    }
    let bytes = std::fs::read(&wasm_path)
        .unwrap_or_else(|e| panic!("missing wasm {}: {e}", wasm_path.display()));
    assert!(
        bytes.len() < TARGET_PLUGIN_WASM_BYTES,
        "plugin {id} exceeded 256 KB budget: {} >= {TARGET_PLUGIN_WASM_BYTES}",
        bytes.len()
    );
    let summary = host.load_component(&bytes).expect("load component");
    assert_eq!(summary.id, id);
    bytes.len()
}

fn empty_req(section_id: &str) -> FeedRequest {
    FeedRequest {
        section_id: section_id.to_string(),
        query: None,
        sort: "newest".to_string(),
        page: 1,
        language: "all".to_string(),
        media_kind: None,
        filters: vec![],
    }
}

#[test]
fn wp43_all_10_comic_and_serial_plugins_pass_equivalence() {
    let host = WasmPluginHost::with_options(None, Some(Arc::new(Wp43MockHttp)), None)
        .expect("create plugin host");

    for id in [
        "exhentai",
        "nhentai",
        "hitomi",
        "wnacg",
        "mangacopy",
        "relamanhua",
        "manwa2",
        "baozimh",
        "hipmh",
        "guazimanhua",
    ] {
        let size = load_wp43(&host, id);
        eprintln!("wp43 {id}: {:.2} KB ({size} bytes)", size as f64 / 1024.0);
    }

    // 1. exhentai
    let ex_desc = host.descriptor("exhentai").unwrap();
    assert_eq!(ex_desc.primary_kind, WitMediaKind::Comic);
    assert_eq!(ex_desc.account_bucket, "ehentai");
    assert_eq!(host.call_get_auth_mode("exhentai").unwrap(), AuthMode::WebviewCookie);
    assert!(host
        .call_default_cookies("exhentai", "exhentai.org")
        .unwrap()
        .iter()
        .any(|(k, v)| k == "nw" && v == "1"));
    assert_eq!(
        host.call_resolve_link("exhentai", "https://exhentai.org/g/77777/deadbeef12/")
            .unwrap()
            .unwrap()
            .unwrap()
            .target_id,
        "77777/deadbeef12"
    );
    let ex_home = host.call_load_home("exhentai", "all", None).unwrap().unwrap();
    assert_eq!(ex_home.sections[0].items[0].id, "77777/deadbeef12");
    assert!(ex_home.sections[0].items[0].cover_url.starts_with("https://ehgt.org/"));
    let ex_detail = host
        .call_load_gallery_detail("exhentai", "https://exhentai.org/g/77777/deadbeef12/")
        .unwrap()
        .unwrap();
    assert_eq!(ex_detail.pages.len(), 2);
    let ex_orig = host
        .call_load_gallery_page("exhentai", "https://exhentai.org/s/aa11bb22cc/77777-1", true, false)
        .unwrap()
        .unwrap();
    assert_eq!(ex_orig.image_url, "https://exhentai.org/fullimg/77777/1/orig.png");
    assert!(host
        .call_reload_url_on_error("exhentai", "https://exhentai.org/s/aa11bb22cc/77777-1", 403)
        .unwrap()
        .as_deref()
        .is_some_and(|u| u.contains("nl=reload")));

    // 2. nhentai
    let nh_desc = host.descriptor("nhentai").unwrap();
    assert_eq!(nh_desc.primary_kind, WitMediaKind::Comic);
    assert_eq!(
        host.call_resolve_link("nhentai", "https://nhentai.net/g/555123/")
            .unwrap()
            .unwrap()
            .unwrap()
            .target_id,
        "555123"
    );
    let nh_home = host.call_load_home("nhentai", "all", None).unwrap().unwrap();
    assert_eq!(nh_home.sections[0].items[0].id, "555123");
    let nh_detail = host
        .call_load_gallery_detail("nhentai", "https://nhentai.net/g/555123/")
        .unwrap()
        .unwrap();
    assert_eq!(nh_detail.pages.len(), 2);
    assert!(nh_detail.item.tags.iter().any(|t| t == "artist:raven_art"));
    let nh_page = host
        .call_load_gallery_page("nhentai", "https://nhentai.net/g/555123/1/", false, false)
        .unwrap()
        .unwrap();
    assert_eq!(nh_page.image_url, "https://i1.nhentai.net/galleries/999888/1.webp");

    // 3. hitomi
    let hi_desc = host.descriptor("hitomi").unwrap();
    assert_eq!(hi_desc.primary_kind, WitMediaKind::Comic);
    assert_eq!(
        host.call_resolve_link("hitomi", "https://hitomi.la/galleries/2880123.html")
            .unwrap()
            .unwrap()
            .unwrap()
            .target_id,
        "2880123"
    );
    let hi_home = host.call_load_home("hitomi", "all", None).unwrap().unwrap();
    assert_eq!(hi_home.sections[0].items[0].id, "2880123");
    let hi_detail = host
        .call_load_gallery_detail("hitomi", "https://hitomi.la/galleries/2880123.html")
        .unwrap()
        .unwrap();
    assert_eq!(hi_detail.pages.len(), 2);
    assert!(hi_detail.item.tags.iter().any(|t| t == "female:color"));
    let hi_page = host
        .call_load_gallery_page("hitomi", "https://hitomi.la/reader/2880123.html#1", false, false)
        .unwrap()
        .unwrap();
    assert!(hi_page.image_url.contains("gold-usergeneratedcontent.net/"));

    // 4. wnacg
    let wn_desc = host.descriptor("wnacg").unwrap();
    assert_eq!(wn_desc.primary_kind, WitMediaKind::Comic);
    assert_eq!(
        host.call_resolve_link("wnacg", "https://www.wnacg.com/photos-index-aid-9001.html")
            .unwrap()
            .unwrap()
            .unwrap()
            .target_id,
        "9001"
    );
    let wn_home = host.call_load_home("wnacg", "all", None).unwrap().unwrap();
    assert_eq!(wn_home.sections[0].items[0].id, "9001");
    let wn_detail = host
        .call_load_gallery_detail("wnacg", "https://www.wnacg.com/photos-index-aid-9001.html")
        .unwrap()
        .unwrap();
    assert_eq!(wn_detail.pages.len(), 2);
    let wn_page = host
        .call_load_gallery_page("wnacg", "https://www.wnacg.com/photos-slide-aid-9001.html#2", false, false)
        .unwrap()
        .unwrap();
    assert_eq!(wn_page.image_url, "https://img5.wnimg1.ru/data/9001/02.jpg");

    // 5. mangacopy
    let mc_desc = host.descriptor("mangacopy").unwrap();
    assert_eq!(mc_desc.primary_kind, WitMediaKind::SerialComic);
    assert_eq!(mc_desc.account_bucket, "mangacopy");
    assert_eq!(host.call_get_auth_mode("mangacopy").unwrap(), AuthMode::Jwt);
    let mc_home = host.call_load_home("mangacopy", "all", None).unwrap().unwrap();
    assert_eq!(mc_home.sections[0].items[0].id, "copy-raven");
    let mc_series = host
        .call_load_series("mangacopy", "https://www.mangacopy.com/comic/copy-raven")
        .unwrap()
        .unwrap();
    assert_eq!(mc_series.chapters.len(), 2);
    assert!(mc_series.is_completed);
    let mc_ch = host
        .call_load_gallery_detail(
            "mangacopy",
            "https://www.mangacopy.com/comic/copy-raven/chapter/ch-uuid-1",
        )
        .unwrap()
        .unwrap();
    assert_eq!(mc_ch.pages.len(), 2);
    // `words: [1, 0]` reorders p2, p1 -> p1, p2
    assert_eq!(mc_ch.pages[0].thumbnail_url.as_deref(), Some("https://mangafunb.fun/p1.webp"));

    // 6. relamanhua
    let rm_desc = host.descriptor("relamanhua").unwrap();
    assert_eq!(rm_desc.primary_kind, WitMediaKind::SerialComic);
    assert_eq!(host.call_get_auth_mode("relamanhua").unwrap(), AuthMode::WebviewCookie);
    let rm_home = host.call_load_home("relamanhua", "all", None).unwrap().unwrap();
    assert_eq!(rm_home.sections[0].items[0].id, "rela-raven");
    let rm_series = host
        .call_load_series("relamanhua", "https://m.relamanhua.org/v2h5/details/comic/rela-raven")
        .unwrap()
        .unwrap();
    assert_eq!(rm_series.chapters.len(), 1);
    let rm_ch = host
        .call_load_gallery_page(
            "relamanhua",
            "https://m.relamanhua.org/v2h5/comicContent/rela-raven/rela-ch-1#1",
            false,
            false,
        )
        .unwrap()
        .unwrap();
    assert_eq!(rm_ch.image_url, "https://mangafunc.fun/r1.webp");

    // 7. manwa2
    let mw_desc = host.descriptor("manwa2").unwrap();
    assert_eq!(mw_desc.primary_kind, WitMediaKind::SerialComic);
    let mw_home = host.call_load_home("manwa2", "all", None).unwrap().unwrap();
    assert_eq!(mw_home.sections[0].items[0].id, "404");
    let mw_series = host
        .call_load_series("manwa2", "https://manwauu.cc/comic/404")
        .unwrap()
        .unwrap();
    assert_eq!(mw_series.chapters.len(), 1);
    let mw_page = host
        .call_load_gallery_page("manwa2", "https://manwauu.cc/comic/404/4041#1", false, false)
        .unwrap()
        .unwrap();
    assert!(mw_page.image_url.starts_with("https://tu.mwzu.cc/en_images/"));
    assert!(mw_desc.capabilities.media_unwrap);

    // 8. baozimh
    let bz_desc = host.descriptor("baozimh").unwrap();
    assert_eq!(bz_desc.primary_kind, WitMediaKind::SerialComic);
    let bz_feed = host.call_load_feed("baozimh", &empty_req("popular")).unwrap().unwrap();
    assert_eq!(bz_feed.items[0].id, "bz-raven");
    let bz_series = host
        .call_load_series("baozimh", "https://tw.webmota.com/comic/bz-raven")
        .unwrap()
        .unwrap();
    assert_eq!(bz_series.chapters.len(), 1);
    let bz_ch = host
        .call_load_gallery_detail("baozimh", "https://tw.webmota.com/comic/chapter/bz-raven/0_0.html")
        .unwrap()
        .unwrap();
    assert_eq!(bz_ch.pages.len(), 2);

    // 9. hipmh
    let hp_desc = host.descriptor("hipmh").unwrap();
    assert_eq!(hp_desc.primary_kind, WitMediaKind::SerialComic);
    let hp_home = host.call_load_home("hipmh", "all", None).unwrap().unwrap();
    assert_eq!(hp_home.sections[0].items[0].id, "bTo100-raven");
    let hp_series = host
        .call_load_series("hipmh", "https://m.hipmh.com/works/bTo100-raven")
        .unwrap()
        .unwrap();
    assert_eq!(hp_series.chapters.len(), 1);
    let hp_page = host
        .call_load_gallery_page("hipmh", "https://reader.hipmh.top/chapter/hid-001#1", false, false)
        .unwrap()
        .unwrap();
    assert_eq!(hp_page.image_url, "https://hip-cf-1.s3imgs.top/imgs/01.webp");

    // 10. guazimanhua
    let gz_desc = host.descriptor("guazimanhua").unwrap();
    assert_eq!(gz_desc.primary_kind, WitMediaKind::SerialComic);
    let gz_home = host.call_load_home("guazimanhua", "all", None).unwrap().unwrap();
    assert_eq!(gz_home.sections[0].items[0].id, "808");
    let gz_series = host
        .call_load_series("guazimanhua", "https://www.guazimanhua.com/comic.php?id=808")
        .unwrap()
        .unwrap();
    assert_eq!(gz_series.chapters.len(), 1);
    let gz_page = host
        .call_load_gallery_page("guazimanhua", "https://www.guazimanhua.com/chapter.php?id=80801#2", false, false)
        .unwrap()
        .unwrap();
    assert_eq!(gz_page.image_url, "https://img.guazicdn.com/th/comics/chapters/808/02.jpg");
}
