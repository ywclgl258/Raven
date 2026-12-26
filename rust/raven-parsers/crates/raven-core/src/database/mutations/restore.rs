//! Merge one portable collection on the connection that owns the restore journal.
//! Incoming rows use the same bindings as regular SQLite writes. Local rows,
//! conflict plans and generated identities never cross the JNI boundary.
use super::*;
mod bookmarks;
mod library;
mod portable;
mod shelves;
use crate::database::{connection::Row, live, open_counts::trimmed};
use rusqlite::{params_from_iter, types::Value, Connection as Sqlite};
use std::collections::{HashMap, HashSet};
use std::hash::Hash;

const ANNOTATIONS: Table = Table {
    name: "novel_annotations", keys: 1,
    fields: "id,site_id,media_id,chapter_id,chapter_title,chapter_index,block_index,start_offset,end_offset,text_excerpt,note,color,created_at,updated_at",
};
const SESSIONS: Table = Table {
    name: "reading_sessions",
    keys: 0,
    fields: "site_id,media_id,media_title,media_kind,started_at,duration_ms,pages_read",
};

pub(crate) struct Pending {
    kind: i32,
    total: usize,
    bytes: usize,
    rows: Vec<Row>,
    parents: Option<shelves::Parents>,
}

pub(crate) const COLLECTIONS: &[(&str, i32)] = &[
    ("watchProgress", 651),
    ("readingProgress", 672),
    ("favorites", 522),
    ("shelves", 510),
    ("shelfItems", 652),
    ("smartShelves", 511),
    ("pageBookmarks", 512),
    ("timeBookmarks", 513),
    ("imageFavorites", 514),
    ("tagSubscriptions", 515),
    ("seriesFollows", 516),
    ("savedSearches", 517),
    ("updateInbox", 653),
    ("blockedTerms", 518),
    ("searchHistory", 654),
    ("playbackPreferences", 519),
    ("readerPreferences", 520),
    ("customTagTranslations", 521),
    ("novelAnnotations", 648),
    ("readingSessions", 650),
];

fn local_rows(
    db: &Sqlite,
    table: &Table,
    kind: i32,
    order: &str,
) -> Option<(Vec<Row>, &'static str)> {
    let filter = if kind == 521 {
        " WHERE source='USER_CUSTOM'"
    } else {
        ""
    };
    let mut sql = format!("SELECT {} FROM {}{filter}", table.fields, table.name);
    if !order.is_empty() {
        sql.push_str(" ORDER BY ");
        sql.push_str(order);
    }
    Some((
        crate::database::connection::query_on(db, &sql, &[]).ok()?,
        filter,
    ))
}

/// The outer transaction owns FTS and the settings journal. A malformed final
/// row also rolls back earlier collections if the caller catches the failure.
pub(crate) fn merge_prepared(
    connection: i32,
    now: i64,
    source: &crate::security::backup_import::prepared::Prepared,
) -> Option<Vec<u8>> {
    let conn = live::connection(connection)?;
    let mut db = conn.lock().ok()?;
    if db.inner.is_autocommit() || db.restore.borrow().is_some() {
        return None;
    }
    let tx = db.inner.savepoint().ok()?;
    let mut parents = None;
    let mut out = Vec::new();
    put_int(&mut out, COLLECTIONS.len() as i32);
    for &(name, kind) in COLLECTIONS {
        let (table, order) = collection(kind)?;
        let columns = table.fields.split(',').count();
        let incoming = source.collection(name).map(|json| {
            let row = portable::row(kind, json?)?;
            (row.len() == columns).then_some(row)
        });
        put_int(&mut out, kind);
        if matches!(kind, 519 | 520) {
            put_int(&mut out, stream_preferences(&tx, table, incoming)?);
            continue;
        }
        let incoming = incoming.collect::<Option<Vec<Row>>>()?;
        let (local, filter) = local_rows(&tx, table, kind, order)?;
        let count = match kind {
            510 => {
                let selected = shelves::parents(local, incoming, now)?;
                let n = i32::try_from(selected.rows.len()).ok()?;
                parents = Some(selected);
                n
            }
            652 => shelves::apply(&tx, parents.take()?, local, incoming)?,
            _ => apply(&tx, table, kind, local, incoming, filter)?,
        };
        put_int(&mut out, count);
    }
    tx.commit().ok()?;
    Some(out)
}

