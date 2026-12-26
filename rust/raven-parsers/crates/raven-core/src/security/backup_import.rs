//! Op 776 authenticates before inspecting any JSON. Iterate borrowed JSON rows so
//! over-limit collections never become JVM lists or a second Rust document tree.
use super::backup_crypto::{decrypt_with, error, frame, FORMAT_LEGACY_R34V};
use crate::wire::{unique_object, Reader};
use serde::de::{Error, SeqAccess, Visitor};
use serde::{Deserialize, Deserializer};
use serde_json::value::RawValue;
use std::collections::{HashMap, HashSet};
mod legacy;
#[cfg(feature = "sqlite")]
pub(crate) mod prepared;

const INVALID: i32 = 4;
const MAX_HISTORY: usize = 500;

// Kotlin Char.isWhitespace includes the ASCII separators, and excludes NEL.
fn whitespace(c: char) -> bool {
    (c.is_whitespace() && c != '\u{85}') || ('\u{1c}'..='\u{1f}').contains(&c)
}

fn trim(value: &str) -> &str {
    value.trim_matches(whitespace)
}

// Match PortableSiteIds before a malformed privacy policy can reach a preview or journal.
fn valid_setting_value(key: &str, value: &str) -> bool {
    if value.encode_utf16().count() > 2048 {
        return false;
    }
    if !matches!(
        key,
        "hidden_site_ids"
            | "incognito_site_ids"
            | "pinned_site_ids"
            | "cross_search_site_ids"
            | "cross_search_sites"
    ) {
        return true;
    }
    let valid = |id: &str| {
        !id.chars()
            .any(|c| whitespace(c) || "[]{}\",\\'".contains(c))
    };
    let value = trim(value);
    if value.starts_with('[') {
        return serde_json::from_str::<Vec<String>>(value)
            .is_ok_and(|ids| ids.iter().all(|id| valid(trim(id))));
    }
    value.split(',').map(trim).all(|part| {
        let id = trim(
            part.strip_prefix('"')
                .and_then(|s| s.strip_suffix('"'))
                .unwrap_or(part),
        );
        valid(id)
    })
}

fn valid_id(value: &str) -> bool {
    !trim(value).is_empty() && value.encode_utf16().count() <= 2048
}

fn each<'a>(
    input: &'a RawValue,
    mut visit: impl FnMut(usize, &'a RawValue) -> Option<()>,
) -> Option<()> {
    struct Rows<F>(F);
    impl<'de, F: FnMut(usize, &'de RawValue) -> Option<()>> Visitor<'de> for Rows<F> {
        type Value = ();
        fn expecting(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
            f.write_str("backup collection")
        }
        fn visit_seq<A: SeqAccess<'de>>(mut self, mut rows: A) -> Result<(), A::Error> {
            let mut index = 0;
            while let Some(row) = rows.next_element::<&RawValue>()? {
                self.0(index, row).ok_or_else(|| A::Error::custom("invalid backup row"))?;
                index += 1;
            }
            Ok(())
        }
    }
    let mut parser = serde_json::Deserializer::from_str(input.get());
    parser.deserialize_seq(Rows(&mut visit)).ok()
}

fn bounded(rows: &RawValue, max: usize) -> Option<()> {
    each(rows, |i, row| {
        (i < max && row.get().starts_with('{')).then_some(())
    })
}

fn unique_ids(rows: &RawValue, max: usize) -> Option<HashSet<String>> {
    #[derive(Deserialize)]
    struct Record {
        id: String,
    }
    let mut ids = HashSet::new();
    each(rows, |i, row| {
        let record: Record = serde_json::from_str(row.get()).ok()?;
        (i < max && valid_id(&record.id) && ids.insert(record.id)).then_some(())
    })?;
    Some(ids)
}

