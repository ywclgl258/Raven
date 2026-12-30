//! SQLite FTS4 maintenance. Only the action identifier comes from JNI. All identifiers,
//! expressions and DDL are static here, never derived from search text or stored records.
use crate::{put_int, put_text, wire::Reader};
use regex::Regex;
use std::sync::LazyLock;

mod backup;
#[cfg(feature = "sqlite")]
mod catalog;
#[cfg(feature = "sqlite")]
#[allow(dead_code)]
pub mod connection;
#[cfg(feature = "sqlite")]
mod cutover;
#[cfg(feature = "sqlite")]
mod file_transfer;
#[cfg(feature = "sqlite")]
mod live;
pub mod mutations;
mod open_counts;
mod preferences_pb;
mod queries;
mod schema;
mod search_pages;
mod shelves;
#[cfg(all(test, feature = "sqlite"))]
mod sqlite_schema_tests;
#[cfg(feature = "sqlite")]
mod startup;
mod stats;
mod subscriptions;
pub mod transaction;

const TABLE: &str = "library_search_fts";
const INSERT:&str = "INSERT INTO library_search_fts (source, site_id, target_id, media_id, kind, title, subtitle, url, page_number, position_ms, search_text, sync_key)";
const REMOTE:&str = "CASE WHEN src.site_id <> 'local' AND (src.url LIKE 'https://%' OR src.url LIKE 'http://%') THEN src.url ELSE '' END";

fn create(modern: bool) -> String {
    let columns = [
        "source",
        "site_id",
        "target_id",
        "media_id",
        "kind",
        "title",
        "subtitle",
        "url",
        "page_number",
        "position_ms",
        "search_text",
        "sync_key",
    ];
    let mut options: Vec<_> = columns
        .iter()
        .map(|col| {
            let ty = if matches!(*col, "page_number" | "position_ms") {
                "INTEGER"
            } else {
                "TEXT"
            };
            format!("`{col}` {ty} NOT NULL")
        })
        .collect();
    options.push("tokenize=unicode61".into());
    for col in columns {
        if col != "search_text" && (modern || col != "sync_key") {
            options.push(format!("notindexed=`{col}`"));
        }
    }
    options.push("prefix=`2,3,4`".into());
    format!(
        "CREATE VIRTUAL TABLE IF NOT EXISTS `{TABLE}` USING FTS4({})",
        options.join(", ")
    )
}

#[derive(Clone, Copy)]
struct Source {
    name: &'static str,
    keys: &'static [&'static str],
    site: &'static str,
    target: &'static str,
    media: &'static str,
    kind: &'static str,
    title: &'static str,
    subtitle: &'static str,
    url: &'static str,
    page: &'static str,
    position: &'static str,
    search: Option<&'static str>,
}

