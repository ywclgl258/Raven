//! Import the committed Android preference snapshot into a new, unpublished v21 copy.
//! The v20 store lives in raven_preferences.db, independently of raven.db.

use crate::{PrivacySettings, SettingValue, KEY_MIGRATED_FROM_DATASTORE_V1};
use raven_model::CoreError;
use rusqlite::{params, Connection};

const SOURCE_MARKER: &str = "prefs_import_state";

fn database(error: rusqlite::Error) -> CoreError {
    CoreError::Database(format!("Legacy preference database: {error}"))
}

fn invalid() -> CoreError {
    // A malformed source may contain secrets even in a field with a familiar name.
    CoreError::Database("Invalid Android preference snapshot".into())
}

// Only the names and wire types of public preferences are eligible. Restore metadata,
// serialized portable settings, WebDAV account state and unknown keys stay in v20.
fn expected_type(scope: &str, key: &str) -> Result<Option<&'static str>, CoreError> {
    for prefix in ["site_language_", "site_explore_filter_"] {
        if let Some(site) = key.strip_prefix(prefix) {
            if site.is_empty()
                || site != scope
                || site.trim() != site
                || site.chars().any(char::is_control)
            {
                return Err(invalid());
            }
            return Ok(Some("string"));
        }
    }
    let kind = match key {
        SOURCE_MARKER => "string",
        "active_site_id"
        | "audio_equalizer_bands"
        | "cross_search_site_ids"
        | "default_resize_mode"
        | "default_site_id"
        | "download_view"
        | "favorites_group_mode"
        | "novel_font_family"
        | "novel_page_animation"
        | "novel_typography"
        | "pending_storage_location"
        | "pinned_site_ids"
        | "preferred_quality"
        | "section_open_counts"
        | "seen_tutorials"
        | "site_open_counts"
        | "startup_default_site_id"
        | "storage_location"
        | "tag_dict_etag"
        | "tag_dict_release_tag"
        | "theme_mode" => "string",
        "app_lock_enabled"
        | "audio_equalizer_enabled"
        | "auto_continue_queue"
        | "auto_delete_read_chapters"
        | "auto_fullscreen"
        | "auto_pip_enabled"
        | "auto_update_check"
        | "autoplay_video"
        | "background_audio_playback"
        | "background_subscription_sync"
        | "block_tags_globally"
        | "blocked_terms_enabled"
        | "download_unmetered_only"
        | "dynamic_color_enabled"
        | "dynamic_site_sorting"
        | "haptic_feedback"
        | "incognito_mode"
        | "privacy_screen_secure"
        | "rail_extended"
        | "reader_auto_split_wide_pages"
        | "reader_show_status_bar"
        | "reader_tap_zones_enabled"
        | "reduce_motion"
        | "reduce_transparency"
        | "seek_cache_enabled"
        | "site_switch_tutorial_seen"
        | "stream_cache_enabled"
        | "tag_dict_auto_sync"
        | "translate_tags"
        | "ui_sound_effects_enabled"
        | "update_notifications_enabled" => "boolean",
        "audio_playback_speed"
        | "default_playback_speed"
        | "subtitle_bottom_margin_fraction"
        | "subtitle_font_scale"
        | "subtitle_stroke_alpha" => "float",
        "app_lock_timeout_seconds"
        | "audio_seek_step_seconds"
        | "image_load_concurrency"
        | "offline_cleanup_days"
        | "reader_image_upscale_scale"
        | "reader_memory_budget_mb"
        | "reader_prefetch_pages"
        | "series_auto_cache_count"
        | "series_retention_max_chapters"
        | "volume_boost_percent" => "int",
        "tag_dict_updated_at" | "webdav_last_sync_at" => "long",
        "hidden_site_ids" | "incognito_site_ids" => "stringset",
        _ => return Ok(None),
    };
    if scope != "global" {
        return Err(invalid());
    }
    Ok(Some(kind))
}

// LegacyDataStoreImporter exposes numeric settings as strings and sets as sorted
// JSON so legacy and shared readers can use the same setting_get_string call.
fn decoded(kind: &str, raw: String) -> Result<SettingValue, CoreError> {
    match kind {
        "boolean" => raw.parse().map(SettingValue::Bool).map_err(|_| invalid()),
        "stringset" => {
            let values: Vec<String> = serde_json::from_str(&raw).map_err(|_| invalid())?;
            let ids = crate::privacy_settings::normalize_sites(values);
            if ids.iter().any(|s| s.chars().any(char::is_control)) {
                return Err(invalid());
            }
            serde_json::to_string(&ids)
                .map(SettingValue::String)
                .map_err(|_| invalid())
        }
        "string" => Ok(SettingValue::String(raw)),
        "int" if raw.parse::<i32>().is_ok() => Ok(SettingValue::String(raw)),
        "long" if raw.parse::<i64>().is_ok() => Ok(SettingValue::String(raw)),
        "float" if raw.parse::<f32>().is_ok_and(f32::is_finite) => Ok(SettingValue::String(raw)),
        _ => Err(invalid()),
    }
}

