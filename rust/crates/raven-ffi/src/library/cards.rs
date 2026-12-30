use super::*;
use crate::{FfiFavoriteRecord, FfiShelfItemKey};

const WATCH: &str = "https://hanime1.me/watch?v=42";

#[test]
fn live_cards_accept_all_kinds_and_aliases_without_starting_plugins() -> Result<(), CoreFfiError> {
    let engine = RavenCoreEngine::open(":memory:".into())?;
    for (site, id, kind, url, expected) in [
        ("hanime1", "42", "VIDEO", WATCH, FfiWorkRoute::LivePlayer),
        (
            "asmr100",
            "RJ01234567",
            "AUDIO",
            "https://www.asmr-100.com/work/RJ01234567",
            FfiWorkRoute::LivePlayer,
        ),
        (
            "ehentai",
            "42/token",
            "COMIC",
            "https://e-hentai.org/g/42/token/",
            FfiWorkRoute::LiveReader,
        ),
        (
            "mangacopy",
            "raven",
            "SERIAL_COMIC",
            "https://copy20.com/comic/raven",
            FfiWorkRoute::LiveReader,
        ),
        (
            "pixibb",
            "photo:42",
            "PHOTO",
            "https://www.pixieugirls.com/42/",
            FfiWorkRoute::LiveReader,
        ),
        (
            "copynovel",
            "raven",
            "NOVEL",
            "https://www.mangacopy.com/book/raven",
            FfiWorkRoute::LiveReader,
        ),
    ] {
        let card = engine.open_browse_card(
            site.into(),
            id.into(),
            "渡鸦".into(),
            kind.into(),
            url.into(),
        )?;
        assert_eq!(card.route, expected);
        assert_eq!(card.site_id, site);
        assert_eq!(card.media_id, id);
        assert_eq!(card.title, "渡鸦");
        assert_eq!(card.kind, kind);
        assert_eq!(card.url, url);
        assert!(card.book.is_none() && card.audio_tracks.is_empty());
    }
    assert!(engine.list_plugins().is_empty());
    Ok(())
}

#[test]
fn cards_reject_stale_sites_identities_and_untrusted_links() -> Result<(), CoreFfiError> {
    let engine = RavenCoreEngine::open(":memory:".into())?;
    let open = |site: &str, id: &str, kind: &str, url: &str| {
        engine.open_browse_card(
            site.into(),
            id.into(),
            "渡鸦".into(),
            kind.into(),
            url.into(),
        )
    };
    assert_eq!(
        open("hanime1", "42", "VIDEO", "http://hanime1.me/watch?v=42")?.url,
        WATCH
    );
    for site in ["", "coserslove", "cospie", "removed", "local"] {
        assert!(open(site, "42", "VIDEO", WATCH).is_err());
    }
    for bad in [
        "",
        "file:///tmp/movie",
        "https://127.0.0.1/work/42",
        "relative",
        "https://user@hanime1.me/watch?v=42",
        "https://@hanime1.me/watch?v=42",
        "https:///hanime1.me/watch?v=42",
        "https://hanime1.me.evil.invalid/watch?v=42",
        "https://hanime1.me:444/watch?v=42",
        "http://hanime1.me:8080/watch?v=42",
        "https://www.iwara.tv/video/42",
    ] {
        assert!(open("hanime1", "42", "VIDEO", bad).is_err(), "{bad}");
    }
    assert!(open("hanime1", "  ", "VIDEO", WATCH).is_err());
    assert!(open("hanime1", "42", "NOVEL", WATCH).is_err());
    assert!(open("hanime1", "42", "UNKNOWN", WATCH).is_err());
    engine.set_site_hidden("hanime1".into(), true)?;
    assert!(open("hanime1", "42", "VIDEO", WATCH).is_err());
    assert!(engine.list_plugins().is_empty());
    Ok(())
}

#[test]
fn card_and_saved_work_respect_newly_hidden_shelves() -> Result<(), CoreFfiError> {
    let engine = RavenCoreEngine::open(":memory:".into())?;
    let key = || FfiShelfItemKey {
        site_id: "hanime1".into(),
        kind: "VIDEO".into(),
        target_id: "42".into(),
    };
    engine.upsert_favorite(FfiFavoriteRecord {
        site_id: "hanime1".into(),
        kind: "VIDEO".into(),
        target_id: "42".into(),
        title: "渡鸦".into(),
        url: WATCH.into(),
        cover_url: String::new(),
        added_at: 1,
        extra: String::new(),
    })?;
    let shelf = engine.create_library_shelf("历史".into())?;
    engine.set_shelf_favorite(shelf.id.clone(), key(), true)?;
    engine.save_smart_shelf(
        "recent".into(),
        "匹配".into(),
        None,
        Some("VIDEO".into()),
        "渡鸦".into(),
    )?;
    let card = || {
        engine.open_browse_card(
            "hanime1".into(),
            "42".into(),
            "渡鸦".into(),
            "VIDEO".into(),
            WATCH.into(),
        )
    };
    let favorite = || engine.open_favorite("hanime1".into(), "VIDEO".into(), "42".into());
    let smart = || -> Result<i32, CoreFfiError> {
        let shelf = engine
            .library_snapshot()?
            .smart_shelves
            .into_iter()
            .find(|s| s.id == "recent")
            .ok_or_else(unavailable)?;
        Ok(shelf.total_matches)
    };
    assert_eq!(smart()?, 1);
    for work in [card()?, favorite()?] {
        assert_eq!(work.route, FfiWorkRoute::LivePlayer);
        assert_eq!(work.url, WATCH);
    }
    engine.set_shelf_hidden(shelf.id, true)?;
    assert!(card().is_err());
    assert_eq!(smart()?, 0);
    assert!(favorite().is_err());
    Ok(())
}