const DEFAULT: Source = Source {
    name: "",
    keys: &["site_id", "media_id"],
    site: "src.site_id",
    target: "src.media_id",
    media: "src.media_id",
    kind: "''",
    title: "src.title",
    subtitle: "''",
    url: REMOTE,
    page: "0",
    position: "-1",
    search: None,
};
const ENTRY: Source = Source {
    keys: &["id"],
    target: "src.id",
    ..DEFAULT
};
const SHELF: Source = Source {
    site: "''",
    media: "''",
    title: "src.name",
    url: "''",
    ..ENTRY
};
const WATCH:Source=Source{name:"watch_progress",kind:"CASE WHEN src.quality GLOB 'track:[0-9]*' AND substr(src.quality, 7) NOT GLOB '*[^0-9]*' THEN 'AUDIO' ELSE 'VIDEO' END",..DEFAULT};
const LOCAL:Source=Source{
    name:"local_media_metadata",keys:&["local_id"],site:"'local'",target:"src.local_id",media:"src.local_id",kind:"'COMIC'",
    title:"COALESCE(src.title, '')",subtitle:"COALESCE(src.author, '')",url:"''",
    search:Some("COALESCE(src.title, '') || ' ' || COALESCE(src.author, '') || ' ' || COALESCE(src.series, '') || ' ' || COALESCE(src.language, '') || ' ' || COALESCE(src.tags_json, '')"),..DEFAULT
};
const LEGACY: &[Source] = &[
    Source {
        name: "favorites",
        keys: &["site_id", "kind", "target_id"],
        target: "src.target_id",
        media: "src.target_id",
        kind: "src.kind",
        ..DEFAULT
    },
    WATCH,
    Source {
        name: "reading_progress",
        kind: "src.kind",
        subtitle: "COALESCE(src.series_title, '')",
        ..DEFAULT
    },
    Source {
        name: "shelves",
        ..SHELF
    },
    Source {
        name: "smart_shelves",
        ..SHELF
    },
    Source {
        name: "shelf_items",
        keys: &["shelf_id", "site_id", "media_id"],
        kind: "src.kind",
        ..DEFAULT
    },
    Source {
        name: "page_bookmarks",
        subtitle: "src.note",
        page: "src.page",
        ..ENTRY
    },
    Source {
        name: "time_bookmarks",
        kind: "'VIDEO'",
        subtitle: "src.label",
        position: "src.position_ms",
        ..ENTRY
    },
    Source {
        name: "image_favorites",
        title: "src.media_title",
        url: "''",
        page: "src.page_index",
        ..ENTRY
    },
    Source {
        name: "download_items",
        kind: "src.kind",
        ..ENTRY
    },
    Source {
        name: "media_likes",
        kind: "src.kind",
        subtitle: "src.author_name",
        ..DEFAULT
    },
    Source {
        name: "tag_translations",
        keys: &["source", "namespace", "raw_slug"],
        target: "src.raw_slug",
        site: "''",
        media: "''",
        title: "src.chinese_name",
        subtitle: "src.raw_slug",
        url: "''",
        ..DEFAULT
    },
    Source {
        name: "series_follows",
        keys: &["site_id", "series_id"],
        target: "src.series_id",
        media: "src.series_id",
        kind: "'SERIAL_COMIC'",
        ..DEFAULT
    },
];

fn all() -> impl Iterator<Item = &'static Source> {
    LEGACY.iter().chain([&LOCAL])
}

impl Source {
    fn key(&self, alias: &str) -> String {
        let mut key = format!("hex('{}')", self.name);
        for col in self.keys {
            key.push_str(&format!(" || 'x' || hex({alias}.{col})"));
        }
        key
    }
    fn projection(&self) -> String {
        let search = self
            .search
            .map(str::to_owned)
            .unwrap_or_else(|| format!("{} || ' ' || {}", self.title, self.subtitle));
        [
            format!("'{}'", self.name).as_str(),
            self.site,
            self.target,
            self.media,
            self.kind,
            self.title,
            self.subtitle,
            self.url,
            self.page,
            self.position,
            &search,
            &self.key("src"),
        ]
        .join(", ")
    }
    fn drop_triggers(&self, sql: &mut Vec<String>) {
        for operation in ["insert", "update", "delete"] {
            sql.push(format!(
                "DROP TRIGGER IF EXISTS library_search_sync_{}_{operation}",
                self.name
            ));
        }
    }
    fn install(&self, sql: &mut Vec<String>) {
        static FIELD: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"src\.([a-z_]+)").unwrap());
        let p = self.projection();
        let mut fields = Vec::new();
        for field in FIELD.captures_iter(&p) {
            let name = field.get(1).unwrap().as_str();
            if !fields.contains(&name) {
                fields.push(name);
            }
        }
        let changed = fields
            .iter()
            .map(|col| format!("OLD.{col} IS NOT NEW.{col}"))
            .collect::<Vec<_>>()
            .join(" OR ");
        let prefix = format!(
            "CREATE TRIGGER IF NOT EXISTS library_search_sync_{}",
            self.name
        );
        let table = format!("`{}`", self.name);
        let insert = format!("{INSERT} VALUES ({});", p.replace("src.", "NEW."));
        let delete = |alias| format!("DELETE FROM {TABLE} WHERE sync_key = {};", self.key(alias));
        sql.push(format!(
            "{prefix}_insert AFTER INSERT ON {table} BEGIN {} {insert} END",
            delete("NEW")
        ));
        sql.push(format!(
            "{prefix}_update AFTER UPDATE ON {table} WHEN {changed} BEGIN {} {insert} END",
            delete("OLD")
        ));
        sql.push(format!(
            "{prefix}_delete AFTER DELETE ON {table} BEGIN {} END",
            delete("OLD")
        ));
    }
    fn fill(&self, sql: &mut Vec<String>) {
        sql.push(format!(
            "{INSERT} SELECT {} FROM `{}` AS src",
            self.projection(),
            self.name
        ));
    }
}

