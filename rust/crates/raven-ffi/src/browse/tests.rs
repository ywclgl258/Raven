use super::*;
use raven_plugin_host::{
    HostHttpRequest, HostHttpResponse, PluginHttpTransport, TransportError, WasmPluginHost,
};
use std::{
    future::Future,
    path::Path,
    sync::Mutex,
    task::{Context, Waker},
};

const VIDEO: &str = r#"<div class="video-item-container"><a class="video-link" href="https://hanime1.me/watch?v=12345"><img class="main-thumb" src="https://vdownload.hembed.com/thumb/12345.jpg"><div class="duration">12:34</div><div class="title">Raven Video</div></a></div>"#;
const GALLERY: &str = r#"<table class="itg gltc"><tr><td class="gl1c"><div class="cn">Doujinshi</div></td><td class="gl2c"><div class="glthumb"><img src="https://ehgt.org/t/12345.jpg"></div></td><td class="gl3c glname"><a href="https://e-hentai.org/g/12345/abcdef1234/"><div class="glink">Raven Gallery</div><div class="gt" title="artist:raven">raven</div></a></td><td class="gl4c"><div>2 pages</div></td></tr></table><a id="dnext" href="https://e-hentai.org/?next=12344">Next</a>"#;
const PHOTO: &str = r#"<li class="wp-block-post"><figure><img src="https://i0.wp.com/pic.4khd.com/thumb.jpg"></figure><h2 class="wp-block-post-title"><a href="https://www.4khd.com/content/101/sample-set.html">Raven Photo</a></h2></li>"#;
const BOOK: &str = r#"{"code":200,"results":{"total":1,"offset":0,"list":[{"path_word":"raven","name":"Raven Book","cover":"https://mangafunb.fun/copy.jpg","datetime_updated":"2026-01-01","theme":[{"path_word":"qihuan","name":"奇幻"}]}]}}"#;
const AUDIO: &str = r#"{"works":[{"id":1234567,"source_id":"RJ01234567","title":"Raven Audio","name":"Studio","mainCoverUrl":"https://kiko-play-niptan.one/cover.jpg","duration":125,"tags":[],"vas":[]}],"pagination":{"currentPage":1,"pageSize":24,"totalCount":1}}"#;
const EMPTY: &str = "<p>No hits found</p>";

struct Replay {
    responses: Vec<(u16, String)>,
    requests: Mutex<Vec<HostHttpRequest>>,
}

impl PluginHttpTransport for Replay {
    fn send(&self, req: &HostHttpRequest) -> Result<HostHttpResponse, TransportError> {
        let mut requests = self.requests.lock().expect("request log poisoned");
        let (status, body) = &self.responses[requests.len().min(self.responses.len() - 1)];
        requests.push(req.clone());
        Ok(HostHttpResponse {
            status: *status,
            final_url: req.url.clone(),
            headers: vec![],
            body: body.as_bytes().to_vec(),
        })
    }
}

fn setup(id: &str, responses: Vec<(u16, &str)>) -> (Arc<RavenCoreEngine>, Arc<Replay>) {
    setup_at(id, responses, ":memory:")
}

fn setup_at(
    id: &str,
    responses: Vec<(u16, &str)>,
    database: &str,
) -> (Arc<RavenCoreEngine>, Arc<Replay>) {
    let replay = Arc::new(Replay {
        responses: responses
            .into_iter()
            .map(|(code, body)| (code, body.to_owned()))
            .collect(),
        requests: Mutex::default(),
    });
    let mut engine = RavenCoreEngine::open(database.into()).expect("open the test database");
    let host = WasmPluginHost::with_options(None, Some(replay.clone()), None)
        .expect("create the replay host");
    let root = Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../../../shared/core-bridge/build/generated/wasm-plugins/v2-plugins");
    let bytes =
        std::fs::read(root.join(format!("{id}.wasm"))).expect("stage the WASM plugins first");
    assert_eq!(
        host.load_component(&bytes)
            .expect("load the staged component")
            .id,
        id
    );
    Arc::get_mut(&mut engine)
        .expect("replace the host before cloning the engine")
        .plugin_host = Arc::new(host);
    (engine, replay)
}

fn test_runtime() -> tokio::runtime::Runtime {
    tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .max_blocking_threads(1)
        .build()
        .expect("create a single guest worker")
}

fn request(site: &str) -> FfiBrowseRequest {
    FfiBrowseRequest {
        site_id: site.into(),
        language: "zh".into(),
        sort: "latest".into(),
        page: 1,
        ..Default::default()
    }
}

