use super::*;
use crate::PrivateLibraryAccess;

type TestResult = Result<(), Box<dyn std::error::Error>>;

fn favorite() -> FavoriteRow {
    FavoriteRow {
        site_id: "ehentai".into(),
        kind: "COMIC".into(),
        target_id: "42".into(),
        title: "星野".into(),
        url: String::new(),
        cover_url: String::new(),
        added_at: 23,
        extra: String::new(),
    }
}

#[test]
fn conflicting_kind_and_legacy_hidden_flag_cannot_overwrite_or_expose_members() -> TestResult {
    let db = RavenDb::open(":memory:")?;
    let comic = favorite();
    let video = FavoriteRow {
        kind: "VIDEO".into(),
        ..comic.clone()
    };
    db.upsert_favorite(&comic)?;
    db.upsert_favorite(&video)?;
    let visible = db.create_library_shelf("可见")?.id;
    let group = db.create_library_shelf("隐藏")?.id;
    db.set_shelf_favorite(&group, (&comic).into(), true)?;
    db.set_shelf_favorite(&visible, (&comic).into(), true)?;
    assert!(db
        .set_shelf_favorite(&group, (&video).into(), true)
        .is_err());
    db.set_shelf_favorite(&group, (&video).into(), false)?;
    assert_eq!(db.list_shelf_items(&group)?[0].kind, "COMIC");
    db.lock_conn()?
        .execute("UPDATE shelves SET is_hidden=1 WHERE id=?1", [&group])?;
    assert!(db.library_snapshot()?.hidden_ids.contains(&group));
    assert!(db.list_shelf_items(&visible)?.is_empty());
    assert!(db.favorite_work("ehentai", "COMIC", "42")?.is_none());
    assert!(db.upsert_favorite(&video).is_err());
    assert_eq!(db.delete_favorite("ehentai", "COMIC", "42")?, 0);
    assert!(db.search_library("星野", 10)?.is_empty());
    assert!(!db.delete_library_shelf(&group)?);
    db.set_shelf_hidden(&group, false)?;
    assert_eq!(db.list_shelf_items(&visible)?.len(), 1);
    assert_eq!(db.search_library("星野", 10)?.len(), 4);
    assert!(db.delete_library_shelf(&visible)?);
    assert_eq!(db.search_library("星野", 10)?.len(), 3);
    assert_eq!(db.delete_favorite("ehentai", "COMIC", "42")?, 1);
    assert!(db.list_shelf_items(&group)?.is_empty());
    assert_eq!(db.list_favorites(None, None)?, [video]);
    Ok(())
}