// Op 407 chooses the last row for each key. Applying each row in order gives
// the same result without expanding a long list of {} into 26-column rows.
fn stream_preferences(
    db: &Sqlite,
    table: &Table,
    incoming: impl Iterator<Item = Option<Row>>,
) -> Option<i32> {
    let Upsert { update, insert, .. } = table.upsert(None, &[]) else {
        return None;
    };
    let mut update = db.prepare(&update.sql).ok()?;
    let mut insert = db.prepare(&insert.sql).ok()?;
    for row in incoming {
        let row = row?;
        if update.execute(params_from_iter(&row)).ok()? == 0 {
            insert.execute(params_from_iter(&row)).ok()?;
        }
    }
    db.query_row(&format!("SELECT count(*) FROM {}", table.name), [], |row| {
        row.get(0)
    })
    .ok()
}

fn collection(kind: i32) -> Option<(&'static Table, &'static str)> {
    Some(match kind {
        510 => (&SHELVES, "is_pinned DESC,modified_at DESC"),
        652 => (&ITEMS, "shelf_id ASC,position ASC,added_at ASC"),
        511 => (&SMART, "is_pinned DESC,created_at DESC"),
        512 => (&PAGES, "created_at DESC"),
        513 => (&TIMES, "created_at DESC"),
        514 => (&IMAGES, "added_at DESC"),
        515 => (&SUBSCRIPTIONS, "site_id,sort_order,created_at"),
        516 => (&SERIES, "created_at DESC"),
        517 => (&SAVED, "created_at DESC"),
        518 => (&BLOCKED, "site_id ASC,created_at DESC"),
        519 => (&PLAYBACK, ""),
        520 => (&READERS, ""),
        521 => (&TRANSLATIONS, "updated_at DESC,raw_slug ASC"),
        653 => (&INBOX, "discovered_at DESC"),
        648 => (&ANNOTATIONS, "created_at DESC"),
        650 => (&SESSIONS, "started_at DESC"),
        651 => (&WATCH, "updated_at DESC"),
        672 => (&READING, "updated_at DESC"),
        522 => (&FAVORITES, "added_at DESC"),
        654 => (&SEARCH, "site_id ASC,searched_at DESC"),
        _ => return None,
    })
}

pub(crate) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let bytes = r.0.len();
    let connection = live::connection(r.int()?)?;
    let kind = r.int()?;
    let (table, order) = collection(kind)?;
    let columns = table.fields.split(',').count();
    let total = usize::try_from(r.int()?).ok()?;
    let offset = usize::try_from(r.int()?).ok()?;
    let (now, items) = if kind == 510 {
        (r.long()?, usize::try_from(r.int()?).ok()?)
    } else {
        (0, 0)
    };
    let count = r.count()?;
    if total > 400_000
        || offset.checked_add(count)? > total
        || (count == 0 && total != 0)
        || count > 150
    {
        return None;
    }
    let db = connection.lock().ok()?;
    if db.inner.is_autocommit() {
        return None;
    }
    let mut pending = db.restore.take().unwrap_or(Pending {
        kind,
        total,
        bytes: 0,
        rows: Vec::new(),
        parents: None,
    });
    pending.bytes = pending.bytes.checked_add(bytes)?;
    if pending.kind != kind
        || pending.total != total
        || pending.rows.len() != offset
        || pending.bytes > 96 * 1024 * 1024
    {
        return None;
    }
    for _ in 0..count {
        if r.count()? != columns {
            return None;
        }
        let row = (0..columns)
            .map(|_| live::read_value(&mut r))
            .collect::<Option<Row>>()?;
        if row.iter().any(|v| matches!(v, Value::Blob(_))) {
            return None;
        }
        pending.rows.push(row);
    }
    r.finish()?;
    let n = if pending.rows.len() < total {
        db.restore.replace(Some(pending));
        -1
    } else {
        let (local, filter) = local_rows(&db.inner, table, kind, order)?;
        match kind {
            510 => {
                let parents = shelves::parents(local, pending.rows, now)?;
                let n = parents.rows.len() as i32;
                db.restore.replace(Some(Pending {
                    kind: 652,
                    total: items,
                    bytes: 0,
                    rows: Vec::new(),
                    parents: Some(parents),
                }));
                n
            }
            652 => shelves::apply(&db.inner, pending.parents?, local, pending.rows)?,
            _ => apply(&db.inner, table, kind, local, pending.rows, filter)?,
        }
    };
    let mut out = Vec::new();
    put_int(&mut out, 1);
    put_int(&mut out, n);
    Some(out)
}