#[test]
fn six_kinds_use_real_guests_for_home_search_and_filter() -> Result<(), Box<dyn std::error::Error>>
{
    let runtime = test_runtime();
    for (id, kind, body) in [
        ("hanime1", "VIDEO", VIDEO),
        ("ehentai", "COMIC", GALLERY),
        ("mangacopy", "SERIAL_COMIC", BOOK),
        ("4khd", "PHOTO", PHOTO),
        ("asmr100", "AUDIO", AUDIO),
        ("copynovel", "NOVEL", BOOK),
    ] {
        let (engine, replay) = setup(id, vec![(200, body)]);
        let home = runtime.block_on(engine.browse_page(request(id)))?;
        assert_eq!(home.items.len(), 1, "{id}: {home:?}");
        assert_eq!(home.items[0].kind, kind);
        assert!(!home.sections.is_empty(), "{id}");
        let legacy = runtime.block_on(engine.plugin_load_home(id.into(), "zh".into()))?;
        assert_eq!(home.sections.len(), legacy.sections.len(), "{id}");
        assert_eq!(home.next_page.is_some(), legacy.has_more);
        for (section, raw) in home.sections.iter().zip(legacy.sections) {
            assert_eq!(section.id, raw.id);
            assert_eq!(section.title, raw.title);
            assert_eq!(section.indices, [0], "{id}");
            assert_eq!(home.items, raw.items);
        }
        let before = replay.requests.lock().expect("request log poisoned").len();
        let search = runtime.block_on(engine.browse_page(FfiBrowseRequest {
            query: " Raven ".into(),
            sort: "title".into(),
            kind: Some(kind.into()),
            ..request(id)
        }))?;
        assert_eq!(search.items.len(), 1, "{id}: {search:?}");
        assert_eq!(search.items[0].id, home.items[0].id, "{id}");
        assert_eq!(search.items[0].title, home.items[0].title, "{id}");
        assert!(search.sections.is_empty());
        assert_eq!(search.order, [0]);
        {
            let requests = replay.requests.lock().expect("request log poisoned");
            assert!(
                requests[before..].iter().any(|r| r.url.contains("Raven")
                    || String::from_utf8_lossy(r.body.as_deref().unwrap_or_default())
                        .contains("Raven")),
                "{id}: {requests:?}"
            );
        }
        let legacy = runtime.block_on(engine.plugin_search(
            id.into(),
            "Raven".into(),
            "title".into(),
            1,
            "zh".into(),
        ))?;
        assert_eq!(search.items, legacy.items);
        assert_eq!(search.page, legacy.page);
        assert_eq!(search.next_page.is_some(), legacy.has_next);
        let continuation = runtime.block_on(engine.browse_page(FfiBrowseRequest {
            query: "Raven".into(),
            sort: "title".into(),
            page: 2,
            cursor: search.next_cursor,
            existing: vec![FfiBrowseItemRef {
                id: search.items[0].id.clone(),
                title: search.items[0].title.clone(),
            }],
            known_tags: search.available_tags.clone(),
            ..request(id)
        }))?;
        assert_eq!(continuation.page, 2, "{id}");
        assert!(continuation.sections.is_empty());
        assert!(continuation.items.is_empty(), "{id}");
        assert_eq!(continuation.order, [0]);
        assert_eq!(continuation.available_tags, search.available_tags);
        let filtered = runtime.block_on(engine.browse_page(FfiBrowseRequest {
            sort: "popular".into(),
            tags: vec!["absent".into()],
            ..request(id)
        }))?;
        assert!(filtered.items.is_empty(), "{id}");
        assert_eq!(filtered.available_tags, ["absent"]);
    }
    Ok(())
}

#[test]
fn home_url_cursor_is_consumed_and_a_repeated_cursor_stops(
) -> Result<(), Box<dyn std::error::Error>> {
    let runtime = test_runtime();
    for (id, host) in [("ehentai", "e-hentai.org"), ("exhentai", "exhentai.org")] {
        let html = GALLERY.replace("e-hentai.org", host);
        let (engine, replay) = setup(id, vec![(200, &html)]);
        let first = runtime.block_on(engine.browse_page(request(id)))?;
        let next = format!("https://{host}/?next=12344");
        assert_eq!(first.next_cursor.as_deref(), Some(next.as_str()));
        let page = runtime.block_on(
            engine.browse_page(FfiBrowseRequest {
                page: first.next_page.expect("paginated home"),
                cursor: first.next_cursor,
                existing: first
                    .items
                    .into_iter()
                    .map(|c| FfiBrowseItemRef {
                        id: c.id,
                        title: c.title,
                    })
                    .collect(),
                ..request(id)
            }),
        )?;
        assert!(page.items.is_empty());
        assert_eq!(page.next_page, None);
        assert_eq!(page.next_cursor, None);
        let requests = replay.requests.lock().expect("request log poisoned");
        assert_eq!(requests.len(), 2);
        assert_eq!(requests[1].url, format!("{next}&inline_set=dm_l"));
    }
    Ok(())
}

#[test]
fn successful_empty_home_falls_back_once_and_errors_never_replay(
) -> Result<(), Box<dyn std::error::Error>> {
    let runtime = test_runtime();
    for (reply, count, expected) in [
        ((200, GALLERY), 2, Some(1)),
        ((200, EMPTY), 2, Some(0)),
        ((401, ""), 1, None),
        ((503, ""), 1, None),
        ((200, "<p>unexpected</p>"), 1, None),
    ] {
        let (engine, replay) = setup(
            "ehentai",
            if count == 2 {
                vec![(200, EMPTY), reply]
            } else {
                vec![reply]
            },
        );
        let result = runtime.block_on(engine.browse_page(request("ehentai")));
        if let Some(n) = expected {
            let page = result?;
            assert!(page.sections.is_empty());
            assert_eq!(page.items.len(), n);
        } else {
            assert!(result.is_err());
        }
        assert_eq!(
            replay.requests.lock().expect("request log poisoned").len(),
            count
        );
    }
    Ok(())
}