#[test]
fn smart_filters_preserve_extensions_and_apply_legacy_site_and_tag_visibility() -> TestResult {
    let db = RavenDb::open(":memory:")?;
    db.upsert_favorite(&favorite())?;
    db.save_smart_shelf("custom", "星选", None, None, "星")?;
    let legacy = r#"{"includeTags":["artist:a"],"siteIds":["ehentai","hidden"],"future":{"x":1}}"#;
    {
        let conn = db.lock_conn()?;
        conn.execute(
            "INSERT INTO smart_shelves VALUES('legacy','跨站书架','RECENT',NULL,NULL,1,5,?1)",
            [legacy],
        )?;
        conn.execute(
            "INSERT INTO media_tag_cache VALUES('ehentai','42',?1,'[]',0)",
            [r#"[{"namespace":"artist","slug":"A"}]"#],
        )?;
        conn.execute(
            "UPDATE smart_shelves SET filter_json=?1,is_pinned=1 WHERE id='custom'",
            [r#"{"v2Favorites":true,"future":[1,2]}"#],
        )?;
    }
    db.save_smart_shelf("custom", "重命名", Some("ehentai"), Some("comic"), "星野")?;
    assert!(db
        .save_smart_shelf("legacy", "覆盖", None, None, "")
        .is_err());
    let snapshot = db.library_snapshot()?;
    assert_eq!(snapshot.smart.len(), 2);
    assert!(snapshot
        .smart
        .iter()
        .all(|s| s.matches == [ItemKey::from(&favorite())]));
    db.set_site_hidden("hidden", true)?;
    assert_eq!(db.library_snapshot()?.smart.len(), 1);
    assert!(db.search_library("跨站", 10)?.is_empty());
    assert!(db.delete_smart_shelf("legacy").is_err());
    db.set_site_hidden("hidden", false)?;
    assert_eq!(db.search_library("跨站", 10)?.len(), 1);
    let conn = db.lock_conn()?;
    let read = |id: &str| {
        conn.query_row(
            "SELECT filter_json FROM smart_shelves WHERE id=?1 AND is_pinned=1",
            [id],
            |r| r.get::<_, String>(0),
        )
    };
    assert_eq!(read("legacy")?, legacy);
    let custom: serde_json::Value = serde_json::from_str(&read("custom")?)?;
    assert_eq!(custom["future"], serde_json::json!([1, 2]));
    let mut policy = PrivateLibraryAccess::new();
    policy.add_hidden_site("hidden");
    assert!(!smart::visible(&policy, None, "{bad"));
    Ok(())
}

#[test]
fn tag_series_saved_search_and_hidden_inbox_have_independent_read_state() -> TestResult {
    let db = RavenDb::open(":memory:")?;
    db.lock_conn()?.execute_batch(r#"
        INSERT INTO tag_subscriptions VALUES('a','art','标签','','COMIC',0,1,NULL,NULL,NULL);
        INSERT INTO tag_subscriptions VALUES('a','art','视频','','VIDEO',1,1,NULL,NULL,NULL);
        INSERT INTO series_follows VALUES('a','COMIC:art','系列','','',1,NULL,'[]',0,NULL,NULL);
        INSERT INTO saved_searches VALUES('query','搜索','x','ALL','["a","b"]',NULL,'','','',1,NULL,'[]');
        INSERT INTO update_inbox VALUES('i1','TAG_SUBSCRIPTION','a:COMIC:art','标签','a','1','{}',10,0);
        INSERT INTO update_inbox VALUES('i2','TAG_SUBSCRIPTION','a:VIDEO:art','视频','a','2','{}',11,0);
        INSERT INTO update_inbox VALUES('i3','SERIES_FOLLOW','a:COMIC:art','系列','a','3','{}',12,0);
        INSERT INTO update_inbox VALUES('i4','SAVED_SEARCH','query','搜索','a','4','{}',13,0);
        INSERT INTO update_inbox VALUES('i5','TAG_SUBSCRIPTION','b:COMIC:art','隐藏来源','a','5','{}',14,0);
        INSERT INTO update_inbox VALUES('i6','SERIES_FOLLOW','a:COMIC:art','系列','b','6','{}',15,0);
    "#)?;
    let read = || {
        db.library_snapshot().map(|r| {
            r.subscriptions
                .into_iter()
                .map(|s| (s.title, s.unread))
                .collect::<HashMap<_, _>>()
        })
    };
    assert_eq!(read()?["系列"], 2);
    assert_eq!(read()?.len(), 5);
    db.mark_subscriptions_read(Some(Source {
        site: "a".into(),
        kind: "TAG_SUBSCRIPTION".into(),
        id: "a:COMIC:art".into(),
    }))?;
    assert_eq!(read()?["标签"], 0);
    assert_eq!(read()?["视频"], 1);
    assert_eq!(read()?["系列"], 2);
    db.set_site_hidden("b", true)?;
    assert_eq!(read()?.len(), 3);
    assert_eq!(read()?["系列"], 1);
    db.mark_subscriptions_read(None)?;
    assert!(read()?.values().all(|&n| n == 0));
    db.set_site_hidden("b", false)?;
    let result = read()?;
    for source in ["系列", "搜索", "隐藏来源"] {
        assert_eq!(result[source], 1);
    }
    assert_eq!(result["视频"], 0);
    Ok(())
}

#[test]
fn legacy_rules_include_unfavorited_completed_downloads_but_keep_custom_rules_scoped() -> TestResult
{
    use crate::library::LibraryDownload;
    let db = RavenDb::open(":memory:")?;
    let mut download = LibraryDownload {
        id: "old".into(),
        site_id: "ehentai".into(),
        media_id: "42".into(),
        title: "星野".into(),
        kind: "COMIC".into(),
        status: "COMPLETED".into(),
        progress: 1.0,
        pinned_keep: false,
        storage_location: "PRIVATE".into(),
        size_bytes: 20,
        local_path: None,
    };
    db.save_library_download(&download)?;
    download.id = "new".into();
    db.save_library_download(&download)?;
    db.save_library_download(&LibraryDownload {
        id: "pending".into(),
        media_id: "other".into(),
        status: "PAUSED".into(),
        progress: 0.25,
        ..download
    })?;
    db.save_smart_shelf("favorites", "仅收藏", None, None, "星")?;
    db.lock_conn()?.execute_batch(r#"
        UPDATE download_items SET updated_at=1 WHERE id='old';
        INSERT INTO smart_shelves VALUES('unseen','离线未读','OFFLINE_UNSEEN',NULL,NULL,0,1,'');
        INSERT INTO smart_shelves VALUES('recent','最新','RECENT','COMIC',NULL,0,2,'');
        INSERT INTO smart_shelves VALUES('tagged','筛选','RECENT',NULL,NULL,0,3,'{"offlineOnly":true,"includeTags":["artist:a"]}');
        INSERT INTO media_tag_cache VALUES('ehentai','42','["artist:a"]','[]',0);
    "#)?;
    let initial = db.library_snapshot()?;
    assert!(initial.favorites.is_empty());
    let find = |id: &str| {
        initial
            .smart
            .iter()
            .find(|s| s.id == id)
            .ok_or_else(|| format!("Missing rule {id}"))
    };
    assert!(find("favorites")?.matches.is_empty());
    assert!(find("favorites")?.download_keys.is_empty());
    let recent = find("recent")?;
    assert_eq!(recent.matches.len(), 2);
    assert_eq!(recent.records.len(), 1);
    assert_eq!(recent.records[0].media_id, "other");
    assert_eq!(
        recent.download_keys.get("new"),
        Some(&ItemKey::from(&favorite()))
    );
    for name in ["unseen", "tagged"] {
        assert_eq!(find(name)?.matches, [ItemKey::from(&favorite())], "{name}");
        assert_eq!(
            find(name)?.download_keys,
            HashMap::from([("new".into(), ItemKey::from(&favorite()))])
        );
    }
    db.set_site_hidden("ehentai", true)?;
    assert!(db
        .library_snapshot()?
        .smart
        .iter()
        .all(|r| r.matches.is_empty() && r.download_keys.is_empty()));
    db.set_site_hidden("ehentai", false)?;
    db.upsert_favorite(&favorite())?;
    assert!(db
        .library_snapshot()?
        .smart
        .iter()
        .all(|r| r.matches.len() == if r.id == "recent" { 2 } else { 1 }));
    let group = db.create_library_shelf("隐藏")?.id;
    db.set_shelf_favorite(&group, (&favorite()).into(), true)?;
    db.set_shelf_hidden(&group, true)?;
    assert!(db.library_snapshot()?.smart.iter().all(|r| r
        .matches
        .iter()
        .all(|k| k.target == "other")
        && r.download_keys.is_empty()));
    assert!(db.completed_work("new")?.is_none());
    db.set_shelf_hidden(&group, false)?;
    db.lock_conn()?.execute_batch("INSERT INTO reading_progress
        (site_id,media_id,url,title,cover_url,kind,current_page,total_pages,scroll_offset_px,updated_at,completed,series_id)
        VALUES ('ehentai','c1','','','','COMIC',1,10,0,100,0,'42');")?;
    let after = db.library_snapshot()?;
    assert!(after
        .smart
        .iter()
        .find(|r| r.id == "unseen")
        .ok_or("Missing unseen rule after reading a chapter")?
        .matches
        .is_empty());
    assert_eq!(after.favorites.len(), 1);
    Ok(())
}

#[test]
fn old_shelves_include_visible_nonfavorites_and_latest_chapter_only() -> TestResult {
    let db = RavenDb::open(":memory:")?;
    let shelf = db.create_library_shelf("普通书架")?.id;
    let hidden = db.create_library_shelf("隐藏")?.id;
    {
        let conn = db.lock_conn()?;
        conn.execute_batch(r#"
        INSERT INTO smart_shelves VALUES('all','所有','RECENT',NULL,NULL,0,2,'{"mediaKinds":["VIDEO","COMIC","SERIAL_COMIC","AUDIO"]}');
        INSERT INTO smart_shelves VALUES('unfinished','未完成','UNFINISHED',NULL,NULL,0,1,'');
        INSERT INTO watch_progress VALUES
        ('a','past','','已结束','',85000,100000,80,0,'track:x'),
        ('a','one','','电影','',6000,60000,75,0,NULL),
        ('a','listen','','歌曲','',85000,100000,72,0,'track:1');
        INSERT INTO reading_progress VALUES
        ('a','book:1','https://example.test/1','书 · 1','','SERIAL_COMIC',1,5,0,60,0,'book','书名','https://example.test/book'),
        ('a','book:2','','书 · 2','','SERIAL_COMIC',5,5,0,70,1,NULL,NULL,NULL),
        ('a','book:3','','隐藏一章','','SERIAL_COMIC',1,3,0,91,0,'book','隐藏标题',NULL),
        ('a','solo','','单本','','COMIC',1,3,0,55,0,NULL,NULL,NULL),
        ('b','solo','','另一站','','COMIC',2,2,0,55,0,NULL,NULL,NULL);
        "#)?;
        conn.execute("INSERT INTO shelf_items VALUES(?1,'a','saved','https://example.test/saved','COMIC','书架作品','',0,75,0,NULL,NULL,NULL)",[&shelf])?;
        conn.execute("INSERT INTO shelf_items VALUES(?1,'a','book:3','','SERIAL_COMIC','隐藏一章','',0,91,0,NULL,NULL,NULL)",[&hidden])?;
    }
    db.set_shelf_hidden(&hidden, true)?;
    let snapshot = db.library_snapshot()?;
    assert!(snapshot.favorites.is_empty() && snapshot.downloads.is_empty());
    let ids = |i: usize| {
        snapshot.smart[i]
            .matches
            .iter()
            .map(|k| (k.site.as_str(), k.target.as_str()))
            .collect::<Vec<_>>()
    };
    assert_eq!(
        ids(0),
        [
            ("a", "past"),
            ("a", "saved"),
            ("a", "one"),
            ("a", "listen"),
            ("a", "book"),
            ("a", "solo"),
            ("b", "solo")
        ]
    );
    assert_eq!(
        ids(1),
        [("a", "one"), ("a", "listen"), ("a", "book"), ("a", "solo")]
    );
    assert_eq!(snapshot.smart[0].matches[0].kind, "VIDEO");
    assert_eq!(snapshot.smart[1].matches[1].kind, "AUDIO");
    let key = &snapshot.smart[1].matches[2];
    let opened = db.smart_record("unfinished", key)?.ok_or("series lost")?;
    assert_eq!(opened.title, "书名");
    assert_eq!(opened.url, "https://example.test/book");
    assert_eq!(
        db.reading_position("a", "book", "SERIAL_COMIC", None)?
            .ok_or("no chapter")?
            .media_id,
        "book:2"
    );
    assert!(db.smart_record("other", key)?.is_none());
    let shelf_key = &snapshot.smart[0].matches[1];
    assert_eq!(
        db.smart_record("all", shelf_key)?
            .ok_or("shelf lost")?
            .title,
        "书架作品"
    );
    db.set_shelf_hidden(&shelf, true)?;
    assert!(db.smart_record("all", shelf_key)?.is_none());
    db.set_shelf_hidden(&shelf, false)?;
    db.set_site_hidden("a", true)?;
    assert!(db.smart_record("unfinished", key)?.is_none());
    let filtered = db.library_snapshot()?;
    assert_eq!(filtered.smart[0].matches.len(), 1);
    assert!(filtered.smart[1].matches.is_empty());
    Ok(())
}

#[test]
fn recent_counts_all_and_limits_after_visibility_and_stable_ties() -> TestResult {
    let db = RavenDb::open(":memory:")?;
    let group = db.create_library_shelf("书架")?.id;
    {
        let conn = db.lock_conn()?;
        conn.execute_batch(
            "INSERT INTO smart_shelves VALUES('recent','最近','RECENT',NULL,NULL,0,1,'');",
        )?;
        let mut insert = conn.prepare(
            "INSERT INTO shelf_items VALUES(?1,?2,?3,'','COMIC','书','',?4,?5,0,NULL,NULL,NULL)",
        )?;
        let time = now_epoch_ms();
        for i in 0..505 {
            insert.execute(params![
                group,
                if i < 3 { "hidden" } else { "visible" },
                i.to_string(),
                i,
                time
            ])?;
        }
        conn.execute(
            "INSERT INTO watch_progress VALUES('visible','504','','第一位','',1,10,?1,0,NULL)",
            [time + 1],
        )?;
    }
    db.set_site_hidden("hidden", true)?;
    let snapshot = db.library_snapshot()?;
    let rule = &snapshot.smart[0];
    assert_eq!(
        (rule.total, rule.matches.len(), rule.records.len()),
        (502, 500, 500)
    );
    assert_eq!(rule.matches[0].target, "504");
    assert_eq!(rule.matches[1].target, "3");
    assert_eq!(rule.matches[499].target, "501");
    let mut outside = rule.matches[0].clone();
    outside.target = "502".into();
    assert!(db.smart_record("recent", &outside)?.is_none());
    assert!(db.smart_record("recent", &rule.matches[1])?.is_some());
    db.delete_smart_shelf("recent")?;
    assert!(db.smart_record("recent", &rule.matches[1])?.is_none());
    Ok(())
}

#[test]
fn implicit_chapter_keys_obey_hidden_works_and_utf16_ties() -> TestResult {
    let db = RavenDb::open(":memory:")?;
    let hidden = db.create_library_shelf("隐藏")?.id;
    {
        let conn = db.lock_conn()?;
        conn.execute_batch(
            "
        INSERT INTO smart_shelves VALUES('open','未完成','UNFINISHED',NULL,NULL,0,1,'');
        INSERT INTO reading_progress VALUES
          ('s','work:😀','','RavenTieOne','','SERIAL_COMIC',1,3,0,10,0,NULL,'RavenTieSeries',NULL),
          ('s','work:私','','RavenTieTwo','','SERIAL_COMIC',2,3,0,10,0,NULL,NULL,NULL),
          ('s','work:\u{e000}','','RavenTieWinner','','SERIAL_COMIC',3,3,0,10,1,NULL,NULL,NULL);
        ",
        )?;
        conn.execute("INSERT INTO shelf_items VALUES(?1,'s','work','','SERIAL_COMIC','系列','',0,1,0,NULL,NULL,NULL)",[&hidden])?;
    }
    let key = ItemKey {
        site: "s".into(),
        kind: "SERIAL_COMIC".into(),
        target: "work".into(),
    };
    assert_eq!(
        db.smart_record("open", &key)?
            .ok_or("unfinished series")?
            .title,
        "RavenTieSeries"
    );
    let mut current = db
        .reading_position("s", "work", "SERIAL_COMIC", None)?
        .ok_or("resume")?;
    assert_eq!(current.title, "RavenTieWinner");
    assert_eq!(db.search_library("RavenTie", 10)?.len(), 3);
    db.set_shelf_hidden(&hidden, true)?;
    assert!(db.smart_record("open", &key)?.is_none());
    assert!(db
        .reading_position("s", "work", "SERIAL_COMIC", None)?
        .is_none());
    assert!(db.list_reading_progress(None, 10)?.is_empty());
    assert!(db.search_library("RavenTie", 10)?.is_empty());
    assert!(!db.save_reader_position(current.clone())?);
    db.set_shelf_hidden(&hidden, false)?;
    current.series_id = Some("work".into());
    assert!(db.save_reader_position(current)?);
    assert_eq!(db.list_reading_progress(None, 10)?[0].updated_at, 11);
    Ok(())
}
