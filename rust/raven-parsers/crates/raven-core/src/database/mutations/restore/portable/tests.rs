use super::super::{collection, COLLECTIONS};
use super::*;
use serde_json::json;

fn map(kind: i32, json: &str) -> Option<Row> {
    row(kind, serde_json::from_str(json).unwrap())
}

fn assert_bindings(kind: i32, input: &str, expected: serde_json::Value) {
    let values = map(kind, input).unwrap_or_else(|| panic!("invalid {kind} row"));
    let (table, _) = collection(kind).unwrap();
    assert_eq!(
        values.len(),
        table.fields.split(',').count(),
        "{}",
        table.name
    );
    let actual = values
        .iter()
        .map(|v| match v {
            Value::Null => serde_json::Value::Null,
            Value::Text(s) => json!(s),
            Value::Integer(n) => json!(n),
            Value::Real(f) => json!(f),
            Value::Blob(_) => panic!("unexpected blob"),
        })
        .collect::<Vec<_>>();
    assert_eq!(json!(actual), expected, "{}", table.name);
}

#[test]
fn older_rows_bind_in_sql_order_with_portable_defaults() {
    let rows = [
        (
            651,
            r#"{"siteId":"s","mediaId":"m","url":"u","title":"t","positionMs":1,"durationMs":2,"updatedAt":3}"#,
            json!(["s", "m", "u", "t", "", 1, 2, 3, 0, null]),
        ),
        (
            672,
            r#"{"siteId":"s","mediaId":"a:b","url":"u","title":"t","currentPage":1,"totalPages":8,"updatedAt":4}"#,
            json!(["s", "a:b", "u", "t", "", "COMIC", 1, 8, 0, 4, 0, null, null, null]),
        ),
        (
            522,
            r#"{"siteId":"s","targetId":"m","url":"u","title":"t","kind":"AUTHOR","addedAt":2,"extra":{"z":"一","a":"二"}}"#,
            json!([
                "s",
                "AUTHOR",
                "m",
                "t",
                "u",
                "",
                2,
                r#"{"z":"一","a":"二"}"#
            ]),
        ),
        (
            510,
            r#"{"id":"p","name":"n","createdAt":5000000000,"coverCompositeKey":"\u001c"}"#,
            json!([
                "p",
                "n",
                "",
                0,
                0,
                null,
                5_000_000_000_i64,
                5_000_000_000_i64,
                0
            ]),
        ),
        (
            652,
            r#"{"shelfId":"p","siteId":"s","mediaId":"m","url":"u","kind":"VIDEO","title":"t"}"#,
            json!(["p", "s", "m", "u", "VIDEO", "t", "", 0, 0, 0, null, null, null]),
        ),
        (
            511,
            r#"{"id":"p","name":"n","rule":"RECENT"}"#,
            json!(["p", "n", "RECENT", null, null, 0, 0, ""]),
        ),
        (
            512,
            r#"{"id":"p","siteId":"s","mediaId":"m","url":"u","title":"t","page":17}"#,
            json!(["p", "s", "m", "u", "t", "", 17, 0, 0, "", 0]),
        ),
        (
            513,
            r#"{"id":"p","siteId":"s","mediaId":"m","url":"u","title":"t","positionMs":17,"endPositionMs":17}"#,
            json!(["p", "s", "m", "u", "t", "", 17, 0, "", "", 0, null]),
        ),
        (
            514,
            r#"{"id":"p","siteId":"s","mediaId":"m","mediaTitle":"t","pageUrl":"u","imageUrl":"i","pageIndex":3}"#,
            json!(["p", "s", "m", "t", "u", "i", 3, 0]),
        ),
        (
            515,
            r#"{"siteId":"s","slug":"slug","label":"\u00a0","url":"u"}"#,
            json!(["s", "slug", "TAG", "slug", "u", 0, 0, null, null, null]),
        ),
        (
            516,
            r#"{"siteId":"s","seriesId":"m","title":"t","url":"u","seenChapterIds":["1","2","1"]}"#,
            json!([
                "s",
                "m",
                "t",
                "u",
                "",
                0,
                null,
                r#"["1","2","1"]"#,
                0,
                null,
                null
            ]),
        ),
        (
            517,
            r#"{"id":"p","name":"n","siteIds":["s"],"lastCheckedAt":0}"#,
            json!([
                "p",
                "n",
                "",
                "ALL",
                r#"["s"]"#,
                null,
                "NEWEST",
                "ALL",
                r#"{"includeTags":[],"excludeTags":[],"category":null,"brand":null,"year":null,"month":null,"minDurationMinutes":null,"maxDurationMinutes":null,"minPages":null,"maxPages":null,"minRating":null,"publishedFrom":null,"publishedTo":null,"siteLanguages":{}}"#,
                0,
                0,
                r#"["s"]"#
            ]),
        ),
        (
            653,
            r#"{"id":"p","sourceKind":"SAVED_SEARCH","sourceId":"q","sourceLabel":"n","item":{"siteId":"s","id":"m","url":"u","kind":"COMIC","title":"t"},"discoveredAt":4}"#,
            json!([
                "p",
                "SAVED_SEARCH",
                "q",
                "n",
                "s",
                "m",
                r#"{"siteId":"s","id":"m","url":"u","kind":"COMIC","title":"t","coverUrl":"","coverAspectRatio":null,"durationSeconds":null,"pageCount":null,"views":null,"likes":null,"rating":null,"dateLabel":null,"author":null,"tags":[],"language":null,"previewUrl":null,"extra":{}}"#,
                4,
                0
            ]),
        ),
        (
            518,
            r#"{"siteId":"*","term":" Word "}"#,
            json!(["*", " Word ", 0]),
        ),
        (
            654,
            r#"{"siteId":"*","query":" Q ","searchedAt":28}"#,
            json!(["*", " Q ", "ALL", 28]),
        ),
        (519, "{}", json!(["*", 1.0, 2.0, 10, 90, "auto", 0, 0, 0])),
        (
            520,
            "{}",
            json!([
                "*", "", "STRIP", "WIDTH", "RESUME", 0, 0, 0, 0, 0, 1, -1, "NONE", 100, 0, 80, 0,
                1, 0, "CLASSIC", 0, 0, 1, "OBSIDIAN", "SLIDE", null
            ]),
        ),
        (
            521,
            r#"{"namespace":" ARTIST ","rawSlug":" ABC ","chineseName":" 中文 ","intro":" 词条 "}"#,
            json!(["USER_CUSTOM", "artist", "abc", "中文", "词条", 0]),
        ),
        (
            648,
            r#"{"siteId":"s","mediaId":"m","chapterId":" C ","color":" ","note":" 文字 "}"#,
            json!([0, "s", "m", "C", "", 0, 0, -1, -1, null, "文字", null, 0, 0]),
        ),
        (
            650,
            r#"{"siteId":"s","mediaId":"m","mediaKind":" novel ","mediaTitle":" 书 ","startedAt":42,"durationMs":19}"#,
            json!(["s", "m", "书", "NOVEL", 42, 19, 0]),
        ),
    ];
    assert_eq!(rows.len(), COLLECTIONS.len());
    for (&(_, kind), (mapped, input, expected)) in COLLECTIONS.iter().zip(rows) {
        assert_eq!(kind, mapped);
        assert_bindings(kind, input, expected);
    }
}