fn string(v: &Value) -> Option<&str> {
    match v {
        Value::Text(s) => Some(s),
        _ => None,
    }
}

fn mask(row: &Row, fields: &[usize]) -> i32 {
    fields.iter().enumerate().fold(0, |bits, (i, &col)| {
        bits | (i32::from(present(&row[col]).is_some()) << i)
    })
}

fn timestamp(data: &mut Vec<u8>, value: &Value) -> Option<()> {
    put_int(data, i32::from(*value != Value::Null));
    if *value != Value::Null {
        data.extend(integer(value)?.to_be_bytes());
    }
    Some(())
}

fn read_timestamp(r: &mut Reader<'_>) -> Option<Value> {
    Some(if r.int()? == 0 {
        Value::Null
    } else {
        Value::Integer(r.long()?)
    })
}

fn integer(v: &Value) -> Option<i64> {
    match v {
        Value::Integer(n) => Some(*n),
        _ => None,
    }
}

fn key<K: Eq + Hash>(keys: &mut HashMap<K, i32>, k: K) -> i32 {
    let n = keys.len() as i32;
    *keys.entry(k).or_insert(n)
}

fn header(limit: i32, local: usize, total: usize) -> Vec<u8> {
    let mut data = Vec::new();
    put_int(&mut data, limit);
    put_int(&mut data, local as i32);
    put_int(&mut data, total as i32);
    data
}

fn index(r: &mut Reader<'_>) -> Option<usize> {
    usize::try_from(r.int()?).ok()
}

fn indices(op: i32, data: &[u8]) -> Option<Vec<usize>> {
    let plan = crate::merge::run(op, data)?;
    let mut r = Reader(&plan);
    let kept = (0..r.count()?)
        .map(|_| index(&mut r))
        .collect::<Option<Vec<_>>>()?;
    r.finish()?;
    Some(kept)
}

fn apply(
    db: &Sqlite,
    table: &Table,
    kind: i32,
    mut rows: Vec<Row>,
    mut incoming: Vec<Row>,
    filter: &str,
) -> Option<i32> {
    if kind == 654 {
        for row in rows.iter_mut().chain(&mut incoming) {
            row[1] = Value::Text(trimmed(string(&row[1])?).into());
        }
    }
    if matches!(kind, 518 | 521) {
        library::normalize(&mut rows, kind)?;
        library::normalize(&mut incoming, kind)?;
    }
    let valid = |row: &Row| match kind {
        511 | 517 => present(&row[0]).is_some(),
        651 | 672 | 654 | 515 | 516 => present(&row[1]).is_some(),
        653 => present(&row[2]).is_some() && present(&row[5]).is_some(),
        512..=514 => {
            present(&row[2]).is_some()
                && integer(&row[6]).is_some_and(|v| v >= i64::from(kind == 512))
        }
        _ => true,
    };
    rows.retain(valid);
    incoming.retain(valid);
    let local = rows.len();
    rows.append(&mut incoming);
    let kept = match kind {
        512..=514 => bookmarks::resolve(db, &mut rows, local, kind)?,
        511 | 515..=521 | 653 => library::resolve(db, &mut rows, local, kind)?,
        648 => annotations(&mut rows, local)?,
        650 => sessions(&rows)?,
        672 => reading(&mut rows, local)?,
        651 | 654 | 522 => recent(&rows, local, kind)?,
        _ => return None,
    };
    let count = if kind == 672 {
        kept.iter()
            .map(|&i| (&rows[i][0], work(&rows[i])))
            .map(|(site, id)| Some((string(site)?, id?)))
            .collect::<Option<HashSet<_>>>()?
            .len()
    } else {
        kept.len()
    };
    if matches!(kind, 651 | 672) {
        normalize_progress(&mut rows, &kept, kind == 651)?;
    }
    if kind == 522 {
        favorites(db, &rows, local, &kept)?;
    } else {
        db.execute(&format!("DELETE FROM {}{filter}", table.name), [])
            .ok()?;
        let mut insert = db.prepare(&table.insert(false).sql).ok()?;
        for i in kept {
            insert.execute(params_from_iter(&rows[i])).ok()?;
        }
    }
    i32::try_from(count).ok()
}