fn store(
    conn: &Connection,
    key: &str,
    value: &SettingValue,
    updated_at: i64,
) -> Result<(), CoreError> {
    let (kind, text) = value.encode()?;
    let inserted = conn
        .execute(
            "INSERT INTO app_settings (key,value_type,value_text,updated_at) VALUES (?1,?2,?3,?4)",
            params![key, kind, text, updated_at],
        )
        .map_err(database)?;
    if inserted != 1 {
        return Err(invalid());
    }
    Ok(())
}

fn mirror(
    conn: &Connection,
    key: &str,
    value: &SettingValue,
    updated_at: i64,
) -> Result<(), CoreError> {
    let target = match (key, value) {
        ("incognito_mode", _) => "privacy.global_incognito",
        ("incognito_site_ids", _) => "privacy.site_incognito_ids",
        ("hidden_site_ids", _) => "privacy.hidden_site_ids",
        ("reduce_motion", _) => "ui.reduce_motion",
        ("reduce_transparency", _) => "ui.reduce_transparency",
        ("startup_default_site_id", SettingValue::String(site)) => {
            return store(
                conn,
                "browse.default_site_id",
                &SettingValue::String(site.trim().to_owned()),
                updated_at,
            );
        }
        ("theme_mode", SettingValue::String(raw)) => {
            let theme = raw.to_ascii_uppercase();
            if matches!(theme.as_str(), "DARK" | "LIGHT" | "SYSTEM") {
                store(
                    conn,
                    "ui.theme_mode",
                    &SettingValue::String(theme),
                    updated_at,
                )?;
            }
            return Ok(());
        }
        ("storage_location", SettingValue::String(raw)) => {
            let mode = raw.to_ascii_uppercase();
            if matches!(mode.as_str(), "PRIVATE" | "SHARED") {
                store(
                    conn,
                    "storage.root_mode",
                    &SettingValue::String(mode),
                    updated_at,
                )?;
            }
            return Ok(());
        }
        // browse_settings already falls back to active_site_id. Keep that value
        // separate from the startup default and any subsequent public switch.
        _ => return Ok(()),
    };
    store(conn, target, value, updated_at)
}