pub fn maintenance_sql(action: i32) -> Option<Vec<String>> {
    let mut sql = Vec::new();
    match action {
        8 => {
            sql.push(create(false));
            for source in LEGACY {
                source.install(&mut sql);
                source.fill(&mut sql);
            }
        }
        9 => LOCAL.install(&mut sql),
        11 => {
            WATCH.drop_triggers(&mut sql);
            WATCH.install(&mut sql);
            sql.push(format!(
                "DELETE FROM {TABLE} WHERE source = 'watch_progress'"
            ));
            WATCH.fill(&mut sql);
        }
        10 | 12..=14 => {
            if matches!(action, 10 | 13) {
                for s in all() {
                    s.drop_triggers(&mut sql);
                }
            }
            if action == 10 {
                sql.push(format!("DROP TABLE IF EXISTS `{TABLE}`"));
                sql.push(create(true));
            }
            if matches!(action, 10 | 12) {
                for s in all() {
                    s.install(&mut sql);
                }
            }
            if matches!(action, 10 | 14) {
                sql.push(format!("DELETE FROM `{TABLE}`"));
                for s in all() {
                    s.fill(&mut sql);
                }
            }
        }
        _ => return None,
    }
    Some(sql)
}

fn maintenance(action: i32) -> Option<Vec<u8>> {
    maintenance_sql(action).map(encode_statements)
}

fn encode_statements(sql: Vec<String>) -> Vec<u8> {
    let mut out = Vec::new();
    put_int(&mut out, sql.len() as i32);
    for statement in sql {
        put_text(&mut out, &statement);
    }
    out
}

fn search(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let fragment = r.text()?;
    let limit = r.int()?.clamp(0, 200);
    r.finish()?;
    let mut out = Vec::new();
    put_text(&mut out, &prefix_terms(fragment));
    put_int(&mut out, limit);
    Some(out)
}

fn prefix_terms(fragment: &str) -> String {
    static TOKEN: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"[\p{L}\p{N}][\p{L}\p{M}\p{N}]*").unwrap());
    TOKEN
        .find_iter(fragment)
        .take(16)
        .map(|it| format!("search_text:{}*", it.as_str().to_lowercase()))
        .collect::<Vec<_>>()
        .join(" ")
}

// A hidden chapter hides the series and other known chapters for this site only.
// Keep this shared by FTS, recent progress, unread counts and the privacy snapshot.
const HIDDEN_LIBRARY_CTE: &str = "WITH hidden_members AS (
    SELECT items.site_id, items.media_id
    FROM shelf_items AS items JOIN shelves ON shelves.id = items.shelf_id
    WHERE shelves.is_hidden = 1
), reading_works AS (
    -- Older backups could persist a blank series id. Match Kotlin isBlank before deriving the parent.
    SELECT site_id, media_id, COALESCE(CASE
        WHEN length(trim(series_id, char(9,10,11,12,13,28,29,30,31,32,160,5760,8192,8193,8194,8195,8196,8197,8198,8199,8200,8201,8202,8232,8233,8239,8287,12288))) > 0
            THEN series_id END, CASE
        WHEN kind = 'SERIAL_COMIC' AND instr(media_id, ':') > 1
            THEN substr(media_id, 1, instr(media_id, ':') - 1)
        ELSE media_id END) AS work_id
    FROM reading_progress
), hidden_works AS (
    SELECT site_id, media_id AS work_id FROM hidden_members
    UNION
    SELECT site_id, CASE
        WHEN instr(media_id, ':') > 1 THEN substr(media_id, 1, instr(media_id, ':') - 1)
        ELSE media_id
    END AS work_id
    FROM hidden_members
    UNION
    SELECT reading_works.site_id, reading_works.work_id
    FROM reading_works JOIN hidden_members
        ON hidden_members.site_id = reading_works.site_id AND hidden_members.media_id = reading_works.media_id
), hidden_media AS (
    SELECT site_id, work_id AS media_id FROM hidden_works
    UNION
    SELECT reading_works.site_id, reading_works.media_id
    FROM reading_works JOIN hidden_works
        ON hidden_works.site_id = reading_works.site_id AND hidden_works.work_id = reading_works.work_id
)
";