fn sessions(rows: &[Row]) -> Option<Vec<usize>> {
    let mut data = Vec::with_capacity(8 + 12 * rows.len());
    put_int(&mut data, 200_000);
    put_int(&mut data, rows.len() as i32);
    let mut keys = HashMap::new();
    for row in rows {
        let start = integer(&row[4])?;
        let id = (
            string(&row[0])?,
            string(&row[1])?,
            string(&row[3])?,
            start,
            integer(&row[5])?,
            integer(&row[6])?,
        );
        put_int(&mut data, key(&mut keys, id));
        data.extend(start.to_be_bytes());
    }
    indices(63, &data)
}

fn annotations(rows: &mut [Row], local: usize) -> Option<Vec<usize>> {
    let mut data = header(50_000, local, rows.len());
    let mut anchors = HashMap::new();
    let mut anonymous = HashMap::new();
    for row in rows.iter() {
        let id = integer(&row[0])?;
        let created = integer(&row[12])?;
        let anchor = (
            string(&row[1])?,
            string(&row[2])?,
            string(&row[3])?,
            integer(&row[6])?,
            integer(&row[7])?,
            integer(&row[8])?,
            created,
            (created == 0).then_some(id),
        );
        data.extend(id.to_be_bytes());
        put_int(&mut data, key(&mut anchors, anchor));
        let legacy = if created == 0 {
            key(
                &mut anonymous,
                (
                    anchor.0,
                    anchor.1,
                    anchor.2,
                    string(&row[4]),
                    integer(&row[5]),
                    anchor.3,
                    anchor.4,
                    anchor.5,
                    string(&row[9]),
                    string(&row[10]),
                    string(&row[11]),
                    integer(&row[13]),
                ),
            )
        } else {
            -1
        };
        put_int(&mut data, legacy);
        put_int(&mut data, i32::from(created > 0 || id > 0));
        data.extend(integer(&row[13])?.to_be_bytes());
    }
    let plan = crate::merge::run(64, &data)?;
    let mut r = Reader(&plan);
    let mut kept = Vec::new();
    while !r.0.is_empty() {
        let i = index(&mut r)?;
        rows[i][0] = Value::Integer(r.long()?);
        kept.push(i);
    }
    Some(kept)
}

fn recent(rows: &[Row], local: usize, kind: i32) -> Option<Vec<usize>> {
    let (limit, stamp) = match kind {
        651 => (500, 7),
        522 => (50_000, 6),
        654 => (30, 3),
        _ => return None,
    };
    let source: Vec<_> = (0..rows.len())
        .filter(|&i| kind != 522 || present(&rows[i][2]).is_some())
        .collect();
    let mut data = header(limit, source.partition_point(|&i| i < local), source.len());
    let mut keys = HashMap::new();
    let mut sites = HashMap::new();
    for &i in &source {
        let row = &rows[i];
        let site = string(&row[0])?;
        let id = (
            site,
            string(&row[1])?,
            if kind == 651 { "" } else { string(&row[2])? },
        );
        put_int(&mut data, key(&mut keys, id));
        put_int(&mut data, key(&mut sites, site));
        data.extend(integer(&row[stamp])?.to_be_bytes());
    }
    Some(indices(60, &data)?.into_iter().map(|i| source[i]).collect())
}