#[test]
fn dropping_empty_home_while_pending_prevents_followup() {
    let (engine, replay) = setup("ehentai", vec![(200, EMPTY)]);
    let runtime = test_runtime();
    runtime.block_on(async {
        let mut pending = Box::pin(engine.browse_page(request("ehentai")));
        assert!(pending
            .as_mut()
            .poll(&mut Context::from_waker(Waker::noop()))
            .is_pending());
        drop(pending);
        tokio::task::spawn_blocking(|| ())
            .await
            .expect("drain the guest worker");
    });
    drop(runtime);
    assert_eq!(
        replay.requests.lock().expect("request log poisoned").len(),
        1
    );
}

#[test]
fn hiding_a_site_before_delivery_rejects_the_completed_home() {
    let (engine, replay) = setup("ehentai", vec![(200, GALLERY)]);
    let runtime = test_runtime();
    runtime.block_on(async {
        let mut pending = Box::pin(engine.browse_page(request("ehentai")));
        assert!(pending
            .as_mut()
            .poll(&mut Context::from_waker(Waker::noop()))
            .is_pending());
        // The only worker has finished the guest call, but delivery has not resumed.
        tokio::task::spawn_blocking(|| ())
            .await
            .expect("drain the guest worker");
        engine
            .set_site_hidden("ehentai".into(), true)
            .expect("hide the current site");
        assert!(matches!(
            pending.await,
            Err(CoreFfiError::PluginNotFound { .. })
        ));
        assert!(matches!(
            engine.browse_page(request("ehentai")).await,
            Err(CoreFfiError::PluginNotFound { .. })
        ));
    });
    assert_eq!(
        replay.requests.lock().expect("request log poisoned").len(),
        1
    );
}

#[test]
fn guest_gets_trimmed_query_sort_page_and_unique_encodable_tags(
) -> Result<(), Box<dyn std::error::Error>> {
    let (engine, replay) = setup("hanime1", vec![(200, VIDEO)]);
    let runtime = test_runtime();
    let page = runtime.block_on(engine.browse_page(FfiBrowseRequest {
        page: 2,
        query: " Raven ".into(),
        sort: "popular".into(),
        kind: Some("VIDEO".into()),
        tags: vec![
            " a ".into(),
            "a".into(),
            "a,b".into(),
            " ".into(),
            "z".into(),
        ],
        ..request("hanime1")
    }))?;
    assert!(page.items.is_empty());
    assert_eq!(page.available_tags, ["a", "a,b", "z"]);
    let requests = replay.requests.lock().expect("request log poisoned");
    assert_eq!(requests.len(), 1);
    let url = url::Url::parse(&requests[0].url)?;
    let values = |key: &str| {
        url.query_pairs()
            .filter(|(k, _)| k == key)
            .map(|(_, v)| v.into_owned())
            .collect::<Vec<_>>()
    };
    assert_eq!(values("query"), ["Raven"]);
    assert_eq!(values("page"), ["2"]);
    assert_eq!(values("sort"), ["本日排行"]);
    assert_eq!(values("tags[]"), ["a", "z"]);
    Ok(())
}

fn card(id: &str, title: &str) -> MediaCard {
    MediaCard {
        site_id: "ehentai".into(),
        id: id.into(),
        title: title.into(),
        kind: WitMediaKind::Comic,
        url: String::new(),
        cover_url: String::new(),
        subtitle: None,
        duration_seconds: None,
        page_count: None,
        tags: vec![" A ".into(), "奇幻".into()],
        extra: vec![],
    }
}

#[test]
fn append_checks_identity_and_page_filters_before_dedup_and_orders_the_combined_cards(
) -> Result<(), Box<dyn std::error::Error>> {
    let mut req = FfiBrowseRequest {
        page: 2,
        cursor: Some("second".into()),
        sort: "title".into(),
        kind: Some("COMIC".into()),
        tags: vec!["A".into(), "奇幻".into()],
        known_tags: vec!["上页".into()],
        existing: vec![FfiBrowseItemRef {
            id: "old".into(),
            title: "beta".into(),
        }],
        ..request("ehentai")
    };
    let feed = |items| FeedPage {
        items,
        page: 2,
        has_next: true,
        next_cursor: Some("third".into()),
    };
    let mut missing = card("1", "incomplete");
    missing.tags.pop();
    let mut wrong = card("2", "audio");
    wrong.kind = WitMediaKind::Audio;
    let result = from_feed(
        &req,
        feed(vec![
            missing,
            wrong,
            card("old", "repeat"),
            card("1", "Alpha"),
            card("1", "later"),
            card("3", " Beta "),
        ]),
    )?;
    assert_eq!(
        result
            .items
            .iter()
            .map(|c| c.id.as_str())
            .collect::<Vec<_>>(),
        ["1", "3"]
    );
    assert_eq!(result.order, [1, 0, 2]);
    assert_eq!(result.available_tags, ["A", "上页", "奇幻"]);
    assert_eq!(result.next_page, Some(3));
    assert_eq!(result.next_cursor.as_deref(), Some("third"));
    let empty = from_feed(&req, feed(vec![card("old", "old")]))?;
    assert!(empty.items.is_empty());
    assert_eq!(empty.next_page, Some(3));
    req.cursor = Some("third".into());
    assert_eq!(from_feed(&req, feed(vec![]))?.next_page, None);
    let mut foreign = card("old", "foreign");
    foreign.site_id = "foreign".into();
    assert!(from_feed(&req, feed(vec![foreign])).is_err());
    assert!(from_feed(&req, feed(vec![card(" ", "blank")])).is_err());
    req.page = 3;
    assert!(from_feed(&req, feed(vec![])).is_err());
    Ok(())
}