// Bind every value on the existing Room connection. Only cardinalities cross this boundary.
fn page(mut r: Reader<'_>, complete: bool) -> Option<Vec<u8>> {
    let excluded = r.int()?;
    let hidden = r.int()?;
    r.finish()?;
    page_query(excluded, hidden, complete, false)
}

fn page_query(
    excluded: i32,
    hidden: i32,
    complete: bool,
    include_filters: bool,
) -> Option<Vec<u8>> {
    if !(-1..=200).contains(&excluded) || !(0..=995 - excluded.max(0)).contains(&hidden) {
        return None;
    }
    let slots = |n: i32| {
        std::iter::repeat_n("?", n as usize)
            .collect::<Vec<_>>()
            .join(",")
    };
    let predicate = match excluded {
        -1 => "library_search_fts MATCH ?".to_owned(),
        0 => "instr(lower(search_text), lower(?)) > 0".to_owned(),
        n => format!(
            "rowid NOT IN ({}) AND instr(lower(search_text), lower(?)) > 0",
            slots(n)
        ),
    };
    let filters = if !include_filters {
        ""
    } else if hidden == 0 {
        ", NULL AS shelf_site, NULL AS shelf_filter"
    } else {
        ", CASE WHEN source = 'smart_shelves' THEN (
            SELECT site_id_filter FROM smart_shelves WHERE id = library_search_fts.target_id
        ) END AS shelf_site, CASE WHEN source = 'smart_shelves' THEN (
            SELECT filter_json FROM smart_shelves WHERE id = library_search_fts.target_id
        ) END AS shelf_filter"
    };
    let query = format!(
        "SELECT rowid, source, site_id, target_id, media_id, kind, title, subtitle, url,
         CASE WHEN source = 'reading_progress' THEN COALESCE((
             SELECT current_page FROM reading_progress WHERE site_id = library_search_fts.site_id
             AND media_id = library_search_fts.media_id), 0) ELSE page_number END AS page_number,
         CASE WHEN source = 'watch_progress' THEN COALESCE((
             SELECT position_ms FROM watch_progress WHERE site_id = library_search_fts.site_id
             AND media_id = library_search_fts.media_id), -1) ELSE position_ms END AS position_ms{filters}
         FROM library_search_fts WHERE {predicate} AND rowid <= ?"
    );
    let mut out = Vec::new();
    if complete {
        let hidden_slots = if hidden == 0 {
            "SELECT NULL WHERE 0".to_owned()
        } else {
            slots(hidden)
        };
        let sql = format!("{HIDDEN_LIBRARY_CTE}{query}
AND (? OR (
    CASE
        WHEN library_search_fts.source = 'smart_shelves'
            THEN COALESCE((SELECT ss.site_id_filter FROM smart_shelves ss WHERE ss.id = library_search_fts.target_id), '')
        ELSE library_search_fts.site_id
    END NOT IN ({hidden_slots})
    AND NOT EXISTS (
        SELECT 1 FROM shelves WHERE shelves.is_hidden = 1
        AND library_search_fts.source = 'shelves' AND shelves.id = library_search_fts.target_id
    )
    AND NOT EXISTS (
        SELECT 1 FROM hidden_media WHERE hidden_media.site_id = library_search_fts.site_id
        AND hidden_media.media_id = library_search_fts.media_id
    )
))
ORDER BY rowid DESC LIMIT ?");
        put_text(&mut out, &sql);
    } else {
        // Original operation 52 returns two fragments for hosts with a static Room CTE.
        put_text(&mut out, &query);
        put_text(&mut out, &slots(hidden));
    }
    Some(out)
}

