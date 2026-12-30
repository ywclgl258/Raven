use super::*;
use raven_plugin_host::raven::plugin::types::{MediaCard, SubtitleTrack};

fn guest() -> Result<(Arc<RavenCoreEngine>, SiteDescriptor), Box<dyn std::error::Error>> {
    let engine = RavenCoreEngine::open(":memory:".into())?;
    let file = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../../../shared/core-bridge/build/generated/wasm-plugins/v2-plugins/hanime1.wasm");
    engine.plugin_host.load_component(&std::fs::read(file)?)?;
    let site = engine.plugin_host.descriptor("hanime1")?;
    Ok((engine, site))
}

fn source(url: &str, height: Option<u32>, headers: &[(&str, &str)]) -> VideoStream {
    VideoStream {
        label: String::new(),
        is_hls: url.contains(".m3u8"),
        url: url.into(),
        quality_height: height,
        mime_type: None,
        headers: headers
            .iter()
            .map(|&(key, value)| KvPair {
                key: key.into(),
                value: value.into(),
            })
            .collect(),
    }
}

fn detail(streams: Vec<VideoStream>) -> VideoDetail {
    VideoDetail {
        item: MediaCard {
            site_id: "hanime1".into(),
            id: "42".into(),
            title: "  ".into(),
            kind: WitMediaKind::Video,
            url: "https://hanime1.me/watch?v=42".into(),
            cover_url: String::new(),
            subtitle: None,
            duration_seconds: None,
            page_count: None,
            tags: vec![],
            extra: vec![],
        },
        description: String::new(),
        authors: vec![],
        streams,
        download_streams: vec![source("https://hanime1.me/download", Some(2160), &[])],
        subtitles: vec![],
        related: vec![],
    }
}

#[test]
fn select_once_and_keep_valid_subtitles_in_order() -> Result<(), Box<dyn std::error::Error>> {
    let (engine, site) = guest()?;
    engine.set_site_incognito(site.id.clone(), true)?;
    let chosen = "https://cdn.example/video.m3u8?sig=abc&expires=4";
    let mut data = detail(vec![
        source("", Some(4000), &[]),
        source(
            "https://cdn.example/main",
            Some(2160),
            &[("Cookie", "discard")],
        ),
        source("https://cdn.example/720", Some(720), &[]),
        source(
            chosen,
            Some(1080),
            &[("referer", "https://hanime1.me/watch?v=42")],
        ),
        source("https://cdn.example/other", Some(1080), &[]),
    ]);
    data.subtitles = [
        "file:///private.srt",
        "https://cdn.example/zh.vtt?sig=2",
        "https://cdn.example/en.srt",
    ]
    .into_iter()
    .map(|s| SubtitleTrack {
        label: "字幕".into(),
        language: "und".into(),
        url: s.into(),
        mime_type: None,
    })
    .collect();
    let result = engine.playback_request(&site, data, "标题".into())?;
    assert_eq!(result.title, "标题");
    assert_eq!(result.stream_url, chosen);
    assert!(result.is_hls && result.incognito && result.audio_offer.is_none());
    assert!(!result.stream_id.contains("sig"));
    assert_eq!(result.headers["Referer"], "https://hanime1.me/");
    assert_eq!(result.subtitles.len(), 2);
    assert_eq!(result.subtitles[0].url, "https://cdn.example/zh.vtt?sig=2");
    assert_eq!(result.subtitles[0].id, "sub-1");
    assert_eq!(result.subtitles[0].mime_type, "text/vtt");
    assert_eq!(result.subtitles[1].mime_type, "application/x-subrip");
    assert_eq!(result.subtitles[1].id, "sub-2");
    assert!(engine
        .playback_request(&site, detail(vec![]), "空".into())
        .is_err());
    Ok(())
}

#[test]
fn discard_unusable_sources_and_never_send_private_headers(
) -> Result<(), Box<dyn std::error::Error>> {
    let (_, site) = guest()?;
    for url in [
        "file:///secret",
        "http://site.invalid/media",
        "https://localhost/m",
        "https://127.0.0.1/a",
        "https://[::1]/a",
        "https://user:pass@site.invalid/",
        "https://intranet.local/a",
        "https://@cdn.example/a",
        "https://machine.localdomain/a",
        "https://site.invalid:2443/m",
        "https://cdn.example/a\r\n",
    ] {
        assert!(media_url(&site, url, true).is_none());
    }
    for fields in [
        vec![("Authorization", "secret")],
        vec![("Cookie", "session")],
        vec![("Referer", "https://not-hanime1.me/")],
        vec![("Referer", "https://hanime1.me/\r\nCookie: leak")],
        vec![
            ("Referer", "https://hanime1.me/"),
            ("referer", "https://hanime1.me/"),
        ],
        vec![("Origin", "https://hanime1.me/,Cookie: leak")],
    ] {
        assert!(playable(&site, source("https://cdn.example/m", None, &fields), true).is_none());
    }
    assert!(media_url(&site, "https://vdownload.hembed.com/v.mp4?sig=q", false).is_some());
    assert!(media_url(&site, "https://unknown.example/v.mp4", false).is_none());
    Ok(())
}