#[test]
fn home_preserves_shared_cards_across_sections_without_duplicate_grid_keys(
) -> Result<(), Box<dyn std::error::Error>> {
    use raven_plugin_host::HomeSection;
    let section = |id: &str, items| HomeSection {
        id: id.into(),
        title: id.into(),
        items,
    };
    let home = |right: &str| HomeFeed {
        sections: vec![
            section("left", vec![card("b", "B"), card("b", "B")]),
            section("empty", vec![]),
            section(right, vec![card("a", "A"), card("b", "B")]),
        ],
        has_more: true,
    };
    let result = from_home(&request("ehentai"), home("right"))?;
    assert_eq!(result.items.len(), 2);
    assert_eq!(result.sections.len(), 2);
    assert_eq!(result.sections[0].indices, [0]);
    assert_eq!(result.sections[1].indices, [1, 0]);
    assert_eq!(result.next_page, Some(2));
    assert!(from_home(&request("ehentai"), home("left")).is_err());
    Ok(())
}

#[test]
fn invalid_continuation_and_empty_audio_expression_do_not_send_http(
) -> Result<(), Box<dyn std::error::Error>> {
    let runtime = test_runtime();
    let (engine, replay) = setup("asmr100", vec![(503, "")]);
    for (page, cursor) in [
        (0, None),
        (u32::MAX, None),
        (1, Some("next")),
        (2, Some(" ")),
    ] {
        let result = runtime.block_on(engine.browse_page(FfiBrowseRequest {
            page,
            cursor: cursor.map(str::to_owned),
            ..request("asmr100")
        }));
        assert!(matches!(result, Err(CoreFfiError::InvalidInput { .. })));
    }
    let page = runtime.block_on(engine.browse_page(FfiBrowseRequest {
        page: 2,
        query: "$tag:$".into(),
        kind: Some("AUDIO".into()),
        tags: vec!["音频".into()],
        ..request("asmr100")
    }))?;
    assert!(page.items.is_empty());
    assert!(page.next_page.is_none());
    assert!(replay
        .requests
        .lock()
        .expect("request log poisoned")
        .is_empty());
    Ok(())
}

#[test]
fn live_playback_accepts_the_active_episode_of_the_requested_series() -> Result<(), CoreFfiError> {
    let rt = test_runtime();
    for (site, series, episode, page, listing, stream) in [
        (
            "huazidm",
            "101",
            "101:main:1",
            "https://www.huazidm.com/anime/101",
            r#"{"data":{"vodId":101,"vodName":"系列","playSources":[{"sourceCode":"main","sourceName":"主线","episodes":[{"name":"第1集"}]}]}}"#,
            r#"{"ok":true,"kind":"m3u8","playUrl":"https://cos.hxx2023.cc/101/ep1.m3u8"}"#,
        ),
        (
            "mxfuns",
            "202",
            "202:1:1",
            "https://www.mxfuns.com/anime/202.html",
            r#"<h1>系列</h1><a href="/anime/202/play/1/1.html">第1集</a>"#,
            r#"<script>var player_aaaa={"id":"202","sid":"1","nid":1,"encrypt":1,"url":"https%3A%2F%2Fas.cfhls.top%2F202%2Fep1.m3u8"};</script>"#,
        ),
    ] {
        let (engine, replay) = setup(site, [(200, listing), (200, stream)].repeat(4));
        let resolve = |id: &str| {
            rt.block_on(engine.resolve_playback(
                site.into(),
                id.into(),
                "系列".into(),
                "VIDEO".into(),
                page.into(),
            ))
        };
        let selected = resolve(series)?;
        assert!(selected.is_hls && selected.stream_url.ends_with("/ep1.m3u8"));
        assert_eq!(replay.requests.lock().expect("requests").len(), 2);
        assert!(resolve(&series[..2]).is_err());
        let shelf = engine.create_library_shelf("分集".into())?;
        engine.upsert_favorite(crate::FfiFavoriteRecord {
            site_id: site.into(),
            kind: "VIDEO".into(),
            target_id: episode.into(),
            title: "首集".into(),
            url: page.into(),
            cover_url: String::new(),
            added_at: 1,
            extra: String::new(),
        })?;
        engine.set_shelf_favorite(
            shelf.id.clone(),
            crate::FfiShelfItemKey {
                site_id: site.into(),
                kind: "VIDEO".into(),
                target_id: episode.into(),
            },
            true,
        )?;
        engine.set_shelf_hidden(shelf.id.clone(), true)?;
        assert!(resolve(series).is_err());
        engine.set_shelf_hidden(shelf.id, false)?;
        assert_eq!(resolve(series)?.stream_id, selected.stream_id);
        assert_eq!(replay.requests.lock().expect("requests").len(), 8);
    }
    Ok(())
}