pub fn run(kind: i32, data: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(data);
    match kind {
        50 => {
            let mode = r.int()?;
            r.finish()?;
            maintenance(mode)
        }
        51 => search(r),
        52 => page(r, false),
        500 => queries::select(r, false),
        501 => shelves::order(r),
        502 => shelves::summaries(r),
        503 => page(r, true),
        504 => queries::select(r, true),
        505 => shelves::visible(r),
        506 => backup::removed_favorites(r),
        507 => schema::plan(r),
        508 => backup::locked_export(r),
        509 => backup::favorite_delta(r),
        510 => open_counts::run(r),
        511 => mutations::priority_changes(r),
        512 => search_pages::next(r),
        513 => subscriptions::saved_search(r),
        #[cfg(feature = "sqlite")]
        550..=566 | 568 => live::run(kind, data),
        567 => preferences_pb::run(data),
        #[cfg(feature = "sqlite")]
        569 => cutover::run(r),
        #[cfg(feature = "sqlite")]
        571..=573 => catalog::run(kind, r),
        #[cfg(feature = "sqlite")]
        574 | 575 => startup::run(kind, r),
        570 if data == 1_i32.to_be_bytes() => Some(stats::template()),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn schema_versions_and_maintenance_batches() {
        for (action, expected) in [
            (8, 53),
            (9, 3),
            (10, 101),
            (11, 8),
            (12, 42),
            (13, 42),
            (14, 15),
        ] {
            let buf = maintenance(action).unwrap();
            let mut r = Reader(&buf);
            assert_eq!(r.int(), Some(expected));
            for _ in 0..expected {
                assert!(!r.text().unwrap().is_empty());
            }
            assert!(r.finish().is_some());
        }
        assert!(maintenance(99).is_none());
        assert!(!create(false).contains("notindexed=`sync_key`"));
        assert!(create(true).contains("notindexed=`sync_key`"));
    }
    #[test]
    fn fts_visibility_covers_all_page_types_and_binding_limits() {
        let page = |excluded: i32, hidden: i32| {
            let mut request = Vec::new();
            put_int(&mut request, excluded);
            put_int(&mut request, hidden);
            run(503, &request)
        };
        for excluded in [-1, 0, 1, 200] {
            for hidden in [0, 3, 995 - excluded.max(0)] {
                let result = page(excluded, hidden).unwrap();
                let mut reader = Reader(&result);
                let sql = reader.text().unwrap();
                assert!(reader.finish().is_some());
                assert!(sql.starts_with(HIDDEN_LIBRARY_CTE));
                assert_eq!(sql.contains(" MATCH "), excluded < 0);
                assert_eq!(sql.contains("rowid NOT IN"), excluded > 0);
                assert!(!sql.contains("IN ()"));
                assert!(sql.ends_with("ORDER BY rowid DESC LIMIT ?"));
                assert_eq!(
                    sql.matches('?').count() as i32,
                    4 + excluded.max(0) + hidden
                );
            }
        }
        for (excluded, hidden) in [(-2, 0), (201, 0), (-1, -1), (200, 796)] {
            assert!(page(excluded, hidden).is_none());
        }
    }

    #[test]
    fn fts_input_never_becomes_an_operator() {
        let mut buf = Vec::new();
        put_text(&mut buf, "'OR* -漫画 \"A\" (news:tag)");
        put_int(&mut buf, 1000);
        let result = run(51, &buf).unwrap();
        let mut r = Reader(&result);
        assert_eq!(r.text(),Some("search_text:or* search_text:漫画* search_text:a* search_text:news* search_text:tag*"));
        assert_eq!(r.int(), Some(200));
    }
}