fn grouped(rows: &RawValue, max: usize, shelves: Option<&HashSet<String>>) -> Option<()> {
    #[derive(Deserialize)]
    struct Group {
        #[serde(rename = "siteId")]
        site: String,
    }
    #[derive(Deserialize)]
    struct Item {
        #[serde(rename = "shelfId")]
        shelf: String,
    }
    let mut groups = HashMap::new();
    each(rows, |_, row| {
        let group = if let Some(ids) = shelves {
            let item: Item = serde_json::from_str(row.get()).ok()?;
            ids.contains(&item.shelf).then_some(item.shelf)?
        } else {
            serde_json::from_str::<Group>(row.get()).ok()?.site
        };
        let count = groups.entry(group).or_insert(0usize);
        *count += 1;
        (*count <= max).then_some(())
    })
}

// Match ReadingProgress.workId, including older serial comics without a seriesId.
fn record_work(
    works: &mut HashSet<String>,
    media: &str,
    series: Option<&str>,
    kind: Option<&str>,
) -> Option<()> {
    if !valid_id(media) {
        return None;
    }
    let work = match series.filter(|s| !trim(s).is_empty()) {
        Some(id) if !valid_id(id) => return None,
        Some(id) => id,
        None if kind == Some("SERIAL_COMIC") => media
            .split_once(':')
            .map(|(prefix, _)| prefix)
            .filter(|prefix| !trim(prefix).is_empty())
            .unwrap_or(media),
        None => media,
    };
    if !works.contains(work) {
        works.insert(work.to_owned());
    }
    (works.len() <= MAX_HISTORY).then_some(())
}

fn readings(rows: &RawValue) -> Option<()> {
    #[derive(Deserialize)]
    #[serde(rename_all = "camelCase")]
    struct Reading {
        site_id: String,
        media_id: String,
        series_id: Option<String>,
        kind: Option<String>,
    }
    let mut sites = HashMap::new();
    each(rows, |_, row| {
        let reading: Reading = serde_json::from_str(row.get()).ok()?;
        record_work(
            sites.entry(reading.site_id).or_default(),
            &reading.media_id,
            reading.series_id.as_deref(),
            reading.kind.as_deref(),
        )
    })
}

fn native(plain: &[u8], settings: &HashSet<&str>) -> Option<()> {
    let root: HashMap<String, &RawValue> = unique_object(plain)?;
    if root.get("schemaVersion").is_some_and(|v| v.get() != "1")
        || root.get("exportedAt")?.get().parse::<i64>().ok()? < 0
    {
        return None;
    }
    if let Some(version) = root.get("appVersion") {
        if serde_json::from_str::<String>(version.get())
            .ok()?
            .encode_utf16()
            .count()
            > 128
        {
            return None;
        }
    }
    if let Some(raw) = root.get("settings") {
        let values: HashMap<String, String> = unique_object(raw.get().as_bytes())?;
        for (key, value) in values {
            let order = key
                .strip_prefix("legacy_subscription_order_")
                .is_some_and(|s| {
                    !s.is_empty()
                        && s.chars()
                            .all(|c| c.is_alphanumeric() || matches!(c, '-' | '_'))
                });
            if !(order || settings.contains(key.as_str())) || !valid_setting_value(&key, &value) {
                return None;
            }
        }
    }
    let shelves = match root.get("shelves") {
        Some(rows) => unique_ids(rows, 1000)?,
        None => HashSet::new(),
    };
    if let Some(rows) = root.get("shelfItems") {
        grouped(rows, 50_000, Some(&shelves))?;
    }
    if let Some(rows) = root.get("readingProgress") {
        readings(rows)?;
    }
    for (key, max) in [
        ("smartShelves", 1000),
        ("savedSearches", 1000),
        ("timeBookmarks", 5000),
        ("imageFavorites", 20_000),
    ] {
        if let Some(rows) = root.get(key) {
            unique_ids(rows, max)?;
        }
    }
    for (key, max) in [
        ("pageBookmarks", 50_000),
        ("updateInbox", 10_000),
        ("customTagTranslations", 50_000),
        ("novelAnnotations", 50_000),
        ("readingSessions", 200_000),
    ] {
        if let Some(rows) = root.get(key) {
            bounded(rows, max)?;
        }
    }
    for (key, max) in [
        ("favorites", 50_000),
        ("watchProgress", MAX_HISTORY),
        ("tagSubscriptions", 5000),
        ("seriesFollows", 5000),
        ("blockedTerms", 10_000),
        ("searchHistory", 30),
    ] {
        if let Some(rows) = root.get(key) {
            grouped(rows, max, None)?;
        }
    }
    Some(())
}