#[test]
fn live_playback_checks_identity_and_resolves_a_real_guest_once() -> Result<(), CoreFfiError> {
    let rt = test_runtime();
    let (engine, replay) = setup(
        "hanime1",
        vec![(
            200,
            r#"<h1>样片</h1><video id="player">
        <source src="https://vdownload.hembed.com/42-480p.mp4" size="480"/>
        <source src="https://vdownload.hembed.com/42-1080p.mp4" size="1080"/>
        </video>"#,
        )],
    );
    let watch = "https://hanime1.me/watch?v=42";
    let resolve = |id: &str, kind: &str, url: &str| {
        rt.block_on(engine.resolve_playback(
            "hanime1".into(),
            id.into(),
            "标题".into(),
            kind.into(),
            url.into(),
        ))
    };
    assert!(resolve("42", "AUDIO", watch).is_err());
    assert!(resolve("42", "VIDEO", "https://hanime1.me.invalid/watch?v=42").is_err());
    engine.set_site_hidden("hanime1".into(), true)?;
    assert!(resolve("42", "VIDEO", watch).is_err());
    assert_eq!(replay.requests.lock().expect("requests").len(), 0);
    engine.set_site_hidden("hanime1".into(), false)?;
    let chosen = resolve("42", "VIDEO", watch)?;
    assert!(chosen.stream_url.ends_with("42-1080p.mp4"));
    assert_eq!(chosen.title, "样片");
    assert_eq!(replay.requests.lock().expect("requests").len(), 1);
    assert!(resolve("wrong", "VIDEO", watch).is_err());
    Ok(())
}

#[test]
fn detail_and_page_calls_reject_hidden_and_frozen_sites_before_http() -> Result<(), CoreFfiError> {
    let runtime = test_runtime();
    let (engine, replay) = setup("ehentai", vec![(200, GALLERY)]);
    engine.set_site_hidden("ehentai".into(), true)?;
    for site in ["ehentai", "cospie", "coserslove"] {
        let url = "https://example.invalid/detail";
        assert!(matches!(
            runtime.block_on(engine.plugin_load_gallery_detail(site.into(), url.into())),
            Err(CoreFfiError::PluginNotFound { .. })
        ));
        assert!(matches!(
            runtime.block_on(engine.plugin_load_gallery_page(site.into(), url.into(), false)),
            Err(CoreFfiError::PluginNotFound { .. })
        ));
        assert!(matches!(
            runtime.block_on(engine.plugin_load_video_detail(site.into(), url.into())),
            Err(CoreFfiError::PluginNotFound { .. })
        ));
    }
    assert!(replay
        .requests
        .lock()
        .expect("request log poisoned")
        .is_empty());
    Ok(())
}

#[test]
fn serial_reader_uses_real_chapters_remembers_each_and_rejects_missing_ids(
) -> Result<(), CoreFfiError> {
    let rt = test_runtime();
    let series = r#"{"code":200,"results":{"comic":{"name":"Raven Serial"}}}"#;
    let list = r#"{"code":200,"results":{"list":[{"uuid":"first","name":"One"},{"uuid":"second","name":"Two"}]}}"#;
    let pages = r#"{"code":200,"results":{"chapter":{"name":"Test","contents":[{"url":"https://mangafunb.fun/1.jpg"},{"url":"https://mangafunb.fun/2.jpg"}]}}}"#;
    let (engine, replay) = setup(
        "mangacopy",
        vec![(200, series), (200, list), (200, pages)].repeat(5),
    );
    let open = |chapter: Option<&str>| {
        rt.block_on(engine.open_live_reader(
            "mangacopy".into(),
            "raven".into(),
            "Comic".into(),
            "SERIAL_COMIC".into(),
            "https://www.mangacopy.com/comic/raven".into(),
            chapter.map(str::to_owned),
        ))
    };
    let first = open(None)?;
    assert_eq!(first.chapters.len(), 2);
    assert_eq!(first.resume_index, 0);
    assert!(first.page_urls[0].ends_with("/first#1"));
    for rejected in [
        "https://www.mangacopy.com/comic/raven?expires=1",
        "https://outside.invalid/comic/raven",
        "file:///private/book",
    ] {
        let mut target = first.target.clone();
        target.public_work_url = Some(rejected.into());
        assert!(engine.save_reader_progress(target, 1).is_err());
    }
    assert!(engine
        .db
        .list_reading_progress(Some("mangacopy"), 10)?
        .is_empty());
    assert!(engine.save_reader_progress(first.target, 1)?);
    let second = open(Some("second"))?;
    assert_eq!(second.resume_index, 0);
    assert!(engine.save_reader_progress(second.target, 0)?);
    assert!(open(None)?.page_urls[0].ends_with("/second#1"));
    assert_eq!(open(Some("first"))?.resume_index, 1);
    assert!(open(Some("missing")).is_err());
    assert_eq!(replay.requests.lock().expect("request log").len(), 14);
    let rows = engine.db.list_reading_progress(Some("mangacopy"), 10)?;
    assert_eq!(rows.len(), 2);
    assert_eq!(rows[0].series_id.as_deref(), Some("raven"));
    assert!(rows.iter().all(|r| r.url.is_empty()
        && r.series_url.as_deref() == Some("https://www.mangacopy.com/comic/raven")));
    assert!(rows
        .iter()
        .find(|r| r.media_id == "first")
        .is_some_and(|r| r.completed));
    Ok(())
}