#[test]
fn merge_receives_raw_series_ids_and_optional_timestamps() {
    assert_bindings(
        672,
        r#"{"siteId":"s","mediaId":"work:chapter","title":"t","url":"u","kind":"SERIAL_COMIC",
            "currentPage":2,"totalPages":3,"scrollOffsetPx":-4,"updatedAt":9,"seriesTitle":"work","seriesUrl":"/work"}"#,
        json!([
            "s",
            "work:chapter",
            "u",
            "t",
            "",
            "SERIAL_COMIC",
            2,
            3,
            -4,
            9,
            0,
            null,
            "work",
            "/work"
        ]),
    );
    assert_bindings(
        652,
        r#"{"shelfId":"p","siteId":"s","mediaId":"m","url":"u","kind":"VIDEO","title":"t",
            "coverUrl":"cover","position":4,"addedAt":13,"completed":true,"durationSeconds":45,
            "pageCount":null,"completionChangedAt":9000000000}"#,
        json!([
            "p",
            "s",
            "m",
            "u",
            "VIDEO",
            "t",
            "cover",
            4,
            13,
            1,
            45,
            null,
            9_000_000_000_i64
        ]),
    );
    assert_bindings(
        515,
        r#"{"siteId":"s","slug":"a","label":" A ","scope":"AUTHOR","url":"u","sortOrder":6,
            "createdAt":13,"lastCheckedAt":15,"avgUpdateIntervalMs":16,"nextCheckAfterMs":18}"#,
        json!(["s", "a", "AUTHOR", " A ", "u", 6, 13, 15, 16, 18]),
    );
}

#[test]
fn preference_sanitization_and_kotlin_float_precision() {
    assert_bindings(
        519,
        r#"{"siteId":null,"defaultSpeed":1.1,"longPressSpeed":3.7,"seekStepSeconds":1,
        "gestureSensitivitySeconds":60,"preferredQuality":"  HD ","autoFullscreen":true,"subtitleOffsetMs":12000}"#,
        json!([
            "*",
            f64::from(1.1_f32),
            f64::from(3.7_f32),
            5,
            60,
            "HD",
            1,
            0,
            10000
        ]),
    );
    assert_bindings(
        520,
        r#"{"siteId":"s","mediaId":"  ","mode":"RTL","fit":"ORIGINAL","startPosition":"LAST",
        "combineCover":true,"volumeKeyPaging":true,"keepScreenOn":false,"brightnessPercent":14,
        "colorFilter":"WARM_EYE_CARE","colorFilterIntensity":-5,"autoScrollSpeedDp":500,"spreadPageOffset":2,
        "spreadPageShift":1,"tapZonePreset":" custom  ","stripPageGapDp":55,"autoWebtoonDetect":false,
        "backgroundPalette":" paper ","pageAnimation":" ","tapZoneActions":" {} "}"#,
        json!([
            "s",
            "",
            "RTL",
            "ORIGINAL",
            "LAST",
            0,
            1,
            0,
            1,
            0,
            0,
            14,
            "WARM_EYE_CARE",
            0,
            0,
            300,
            1,
            1,
            1,
            "CUSTOM",
            48,
            0,
            0,
            "PAPER",
            "SLIDE",
            "{}"
        ]),
    );
}