pub(super) fn import(
    source: &Connection,
    destination: &Connection,
    now_ms: i64,
    legacy_file_present: bool,
) -> Result<(), CoreError> {
    let mut statement = source
        .prepare("SELECT scope,key,type,value,updated_at FROM preference_values ORDER BY scope,key")
        .map_err(database)?;
    let mut rows = statement.query([]).map_err(database)?;
    let mut completed = false;
    while let Some(row) = rows.next().map_err(database)? {
        let scope: String = row.get(0).map_err(database)?;
        let key: String = row.get(1).map_err(database)?;
        let Some(expected) = expected_type(&scope, &key)? else {
            continue;
        };
        let kind: String = row.get(2).map_err(database)?;
        if kind != expected {
            return Err(invalid());
        }
        let raw: String = row.get(3).map_err(database)?;
        let updated_at: i64 = row.get(4).map_err(database)?;
        if key == SOURCE_MARKER {
            // Android writes the lowercase SHA-256 of the old DataStore file last.
            // Later SQLite edits or deletions do not refresh that digest.
            if completed
                || raw.len() != 64
                || !raw.bytes().all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f'))
            {
                return Err(invalid());
            }
            completed = true;
            continue;
        }
        let value = decoded(&kind, raw)?;
        store(destination, &key, &value, updated_at)?;
        mirror(destination, &key, &value, updated_at)?;
    }
    // activateSqlitePreferenceStore skips its entire protobuf import on a clean
    // installation. Only a checked absence can make the old marker optional.
    if legacy_file_present && !completed {
        return Err(CoreError::Database(
            "Android preference import is incomplete".into(),
        ));
    }
    PrivacySettings::load(destination)?;
    store(
        destination,
        KEY_MIGRATED_FROM_DATASTORE_V1,
        &SettingValue::Bool(true),
        now_ms,
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::RavenDb;
    use std::error::Error;

    fn source() -> rusqlite::Result<Connection> {
        let source = Connection::open_in_memory()?;
        source.execute_batch(
            "CREATE TABLE preference_values (
              scope TEXT NOT NULL, key TEXT NOT NULL, type TEXT NOT NULL, value TEXT NOT NULL,
              updated_at INTEGER NOT NULL, PRIMARY KEY (scope, key));
             INSERT INTO preference_values VALUES
               ('global','prefs_import_state','string',lower(hex(zeroblob(32))),1);",
        )?;
        Ok(source)
    }

    fn migrate(
        source: &Connection,
        db: &RavenDb,
        legacy_file_present: bool,
    ) -> Result<(), CoreError> {
        let mut conn = db.lock_conn()?;
        let tx = conn.transaction().map_err(database)?;
        import(source, &tx, 99, legacy_file_present)?;
        tx.commit().map_err(database)
    }

    #[test]
    fn typed_snapshot_keeps_privacy_and_site_selection_without_copying_account_state(
    ) -> Result<(), Box<dyn Error>> {
        let source = source()?;
        source.execute_batch(
            r#"INSERT INTO preference_values VALUES
              ('global','incognito_mode','boolean','true',2),
              ('global','incognito_site_ids','stringset','["jmcomic"," asmr100 ","jmcomic"]',3),
              ('global','hidden_site_ids','stringset','["hanime1","hitomi"]',4),
              ('global','active_site_id','string','ehentai',5),
              ('global','startup_default_site_id','string',' copynovel ',6),
              ('global','theme_mode','string','light',7),
              ('global','storage_location','string','shared',8),
              ('global','reduce_transparency','boolean','true',9),
              ('global','reduce_motion','boolean','false',10),
              ('global','reader_prefetch_pages','int','9',11),
              ('global','tag_dict_updated_at','long','1234567890123',12),
              ('global','audio_playback_speed','float','1.25',13),
              ('jmcomic','site_language_jmcomic','string','zh',14),
              ('hitomi','site_explore_filter_hitomi','string','vol',15),
              ('global','legacy_portable_settings','string','excluded',16),
              ('global','webdav_auto_sync_state','string','excluded',17),
              ('global','applied_backup_restore_id','string','excluded',18),
              ('global','privacy.global_incognito','boolean','false',19),
              ('global','session','string','excluded',20);"#,
        )?;
        let db = RavenDb::open(":memory:")?;
        migrate(&source, &db, true)?;
        assert!(db.is_datastore_v1_migrated()?);
        let snapshot = db.browse_settings()?;
        assert_eq!(snapshot.startup, "copynovel");
        assert_eq!(snapshot.last, "ehentai");
        assert!(snapshot.privacy.global_incognito);
        assert_eq!(
            snapshot.privacy.hidden_site_ids,
            ["hanime1".into(), "hitomi".into()].into()
        );
        assert_eq!(
            snapshot.privacy.site_incognito_ids,
            ["asmr100".into(), "jmcomic".into()].into()
        );
        db.remember_browse_site("mangacopy")?;
        assert_eq!(db.browse_settings()?.last, "ehentai");
        for (key, expected) in [
            ("theme_mode", "light"),
            ("ui.theme_mode", "LIGHT"),
            ("storage.root_mode", "SHARED"),
            ("reader_prefetch_pages", "9"),
            ("tag_dict_updated_at", "1234567890123"),
            ("audio_playback_speed", "1.25"),
            ("site_language_jmcomic", "zh"),
            ("site_explore_filter_hitomi", "vol"),
            ("privacy.site_incognito_ids", r#"["asmr100","jmcomic"]"#),
        ] {
            assert_eq!(
                db.setting_get(key)?,
                Some(SettingValue::String(expected.into()))
            );
        }
        assert_eq!(
            db.setting_get("ui.reduce_motion")?,
            Some(SettingValue::Bool(false))
        );
        assert_eq!(
            db.setting_get("ui.reduce_transparency")?,
            Some(SettingValue::Bool(true))
        );
        assert_eq!(db.setting_get(SOURCE_MARKER)?, None);
        assert_eq!(db.setting_get("browse.active_site_id")?, None);
        let conn = db.lock_conn()?;
        assert_eq!(
            conn.query_row(
                "SELECT COUNT(*) FROM app_settings WHERE value_text='excluded'",
                [],
                |r| r.get::<_, i64>(0)
            )?,
            0
        );
        assert_eq!(
            conn.query_row(
                "SELECT updated_at FROM app_settings WHERE key='privacy.hidden_site_ids'",
                [],
                |r| r.get::<_, i64>(0)
            )?,
            4
        );
        assert_eq!(
            conn.query_row(
                "SELECT updated_at FROM app_settings WHERE key=?1",
                [KEY_MIGRATED_FROM_DATASTORE_V1],
                |r| r.get::<_, i64>(0)
            )?,
            99
        );
        assert_eq!(
            source.query_row("SELECT COUNT(*) FROM preference_values", [], |r| r
                .get::<_, i64>(0))?,
            20
        );
        Ok(())
    }

    #[test]
    fn incomplete_or_corrupt_snapshots_fail_before_publication() -> Result<(), Box<dyn Error>> {
        let db = RavenDb::open(":memory:")?;
        for invalid_row in [
            "DELETE FROM preference_values WHERE key='prefs_import_state'",
            "UPDATE preference_values SET scope='site' WHERE key='prefs_import_state'",
            "UPDATE preference_values SET value='bad' WHERE key='prefs_import_state'",
            "INSERT INTO preference_values VALUES ('global','incognito_mode','boolean','not-a-flag',1)",
            "INSERT INTO preference_values VALUES ('global','incognito_site_ids','string','[]',1)",
            "INSERT INTO preference_values VALUES ('global','hidden_site_ids','stringset','[false]',1)",
            "INSERT INTO preference_values VALUES ('global','hidden_site_ids','stringset','broken',1)",
            "INSERT INTO preference_values VALUES ('hitomi','hidden_site_ids','stringset','[]',1)",
            "INSERT INTO preference_values VALUES ('site','site_language_hitomi','string','zh',1)",
        ] {
            let source = source()?;
            source.execute_batch(
                "INSERT INTO preference_values VALUES ('global','active_site_id','string','jmcomic',1)",
            )?;
            source.execute_batch(invalid_row)?;
            assert!(migrate(&source, &db, true).is_err());
            assert!(!db.is_datastore_v1_migrated()?);
            assert_eq!(db.setting_get("active_site_id")?, None);
        }
        Ok(())
    }

    #[test]
    fn completed_empty_store_does_not_resurrect_deleted_preferences() -> Result<(), Box<dyn Error>>
    {
        let db = RavenDb::open(":memory:")?;
        let source = source()?;
        migrate(&source, &db, true)?;
        assert!(db.is_datastore_v1_migrated()?);
        assert_eq!(db.privacy_settings()?, PrivacySettings::default());
        db.setting_put("ui.theme_mode", &SettingValue::String("DARK".into()))?;
        assert!(migrate(&source, &db, true).is_err());
        assert_eq!(
            db.setting_get("ui.theme_mode")?,
            Some(SettingValue::String("DARK".into()))
        );
        Ok(())
    }

    #[test]
    fn native_install_accepts_no_marker_but_still_checks_present_values(
    ) -> Result<(), Box<dyn Error>> {
        let source = source()?;
        source.execute_batch(
            "DELETE FROM preference_values;
             INSERT INTO preference_values VALUES ('global','hidden_site_ids','stringset','[\"hitomi\"]',3);"
        )?;
        let db = RavenDb::open(":memory:")?;
        assert!(migrate(&source, &db, true).is_err());
        migrate(&source, &db, false)?;
        assert!(db.is_datastore_v1_migrated()?);
        assert!(db.privacy_settings()?.hidden_site_ids.contains("hitomi"));
        let other = RavenDb::open(":memory:")?;
        source.execute_batch(
            "INSERT INTO preference_values VALUES ('global','prefs_import_state','string','bad',1)",
        )?;
        assert!(migrate(&source, &other, false).is_err());
        assert!(!other.is_datastore_v1_migrated()?);
        assert_eq!(other.privacy_settings()?, PrivacySettings::default());
        source.execute_batch("DELETE FROM preference_values")?;
        migrate(&source, &other, false)?;
        assert!(other.is_datastore_v1_migrated()?);
        Ok(())
    }

    #[test]
    fn old_default_and_last_used_stay_distinct() -> Result<(), Box<dyn Error>> {
        let source = source()?;
        source.execute_batch(
            "INSERT INTO preference_values VALUES
             ('global','default_site_id','string','mangacopy',5),
             ('global','active_site_id','string','hitomi',6)",
        )?;
        let db = RavenDb::open(":memory:")?;
        migrate(&source, &db, true)?;
        let initial = db.browse_settings()?;
        assert_eq!(initial.startup, "mangacopy");
        assert_eq!(initial.last, "hitomi");
        db.setting_put(
            "browse.default_site_id",
            &SettingValue::String(String::new()),
        )?;
        db.remember_browse_site("jmcomic")?;
        let changed = db.browse_settings()?;
        assert!(changed.startup.is_empty());
        assert_eq!(changed.last, "jmcomic");
        Ok(())
    }

    #[test]
    fn ignored_privacy_write_rolls_back_the_entire_snapshot() -> Result<(), Box<dyn Error>> {
        let source = source()?;
        source.execute_batch(
            "INSERT INTO preference_values VALUES ('global','incognito_mode','boolean','true',3)",
        )?;
        let db = RavenDb::open(":memory:")?;
        db.lock_conn()?.execute_batch(
            "CREATE TRIGGER ignore_privacy BEFORE INSERT ON app_settings
             WHEN NEW.key='privacy.global_incognito' BEGIN SELECT RAISE(IGNORE); END;",
        )?;
        assert!(migrate(&source, &db, true).is_err());
        assert!(!db.is_datastore_v1_migrated()?);
        assert_eq!(db.setting_get("incognito_mode")?, None);
        Ok(())
    }
}