#[test]
fn reader_page_resolution_uses_guest_image_and_original_and_blocks_untrusted_hosts(
) -> Result<(), CoreFfiError> {
    let rt = test_runtime();
    let body = r#"<img id="img" src="https://ehgt.org/display.jpg"><a href="https://e-hentai.org/fullimg.php">Full</a>"#;
    let outside = r#"<img id="img" src="https://ehgt.org.example.invalid/a.jpg">"#;
    let (engine, replay) = setup("ehentai", vec![(200, body), (200, body), (200, outside)]);
    let site = engine.plugin_host.descriptor("ehentai")?;
    let page = "https://e-hentai.org/s/0123456789/12345-2";
    let resolve = |url: &str, original| {
        rt.block_on(engine.resolve_page(&site, url.into(), original, original))
    };
    assert_eq!(resolve(page, false)?.url.path(), "/display.jpg");
    assert_eq!(resolve(page, true)?.url.path(), "/fullimg.php");
    assert!(resolve(page, false).is_err());
    assert!(resolve("https://outside.invalid/s/0123456789/12345-2", false).is_err());
    assert!(resolve("https://user@e-hentai.org/s/0123456789/12345-2", false).is_err());
    assert_eq!(replay.requests.lock().expect("request log").len(), 3);
    Ok(())
}

const NOVEL_URL: &str = "https://www.mangacopy.com/book/raven";
const DETAIL: &str = r#"{"code":200,"results":{"book":{"name":"渡鸦"}}}"#;
const VOLUMES: &str = r#"{"code":200,"results":{"list":[{"id":"123","name":"第一卷","contents":[{"content_type":1,"name":"雨"},{"content_type":1,"name":"晴"}]}]}}"#;
const VOLUME: &str = r#"{"code":200,"results":{"volume":{"txt_addr":"https://www.mangacopy.com/book/raven/body","contents":[{"content_type":1,"name":"雨","start_lines":0,"end_lines":2},{"content_type":1,"name":"晴","start_lines":2,"end_lines":3}]}}}"#;
const TEXT: &str = "第一段\n第二段\n尾声";

#[test]
fn novel_chapters_from_real_guest_resume_by_work() -> Result<(), Box<dyn std::error::Error>> {
    let runtime = test_runtime();
    let mut data = vec![(200, DETAIL), (200, VOLUMES), (200, VOLUME), (200, TEXT)].repeat(3);
    data.extend([(200, DETAIL), (200, VOLUMES)]);
    let (engine, replay) = setup("copynovel", data);
    let open = |chapter| {
        runtime.block_on(engine.open_live_reader(
            "copynovel".into(),
            "raven".into(),
            "".into(),
            "NOVEL".into(),
            NOVEL_URL.into(),
            chapter,
        ))
    };
    let book = open(None)?;
    assert_eq!(book.chapters.len(), 2);
    assert_eq!(book.target.total_pages, 2);
    assert_eq!(book.paragraphs, ["第一段", "第二段"]);
    assert_eq!(book.chapters[0].id, "raven:123-e0");
    assert!(book.novel_offer.is_none());
    assert!(engine.save_reader_progress(book.target, 1)?);
    assert_eq!(open(None)?.resume_index, 1);
    let next = open(Some("raven:123-e1".into()))?;
    assert_eq!(next.paragraphs, ["尾声"]);
    engine.db.set_site_incognito("copynovel", true)?;
    assert!(!engine.save_reader_progress(next.target, 0)?);
    assert!(open(Some("other:123-e1".into())).is_err());
    engine.db.set_site_hidden("copynovel", true)?;
    assert!(open(None).is_err());
    assert_eq!(replay.requests.lock().expect("request log").len(), 14);
    Ok(())
}

#[test]
fn contended_file_worker_does_not_request_the_guest_catalog(
) -> Result<(), Box<dyn std::error::Error>> {
    let root = std::env::temp_dir().join(format!(
        "raven-contended-{}-{}",
        std::process::id(),
        crate::now_epoch_ms()
    ));
    std::fs::create_dir(&root)?;
    let database = root.join("books.db").to_string_lossy().into_owned();
    let rt = test_runtime();
    let (first, _) = setup_at(
        "copynovel",
        vec![
            (200, DETAIL),
            (200, VOLUMES),
            (200, VOLUME),
            (200, TEXT),
            (200, DETAIL),
            (200, VOLUMES),
        ],
        &database,
    );
    first.configure_audio_downloads(root.to_string_lossy().into_owned())?;
    let book = rt.block_on(first.open_live_reader(
        "copynovel".into(),
        "raven".into(),
        "".into(),
        "NOVEL".into(),
        NOVEL_URL.into(),
        None,
    ))?;
    rt.block_on(first.enqueue_novel(book.target, book.novel_offer.ok_or("offer")?))?;
    let (other, replay) = setup_at(
        "copynovel",
        vec![
            (200, DETAIL),
            (200, VOLUMES),
            (200, VOLUME),
            (200, TEXT),
            (200, VOLUME),
            (200, TEXT),
        ],
        &database,
    );
    other.configure_audio_downloads(root.to_string_lossy().into_owned())?;
    let snapshot = first.db.list_download_items(None)?.pop().ok_or("queued")?;
    let owner = first
        .coordinator()?
        .claim_file_download(snapshot.clone(), crate::now_epoch_ms())?;
    let run = || -> Result<(), Box<dyn std::error::Error>> {
        let job = other.pending_audio_downloads()?.pop().ok_or("queue lost")?;
        rt.block_on(other.run_audio_download(job))?;
        Ok(())
    };
    run()?;
    run()?;
    assert!(replay.requests.lock().expect("requests").is_empty());
    drop(owner);
    run()?;
    assert_eq!(replay.requests.lock().expect("requests").len(), 6);
    assert_eq!(
        first
            .db
            .file_download(&snapshot.id)?
            .ok_or("record")?
            .status,
        "COMPLETED"
    );
    assert!(matches!(
        first
            .coordinator()?
            .claim_file_download(snapshot, crate::now_epoch_ms()),
        Err(raven_download::DownloadError::Cancelled(_))
    ));
    drop(other);
    drop(first);
    std::fs::remove_dir_all(root)?;
    Ok(())
}