pub(super) fn import(r: Reader<'_>) -> Option<Vec<u8>> {
    authenticate(r, crate::MAX_BYTES).map(|(frame, _)| frame)
}

fn authenticate(mut r: Reader<'_>, legacy_limit: usize) -> Option<(Vec<u8>, HashSet<&str>)> {
    let mut settings = HashSet::new();
    for _ in 0..r.count()? {
        settings.insert(r.text()?);
    }
    let catalog = legacy::sites(&mut r)?;
    let opened = decrypt_with(r, |format, plain| {
        if format == FORMAT_LEGACY_R34V {
            return legacy::convert(plain, &catalog, legacy_limit)
                .unwrap_or_else(|| error(INVALID));
        }
        if native(plain, &settings).is_none() {
            return error(INVALID);
        }
        frame(format, plain)
    })?;
    Some((opened, settings))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{put_int, put_text, security::backup_crypto};

    fn encrypted(magic: &str, json: &str) -> Vec<u8> {
        let mut data = Vec::new();
        for part in [magic, "0123456789abcdef", "0123456789ab"] {
            put_text(&mut data, part);
        }
        put_int(&mut data, 10);
        put_text(&mut data, "fixture");
        put_text(&mut data, json);
        let encrypted = backup_crypto::encrypt(Reader(&data)).unwrap();
        let mut packet = Vec::new();
        put_int(&mut packet, 2);
        put_text(&mut packet, "theme_mode");
        put_text(&mut packet, "hidden_site_ids");
        put_int(&mut packet, 1);
        for value in ["demo", "https://example.org", "VIDEO", "COMIC", "COMIC"] {
            put_text(&mut packet, value);
        }
        packet.extend_from_slice(&encrypted[4..]);
        put_int(&mut packet, 10);
        put_text(&mut packet, "fixture");
        packet
    }

    #[test]
    fn privacy_site_lists_require_valid_string_arrays_or_legacy_csv() {
        for value in [
            r#"["nhentai","iwara"," "]"#,
            r#"["nh\u0065ntai"]"#,
            "[]",
            " NHENTAI, iwara, ,",
            r#""nhentai","iwara""#,
        ] {
            let json = serde_json::json!({"exportedAt":1, "settings":{"hidden_site_ids":value}})
                .to_string();
            let mut input = encrypted("RVNBK01\0", &json);
            assert_eq!(
                super::super::run(776, &mut input),
                Some(frame(1, json.as_bytes()))
            );
        }
        for value in [
            "[nhentai]",
            "[\"nhentai\",]",
            "[null]",
            "[42]",
            "[\"nhentai\"]x",
            "nhentai]",
            "[\"nhentai,iwara\"]",
        ] {
            for (magic, key) in [
                ("RVNBK01\0", "hidden_site_ids"),
                ("R34VBK01", "cross_search_sites"),
            ] {
                let json =
                    serde_json::json!({"exportedAt":1, "settings":{(key):value}}).to_string();
                let mut input = encrypted(magic, &json);
                assert_eq!(super::super::run(776, &mut input), Some(error(INVALID)));
            }
        }
    }

    #[test]
    fn authenticated_import_rejects_invalid_settings_limits_and_truncation_before_decoding() {
        let shelves = (0..=1000)
            .map(|id| serde_json::json!({ "id": id.to_string() }))
            .collect::<Vec<_>>();
        let oversized = serde_json::json!({"exportedAt":1,"shelves":shelves}).to_string();
        let history = format!(
            r#"{{"exportedAt":1,"searchHistory":[{}{{"siteId":"a"}}]}}"#,
            r#"{"siteId":"a"},"#.repeat(30)
        );
        for json in [
            &oversized[..],
            &history,
            r#"{"exportedAt":-1}"#,
            r#"{"exportedAt":1,"settings":{"hidden_site_ids":"demo"},"settings":{}}"#,
            r#"{"exportedAt":1,"settings":{"hidden_site_ids":"demo","hidden_site_ids":""}}"#,
            r#"{"exportedAt":1,"shelves":[{"id":"private"}],"shelv\u0065s":[]}"#,
            r#"{"exportedAt":1}{}"#,
            r#"{"exportedAt":0,"settings":{"account_token":"x"}}"#,
            r#"{"exportedAt":1,"shelfItems":[{"shelfId":"orphan"}]}"#,
            r#"{"exportedAt":1,"imageFavorites":[{"id":"duplicate"},{"id":"duplicate"}]}"#,
        ] {
            let mut input = encrypted("RVNBK01\0", json);
            let mut wrong = input.clone();
            *wrong.last_mut().unwrap() ^= 1;
            assert_eq!(super::super::run(776, &mut wrong), Some(error(2)));
            let mut truncated = input[..input.len() - 1].to_vec();
            assert!(super::super::run(776, &mut truncated).is_none());
            assert_eq!(super::super::run(776, &mut input), Some(error(INVALID)));
            assert!(input.iter().all(|b| *b == 0));
        }
        let valid = br#"{"exportedAt":1,"settings":{"theme_mode":"dark"},"shelves":[{"id":"x"}],"shelfItems":[{"siteId":"demo","shelfId":"x"}]}"#;
        let mut input = encrypted("RVNBK01\0", std::str::from_utf8(valid).unwrap());
        assert_eq!(super::super::run(776, &mut input), Some(frame(1, valid)));
    }

    #[test]
    fn reading_limit_counts_works_per_site_and_keeps_serial_chapters() {
        let chapters = (0..=MAX_HISTORY)
            .map(|id| {
                serde_json::json!({
                    "siteId":"demo", "kind":"SERIAL_COMIC", "mediaId":format!("work:{id}")
                })
            })
            .collect::<Vec<_>>();
        let mut root = serde_json::json!({"exportedAt":1,"readingProgress":chapters});
        let accepted = |value: &serde_json::Value| {
            native(value.to_string().as_bytes(), &HashSet::new()).is_some()
        };
        assert!(accepted(&root));
        for row in root["readingProgress"].as_array_mut().unwrap() {
            row["kind"] = "COMIC".into();
        }
        assert!(!accepted(&root));
        root["readingProgress"][0]["seriesId"] = "work:1".into();
        assert!(accepted(&root));
        root["readingProgress"][0]["seriesId"] = "\u{1c}".into();
        assert!(!accepted(&root));
        root["readingProgress"][0]["siteId"] = "other".into();
        assert!(accepted(&root));

        let rows = (0..=MAX_HISTORY)
            .map(|id| {
                serde_json::json!({
                    "entry":{"mediaKind":"GALLERY","id":format!("work:{id}")}
                })
            })
            .collect::<Vec<_>>();
        let raw = serde_json::json!({"sites":[{"site":"demo","readings":rows}]}).to_string();
        let mut packet = encrypted("R34VBK01", &raw);
        assert_eq!(super::super::run(776, &mut packet), Some(error(INVALID)));
    }

    #[cfg(feature = "sqlite")]
    fn preview(key: &str, action: &str, write: impl FnOnce(&mut Vec<u8>)) -> Option<Vec<u8>> {
        let mut data = Vec::new();
        put_text(&mut data, action);
        put_text(&mut data, key);
        write(&mut data);
        let result = super::super::run(778, &mut data);
        assert!(data.iter().all(|b| *b == 0));
        result
    }

    #[cfg(feature = "sqlite")]
    #[test]
    fn prepared_first_row_cannot_expand_unbounded_nested_media() {
        let json = format!(
            r#"{{"exportedAt":1,"updateInbox":[{{"item":{{"tags":[{{"slug":"{}"}}]}}}}]}}"#,
            "x".repeat(256 << 10)
        );
        assert_eq!(
            preview("fixture-ticket-4", "OPEN", |p| p
                .extend(encrypted("RVNBK01\0", &json))),
            Some(error(INVALID))
        );
    }

    #[cfg(feature = "sqlite")]
    #[test]
    fn prepared_ticket_is_immutable_paged_and_revocable() {
        let key = "fixture-ticket-1";
        let json = format!(
            r#"{{"exportedAt":1,"readerPreferences":[{}{{"mediaId":"last"}}]}}"#,
            "{},".repeat(150)
        );
        let open = || {
            preview(key, "OPEN", |data| {
                data.extend(encrypted("RVNBK01\0", &json))
            })
        };
        let result = open().unwrap();
        let mut meta = Reader(&result);
        assert_eq!(meta.int(), Some(1));
        assert_eq!(meta.int(), Some(1));
        assert_eq!(meta.text(), Some(r#"{"exportedAt":1}"#));
        assert_eq!(meta.count(), Some(1));
        assert_eq!(meta.text(), Some("readerPreferences"));
        meta.finish().unwrap();
        assert_eq!(open(), Some(error(5)));
        let page = |ticket, name, offset| {
            preview(ticket, "PAGE", |p| {
                put_text(p, name);
                put_int(p, offset);
            })
        };
        let section = "readerPreferences";
        let first = page(key, section, 0).unwrap();
        assert_eq!(Reader(&first).int(), Some(150));
        assert_eq!(page(key, section, 0), Some(first));
        let last = page(key, section, 150).unwrap();
        let mut tail = Reader(&last);
        assert_eq!(tail.int(), Some(0));
        assert_eq!(
            tail.text(),
            Some(r#"{"exportedAt":1,"readerPreferences":[{"mediaId":"last"}]}"#)
        );
        tail.finish().unwrap();
        assert!(page(key, section, 151).is_none());
        assert!(page(key, section, -1).is_none());
        assert!(page(key, "settings", 0).is_none());
        assert!(page("fixture-ticket-2", section, 0).is_none());
        assert!(preview(key, "MERGE", |p| {
            put_int(p, -1);
            p.extend(0i64.to_be_bytes());
        })
        .is_none());
        for _ in 0..2 {
            assert!(preview(key, "CLOSE", |_| {}).is_some());
            assert!(page(key, section, 0).is_none());
        }
    }

    #[test]
    fn legacy_import_maps_short_clips_and_rejects_crossover_and_overflow() {
        let raw = r#"{"at":3,"sites":[{"site":" Demo ","watches":[
            {"id":"a","path":"/a","pos":15,"dur":15,"ended":false},
            {"id":"b","pos":15,"dur":15}]}],"settings":{"quality":"HD"}}"#;
        let mut packet = encrypted("R34VBK01", raw);
        let out = super::super::run(776, &mut packet).unwrap();
        let mut result = Reader(&out);
        assert_eq!(result.int(), Some(1));
        assert_eq!(result.int(), Some(FORMAT_LEGACY_R34V));
        let value: serde_json::Value = serde_json::from_slice(result.bytes().unwrap()).unwrap();
        assert_eq!(value["watchProgress"][0]["positionMs"], 15000);
        assert_eq!(value["watchProgress"][0]["url"], "https://example.org/a");
        assert_eq!(value["watchProgress"][0]["completed"], false);
        assert_eq!(value["watchProgress"][1]["completed"], true);
        assert_eq!(value["settings"]["preferred_quality"], "HD");
        assert_eq!(value["shelves"][0]["id"], "watch-later");
        assert_eq!(value["shelves"][0]["name"], "稍后看");
        assert_eq!(value["shelves"][0]["isSystem"], true);
        assert_eq!(result.int(), Some(0));
        result.finish().unwrap();
        for invalid in [
            raw.replace("15", "9223372036854775807"),
            raw.replace("\"path\"", "\"site\":\"other\",\"path\""),
            raw.replace("quality", "cookie"),
            raw.replace("\"at\":3", "\"personal\":{\"shelves\":[]}"),
            raw.replace(
                "\"at\":3",
                r#""personal":{"shelves":[{"id":"watch-later"},{"id":"x"},{"id":"x"}]}"#,
            ),
        ] {
            let mut input = encrypted("R34VBK01", &invalid);
            assert_eq!(super::super::run(776, &mut input), Some(error(INVALID)));
        }
    }

    #[test]
    fn legacy_personal_maps_into_one_payload_and_keeps_generated_ids_stable() {
        let shelf = serde_json::json!({"source":"Demo","name":"近期","rule":"RECENT"});
        let search = serde_json::json!({
            "query":"demo", "name":"旧搜索", "sources":["Demo"], "singleSiteScope":"MODEL",
            "filter":{"minDurationSec":61,"year":2024}, "languages":{"Demo":"CHINESE_JAPANESE"}
        });
        let media = serde_json::json!({
            "id":"a","site":" Demo ","url":"/a","mediaKind":"gallery","duration":"1:02:03",
            "tagSlugs":["x","y"],"thumbWidth":1000,"thumbHeight":100
        });
        let raw = serde_json::json!({"at":500,"personal":{
            "shelves":[{"id":"watch-later","name":"Queue","coverKey":"demo:gallery:a",
                "entries":[{"video":media,"at":8},{"video":media,"at":7,"addedAt":2,"completed":true}]}],
            "smartShelves":[shelf,shelf], "savedSearches":[search,search],
            "bookmarks":[{"video":media,"page":3,"offset":123}],
            "timeBookmarks":[{"id":"t","video":media,"positionMs":15,"note":"x","group":"g"}],
            "imageFavorites":[{"video":media,"pageUrl":"/img","page":4}],
            "inboxes":{"Demo":{"entries":[{"video":media,"read":true}]}},
            "searchUpdates":{"b88cfde4-234e-3a7e-8944-090021c83508":{"entries":[{"video":media}]}},
            "readerModes":{"Demo":"RIGHT_TO_LEFT"}, "readingBehaviors":{"Demo":{}},
            "readerPreferences":{"demo:gallery:a:b":{"mode":"LTR","start":"last"}},
            "playbackPreferences":{"Demo":{"seekStepMs":12500}}
        }}).to_string();
        let out = super::super::run(776, &mut encrypted("R34VBK01", &raw)).unwrap();
        let mut result = Reader(&out);
        assert_eq!(result.int(), Some(1));
        assert_eq!(result.int(), Some(FORMAT_LEGACY_R34V));
        let payload = result.bytes().unwrap();
        assert_eq!(result.int(), Some(0));
        result.finish().unwrap();
        assert!(native(payload, &HashSet::new()).is_some());
        let v: serde_json::Value = serde_json::from_slice(payload).unwrap();
        assert_eq!(v["shelves"][0]["coverCompositeKey"], "demo:a");
        assert_eq!(v["shelfItems"][0]["addedAt"], 8);
        assert_eq!(v["shelfItems"][1]["addedAt"], 2);
        assert_eq!(v["shelfItems"][1]["position"], 1);
        assert_eq!(v["shelfItems"][1]["durationSeconds"], 3723);
        assert_eq!(
            v["smartShelves"][0]["id"],
            "14c977f7-541a-3560-bb5f-ec0e86a8a85b"
        );
        assert_eq!(
            v["smartShelves"][1]["id"],
            "5d36671e-020f-393d-9651-02a55d9cb7ae"
        );
        assert_eq!(
            v["savedSearches"][0]["id"],
            "b88cfde4-234e-3a7e-8944-090021c83508"
        );
        assert_eq!(
            v["savedSearches"][1]["id"],
            "0803f320-3fdd-32df-aec6-c86961cd9f57"
        );
        assert_eq!(v["savedSearches"][0]["scope"], "AUTHOR");
        let filters = &v["savedSearches"][0]["filters"];
        assert_eq!(filters["siteLanguages"]["demo"], "CHINESE_AND_JAPANESE");
        assert_eq!(filters["minDurationMinutes"], 2);
        assert_eq!(v["pageBookmarks"][0]["id"], "demo:a:3");
        assert_eq!(v["timeBookmarks"][0]["groupName"], "g");
        assert_eq!(v["imageFavorites"][0]["pageUrl"], "https://example.org/img");
        assert_eq!(v["updateInbox"][0]["id"], "sub:demo:a");
        assert_eq!(v["updateInbox"][0]["item"]["tags"][1]["slug"], "y");
        assert_eq!(v["updateInbox"][1]["sourceLabel"], "旧搜索");
        assert_eq!(v["updateInbox"][1]["item"]["kind"], "COMIC");
        assert_eq!(v["readerPreferences"][0]["mode"], "RTL");
        assert_eq!(v["readerPreferences"][0]["volumeKeyPaging"], true);
        assert_eq!(v["readerPreferences"][0]["keepScreenOn"], false);
        assert_eq!(v["readerPreferences"][1]["mediaId"], "a:b");
        assert_eq!(v["readerPreferences"][1]["startPosition"], "LAST");
        assert_eq!(v["playbackPreferences"][0]["seekStepSeconds"], 12);
    }

    #[test]
    fn legacy_personal_rejects_invalid_rows_and_shared_inbox_overflow() {
        for personal in [
            r#"{"readerModes":{"demo":"unknown"}}"#,
            r#"{"readerPreferences":{"key-without-site":{}}}"#,
            r#"{"readerPreferences":{"demo:a":{"fit":"bad"}}}"#,
            r#"{"readerPreferences":{"demo:a":{"start":"bad"}}}"#,
            r#"{"playbackPreferences":{"demo":{"defaultRate":"bad"}}}"#,
            r#"{"smartShelves":[{"rule":"unknown"}]}"#,
            r#"{"smartShelves":[{"id":"x"},{"id":"x"}]}"#,
            r#"{"savedSearches":[{"id":"a"},{"id":"a"}]}"#,
            r#"{"savedSearches":[{"languages":{"demo":"bad"}}]}"#,
            r#"{"bookmarks":[{"video":{"id":"foo","site":"other"}}]}"#,
            r#"{"imageFavorites":[{"video":{"id":"x","site":"demo"}},{"video":{"id":"x","site":"demo"}}]}"#,
            r#"{"timeBookmarks":[{"id":"a","video":{"id":"v","site":"demo"}},{"id":"a","video":{"id":"w","site":"demo"}}]}"#,
        ] {
            let raw = format!(r#"{{"personal":{personal}}}"#);
            let mut packet = encrypted("R34VBK01", &raw);
            assert_eq!(super::super::run(776, &mut packet), Some(error(INVALID)));
        }
        let item = serde_json::json!({"video":{"site":"demo","id":"abc"}});
        let raw = serde_json::json!({"personal":{
            "inboxes":{"demo":{"entries":vec![&item;5000]}},
            "searchUpdates":{"saved":{"entries":vec![&item;5001]}}
        }})
        .to_string();
        let mut packet = encrypted("R34VBK01", &raw);
        assert_eq!(super::super::run(776, &mut packet), Some(error(INVALID)));
    }

    #[test]
    fn legacy_oversized_mapping_returns_original_only_after_validating_tail() {
        // Repeating the shelf ID in each mapped row expands a small legal input past 16 MiB.
        let entries = (0..8200)
            .map(|n| {
                serde_json::json!({
                    "video":{"id":n.to_string(),"site":"demo"}
                })
            })
            .collect::<Vec<_>>();
        let mut raw = serde_json::json!({"personal":{"shelves":[
            {"id":"watch-later","name":"Queue"},
            {"id":"x".repeat(2048),"name":"Long","entries":entries}
        ]}});
        let plain = raw.to_string();
        let mut packet = encrypted("R34VBK01", &plain);
        assert_eq!(
            super::super::run(776, &mut packet),
            Some(frame(FORMAT_LEGACY_R34V, plain.as_bytes()))
        );
        #[cfg(feature = "sqlite")]
        {
            let key = "fixture-ticket-3";
            let result = preview(key, "OPEN", |p| p.extend(encrypted("R34VBK01", &plain))).unwrap();
            assert_eq!(Reader(&result).int(), Some(1));
            assert!(result.len() < 1024);
            let page = preview(key, "PAGE", |p| {
                put_text(p, "shelfItems");
                put_int(p, 8199);
            })
            .unwrap();
            let mut tail = Reader(&page);
            assert_eq!(tail.int(), Some(0));
            assert!(tail.text().unwrap().contains(r#""mediaId":"8199""#));
            preview(key, "CLOSE", |_| {}).unwrap();
        }
        raw["personal"]["readerModes"] = serde_json::json!({"demo":"unknown"});
        let mut packet = encrypted("R34VBK01", &raw.to_string());
        assert_eq!(super::super::run(776, &mut packet), Some(error(INVALID)));
    }
}