#[test]
fn explicit_baselines_and_normalized_filters() {
    assert_bindings(
        517,
        r#"{"id":"a","name":"n","siteIds":["s"],"lastCheckedAt":8,"baselinedSiteIds":[],
        "filters":{"year":2024,"siteLanguages":{"z":"ALL","a":"CHINESE"},"future":"ignored"}}"#,
        json!([
            "a",
            "n",
            "",
            "ALL",
            r#"["s"]"#,
            null,
            "NEWEST",
            "ALL",
            r#"{"includeTags":[],"excludeTags":[],"category":null,"brand":null,"year":2024,"month":null,"minDurationMinutes":null,"maxDurationMinutes":null,"minPages":null,"maxPages":null,"minRating":null,"publishedFrom":null,"publishedTo":null,"siteLanguages":{"z":"ALL","a":"CHINESE"}}"#,
            0,
            8,
            "[]"
        ]),
    );
    assert_bindings(
        511,
        r#"{"id":"a","name":"n","rule":"UNFINISHED","siteIdFilter":"s","mediaKindFilter":"PHOTO",
        "filterSpec":{"includeTags":[" A","a","A","  "],"siteIds":[" Foo ","bar","FOO"],"mediaKinds":["photo"," Photo "],"completedState":" any "}}"#,
        json!([
            "a",
            "n",
            "UNFINISHED",
            "PHOTO",
            "s",
            0,
            0,
            r#"{"includeTags":["A","a"],"excludeTags":[],"siteIds":["foo","bar"],"mediaKinds":["PHOTO"],"offlineOnly":false,"completedState":"ANY","updatedWithinDays":0}"#
        ]),
    );
}

#[test]
fn inbox_drops_unknown_metadata_and_fills_nested_defaults() {
    let input = r#"{"id":"p","sourceKind":"SERIES_FOLLOW","sourceId":"q","sourceLabel":"n",
        "item":{"siteId":"s","id":"m","url":"u","kind":"VIDEO","title":"t","future":true,
        "tags":[{"slug":"m"},{"slug":"n","label":""}],"author":{"id":"a","name":"b"},
        "coverAspectRatio":1.25,"rating":4.8,"extra":{"z":"1","a":"2"}},"discoveredAt":7,"isRead":true}"#;
    assert_bindings(
        653,
        input,
        json!([
            "p",
            "SERIES_FOLLOW",
            "q",
            "n",
            "s",
            "m",
            r#"{"siteId":"s","id":"m","url":"u","kind":"VIDEO","title":"t","coverUrl":"","coverAspectRatio":1.25,"durationSeconds":null,"pageCount":null,"views":null,"likes":null,"rating":4.8,"dateLabel":null,"author":{"id":"a","name":"b","role":"","url":"","avatarUrl":""},"tags":[{"slug":"m","label":"m","namespace":"","url":"","count":null},{"slug":"n","label":"","namespace":"","url":"","count":null}],"language":null,"previewUrl":null,"extra":{"z":"1","a":"2"}}"#,
            7,
            1
        ]),
    );
}

#[test]
fn invalid_types_or_unknown_enums_fail_the_entire_row() {
    for (kind, input) in [
        (0, "{}"),
        (510, r#"{"id":"p","name":"n","isHidden":null}"#),
        (510, r#"{"id":"p"}"#),
        (
            517,
            r#"{"id":"a","name":"n","siteIds":["s"],"mediaKind":"TAG"}"#,
        ),
        (
            517,
            r#"{"id":"a","name":"n","siteIds":["s"],"filters":{"siteLanguages":{"s":"NEW"}}}"#,
        ),
        (519, r#"{"defaultSpeed":1e50}"#),
        (519, r#"{"seekStepSeconds":2147483648}"#),
        (520, r#"{"siteId":" "}"#),
        (520, r#"{"mode":"UNKNOWN"}"#),
        (520, r#"{"combineCover":1}"#),
        (
            522,
            r#"{"siteId":"s","targetId":"m","url":"u","title":"t","kind":"SERIAL_COMIC","addedAt":2}"#,
        ),
    ] {
        assert!(map(kind, input).is_none(), "accepted {input}");
    }
}