// Updating in place preserves the folder memberships that reference favorites.
fn favorites(db: &Sqlite, rows: &[Row], local: usize, kept: &[usize]) -> Option<()> {
    let identity = |i: usize| {
        (
            string(&rows[i][0]),
            string(&rows[i][1]),
            string(&rows[i][2]),
        )
    };
    let mut original: HashMap<_, _> = (0..local).map(|i| (identity(i), i)).collect();
    let Upsert { update, insert, .. } = FAVORITES.upsert(None, &[]) else {
        return None;
    };
    let mut update = db.prepare(&update.sql).ok()?;
    let mut insert = db.prepare(&insert.sql).ok()?;
    for &i in kept {
        match original.remove(&identity(i)) {
            Some(j) if rows[i] == rows[j] => continue,
            Some(_) => update.execute(params_from_iter(&rows[i])).ok()?,
            None => insert.execute(params_from_iter(&rows[i])).ok()?,
        };
    }
    let mut delete = db.prepare(&FAVORITES.delete().sql).ok()?;
    for i in original.into_values() {
        delete
            .execute(params_from_iter(&rows[i][..FAVORITES.keys]))
            .ok()?;
    }
    Some(())
}

fn present(value: &Value) -> Option<&str> {
    string(value).filter(|s| !trimmed(s).is_empty())
}

fn work(row: &Row) -> Option<&str> {
    let media = string(&row[1])?;
    Some(present(&row[11]).unwrap_or_else(|| {
        if string(&row[5]) == Some("SERIAL_COMIC") {
            media
                .split_once(':')
                .map(|(id, _)| id)
                .filter(|s| !trimmed(s).is_empty())
                .unwrap_or(media)
        } else {
            media
        }
    }))
}

fn reading(rows: &mut [Row], local: usize) -> Option<Vec<usize>> {
    let mut data = header(500, local, rows.len());
    let mut keys = HashMap::new();
    let mut sites = HashMap::new();
    let mut works = rows.iter().map(work).collect::<Option<Vec<_>>>()?;
    works.sort_unstable_by(|a, b| a.encode_utf16().cmp(b.encode_utf16()));
    works.dedup();
    let ranks: HashMap<_, _> = works.into_iter().enumerate().map(|(i, w)| (w, i)).collect();
    for row in rows.iter() {
        let site = string(&row[0])?;
        put_int(&mut data, key(&mut keys, (site, string(&row[1])?)));
        put_int(&mut data, key(&mut sites, site));
        data.extend(integer(&row[9])?.to_be_bytes());
        put_int(&mut data, ranks[work(row)?] as i32);
        put_int(
            &mut data,
            row[11..14]
                .iter()
                .enumerate()
                .fold(0, |v, (i, f)| v | (i32::from(present(f).is_some()) << i)),
        );
    }
    let plan = crate::merge::run(68, &data)?;
    let mut r = Reader(&plan);
    let mut kept = Vec::new();
    while !r.0.is_empty() {
        let i = index(&mut r)?;
        if r.int()? != 0 {
            for field in 11..14 {
                let source = r.int()?;
                rows[i][field] = if source < 0 {
                    Value::Null
                } else {
                    rows[source as usize][field].clone()
                };
            }
        }
        kept.push(i);
    }
    Some(kept)
}

fn normalize_progress(rows: &mut [Row], kept: &[usize], watch: bool) -> Option<()> {
    let mut data = Vec::new();
    put_int(&mut data, kept.len() as i32);
    for &i in kept {
        let row = &rows[i];
        if watch {
            data.extend(integer(&row[5])?.to_be_bytes());
            data.extend(integer(&row[6])?.to_be_bytes());
            put_int(&mut data, integer(&row[8])? as i32);
            let audio = string(&row[9])
                .and_then(|s| s.strip_prefix("track:"))
                .is_some_and(|s| !s.is_empty() && s.bytes().all(|c| c.is_ascii_digit()));
            put_int(&mut data, i32::from(audio));
        } else {
            for field in [6, 7, 10] {
                put_int(&mut data, i32::try_from(integer(&row[field])?).ok()?);
            }
        }
    }
    let plan = crate::progress::run(if watch { 53 } else { 54 }, &data)?;
    let mut r = Reader(&plan);
    for &i in kept {
        let row = &mut rows[i];
        if watch {
            row[5] = Value::Integer(r.long()?);
            row[6] = Value::Integer(r.long()?);
            row[8] = Value::Integer(r.int()?.into());
        } else {
            if present(&row[11]).is_none() {
                row[11] = if work(row)? != string(&row[1])? {
                    Value::Text(work(row)?.into())
                } else {
                    Value::Null
                };
            }
            for field in [6, 7, 10] {
                row[field] = Value::Integer(r.int()?.into());
            }
        }
    }
    r.finish()
}