#[test]
fn novel_queue_reopens_and_reuses_only_verified_chapters() -> Result<(), Box<dyn std::error::Error>>
{
    retry_novel(false)
}

#[test]
fn novel_queue_replaces_chapter_with_an_obsolete_label() -> Result<(), Box<dyn std::error::Error>> {
    retry_novel(true)
}

fn retry_novel(stale: bool) -> Result<(), Box<dyn std::error::Error>> {
    let root = std::env::temp_dir().join(format!(
        "raven-novel-{stale}-{}-{}",
        std::process::id(),
        crate::now_epoch_ms()
    ));
    std::fs::create_dir(&root)?;
    let directory = root.to_string_lossy().into_owned();
    let database = root.join("books.db").to_string_lossy().into_owned();
    let runtime = test_runtime();
    let load = |responses| {
        let (engine, trace) = setup_at("copynovel", responses, &database);
        engine
            .configure_audio_downloads(directory.clone())
            .expect("storage");
        (engine, trace)
    };
    let (engine, _) = load(vec![
        (200, DETAIL),
        (200, VOLUMES),
        (200, VOLUME),
        (200, TEXT),
        (200, DETAIL),
        (200, VOLUMES),
        (200, DETAIL),
        (200, VOLUMES),
        (200, VOLUME),
        (200, TEXT),
        (200, "{}"),
    ]);
    let book = runtime.block_on(engine.open_live_reader(
        "copynovel".into(),
        "raven".into(),
        "".into(),
        "NOVEL".into(),
        NOVEL_URL.into(),
        None,
    ))?;
    let offer = book.novel_offer.ok_or("missing offer")?;
    let id = offer.id.clone();
    runtime.block_on(engine.enqueue_novel(book.target, offer))?;
    let first = engine.pending_audio_downloads()?.pop().ok_or("job")?;
    engine.change_download_status(id.clone(), "PAUSED".into(), None)?;
    runtime.block_on(engine.run_audio_download(first))?;
    assert!(engine.pending_audio_downloads()?.is_empty());
    engine.change_download_status(id.clone(), "QUEUED".into(), None)?;
    runtime.block_on(
        engine.run_audio_download(engine.pending_audio_downloads()?.pop().ok_or("job")?),
    )?;
    let row = engine.db.file_download(&id)?.ok_or("record")?;
    assert_eq!(row.status, "FAILED");
    assert_eq!(row.completed_units, 1);
    assert!(engine.open_download(id.clone()).is_err());
    let mut responses = vec![(200, DETAIL), (200, VOLUMES), (200, VOLUME), (200, TEXT)];
    if stale {
        let folder = engine
            .coordinator()?
            .layout()
            .novel_item_dir("copynovel", "raven");
        let mut manifest = raven_download::read_manifest(&folder)?.ok_or("missing manifest")?;
        manifest.units[0].label = "旧章".into();
        raven_download::write_manifest(&folder, &manifest)?;
        responses.extend([(200, VOLUME), (200, TEXT)]);
    }
    drop(engine);
    let expected_requests = responses.len();
    let (engine, trace) = load(responses);
    engine.change_download_status(id.clone(), "QUEUED".into(), None)?;
    runtime.block_on(
        engine.run_audio_download(engine.pending_audio_downloads()?.pop().ok_or("job")?),
    )?;
    assert_eq!(
        trace.requests.lock().expect("request log").len(),
        expected_requests
    );
    assert!(engine.pending_audio_downloads()?.is_empty());
    let row = engine.db.file_download(&id)?.ok_or("record")?;
    assert_eq!(row.status, "COMPLETED");
    let path = std::path::PathBuf::from(row.local_path.ok_or("directory")?);
    let raw = std::fs::read_to_string(path.join(raven_download::OFFLINE_FILE_MANIFEST_NAME))?;
    assert!(!raw.contains("/volume/") && !raw.contains("/body"));
    drop(engine);
    // Reopen without any loaded plugin or HTTP transport.
    let engine = RavenCoreEngine::open(database.clone())?;
    engine.configure_audio_downloads(directory.clone())?;
    let work = engine.open_download(id.clone())?;
    assert_eq!(work.route, crate::FfiWorkRoute::LocalReader);
    let offline = |chapter| engine.open_offline_novel("copynovel".into(), "raven".into(), chapter);
    let first = offline(None)?;
    assert_eq!(first.paragraphs, ["第一段", "第二段"]);
    let second = offline(Some(first.chapters[1].id.clone()))?;
    assert_eq!(second.paragraphs, ["尾声"]);
    assert!(engine.save_reader_progress(second.target, 0)?);
    assert_eq!(offline(None)?.paragraphs, ["尾声"]);
    engine.db.set_site_hidden("copynovel", true)?;
    assert!(offline(None).is_err());
    assert!(engine.open_download(id.clone()).is_err());
    engine.db.set_site_hidden("copynovel", false)?;
    let chapter = path.join("ch_123-e1.json");
    let mut bytes = std::fs::read(&chapter)?;
    bytes[0] ^= 1;
    std::fs::write(chapter, bytes)?;
    assert!(offline(None).is_err());
    drop(engine);
    std::fs::remove_dir_all(root)?;
    Ok(())
}

#[test]
fn novel_refuses_changed_or_untrusted_directory_before_writing(
) -> Result<(), Box<dyn std::error::Error>> {
    let root = std::env::temp_dir().join(format!(
        "raven-change-{}-{}",
        std::process::id(),
        crate::now_epoch_ms()
    ));
    std::fs::create_dir(&root)?;
    let changed = VOLUMES.replace("晴", "新章");
    let (engine, replay) = setup(
        "copynovel",
        vec![
            (200, DETAIL),
            (200, VOLUMES),
            (200, VOLUME),
            (200, TEXT),
            (200, DETAIL),
            (200, &changed),
        ],
    );
    engine.configure_audio_downloads(root.to_string_lossy().into_owned())?;
    let rt = test_runtime();
    let open = |url: &str| {
        rt.block_on(engine.open_live_reader(
            "copynovel".into(),
            "raven".into(),
            "".into(),
            "NOVEL".into(),
            url.into(),
            None,
        ))
    };
    for url in [
        "https://example.invalid/book/raven",
        "https://www.mangacopy.com/book/raven?token=private",
        "http://www.mangacopy.com/book/raven",
    ] {
        assert!(open(url).is_err());
    }
    assert!(replay.requests.lock().expect("request log").is_empty());
    let first = open(NOVEL_URL)?;
    assert!(rt
        .block_on(engine.enqueue_novel(first.target, first.novel_offer.ok_or("offer")?))
        .is_err());
    assert_eq!(replay.requests.lock().expect("request log").len(), 6);
    assert!(engine.pending_audio_downloads()?.is_empty());
    drop(engine);
    std::fs::remove_dir_all(root)?;
    Ok(())
}

#[test]
fn novel_long_directory_still_opens_online() -> Result<(), Box<dyn std::error::Error>> {
    let chapters = vec![r#"{"content_type":1,"name":"雨"}"#; 2049].join(",");
    let volume = format!(
        r#"{{"code":200,"results":{{"list":[{{"id":"123","name":"第一卷","contents":[{chapters}]}}]}}}}"#
    );
    let (engine, _) = setup(
        "copynovel",
        vec![(200, DETAIL), (200, &volume), (200, VOLUME), (200, TEXT)],
    );
    let root = std::env::temp_dir().join(format!(
        "raven-long-{}-{}",
        std::process::id(),
        crate::now_epoch_ms()
    ));
    std::fs::create_dir(&root)?;
    engine.configure_audio_downloads(root.to_string_lossy().into_owned())?;
    let book = test_runtime().block_on(engine.open_live_reader(
        "copynovel".into(),
        "raven".into(),
        "".into(),
        "NOVEL".into(),
        NOVEL_URL.into(),
        None,
    ))?;
    assert_eq!(book.chapters.len(), 2049);
    assert_eq!(book.paragraphs, ["第一段", "第二段"]);
    assert!(book.novel_offer.is_none());
    drop(engine);
    std::fs::remove_dir_all(root)?;
    Ok(())
}

#[test]
fn novel_linovelib_merges_subpages_and_scopes_images() -> Result<(), Box<dyn std::error::Error>> {
    let detail = r#"<html><head><meta property="og:novel:book_name" content="渡鸦"/></head><body><h1 class="book-name">渡鸦</h1></body></html>"#;
    let catalog = r#"<div id="volume-list"><div class="volume"><h2 class="v-line">序</h2>
      <ul class="chapter-list"><li class="col-4"><a href="/novel/2547/123456.html">启程</a></li></ul></div></div>"#;
    let page = r#"<h1>启程</h1><div id="TextContent"><p>第一页</p></div>
      <div class="mlfy_page"><a href="/novel/2547/123456_2.html">下一页</a></div>"#;
    let end = r#"<div id="TextContent"><p>第二页</p><img data-src="https://img3.readpai.com/illust/1.jpg"/></div>"#;
    let other = end.replace("img3.readpai.com", "img3.readpai.com.invalid");
    let mut data = vec![];
    for ending in [end, &other] {
        data.extend([(200, detail), (200, catalog), (200, page), (200, ending)]);
    }
    let (engine, replay) = setup("linovelib", data);
    let runtime = test_runtime();
    let open = || {
        runtime.block_on(engine.open_live_reader(
            "linovelib".into(),
            "2547".into(),
            "".into(),
            "NOVEL".into(),
            "https://www.linovelib.com/novel/2547.html".into(),
            None,
        ))
    };
    let book = open()?;
    assert_eq!(book.chapters[0].id, "2547:123456");
    assert_eq!(book.target.total_pages, 3);
    assert_eq!(book.paragraphs, ["第一页", "第二页"]);
    assert_eq!(book.page_urls, ["https://img3.readpai.com/illust/1.jpg"]);
    assert!(open().is_err());
    let requests = replay.requests.lock().expect("request log");
    assert_eq!(requests.len(), 8);
    assert!(requests[3].url.ends_with("/123456_2.html"));
    Ok(())
}
