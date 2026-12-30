//! Operations 571–573. Read the catalog on the live v20 connection. Kotlin receives
//! only merged works, never the five overlapping result sets or unrelated tags.
use super::{live, queries, HIDDEN_LIBRARY_CTE};
use crate::library::ShelfFilter;
use crate::{
    dictionary::write_cached_tags,
    library::catalog::{Catalog, Entry, Event},
    put_int, put_text,
    wire::{flag, Reader},
    MAX_BYTES,
};
use raven_library::{work_id, Chapter, History};
use rusqlite::{Connection, Error, Result, Row};
use std::collections::{HashMap, HashSet};

struct Visibility<'a> {
    sites: HashSet<&'a str>,
    media: HashMap<String, HashSet<String>>,
}

impl<'a> Visibility<'a> {
    fn load(db: &Connection, unlocked: bool, sites: Vec<&'a str>) -> Result<Self> {
        let mut media = HashMap::<String, HashSet<String>>::new();
        if !unlocked
            && db.query_row(
                "SELECT EXISTS(SELECT 1 FROM shelves WHERE is_hidden=1)",
                [],
                |r| r.get::<_, bool>(0),
            )?
        {
            let mut stmt = db.prepare_cached(&format!(
                "{HIDDEN_LIBRARY_CTE} SELECT site_id,media_id FROM hidden_media"
            ))?;
            let mut rows = stmt.query([])?;
            while let Some(row) = rows.next()? {
                media.entry(row.get(0)?).or_default().insert(row.get(1)?);
            }
        }
        Ok(Self {
            sites: if unlocked {
                HashSet::new()
            } else {
                sites.into_iter().collect()
            },
            media,
        })
    }

    fn allows(&self, site: &str, media: &str) -> bool {
        !self.sites.contains(site) && !self.media.get(site).is_some_and(|set| set.contains(media))
    }
}

struct Item {
    site: String,
    id: String,
    title: String,
    url: String,
    cover: String,
    kind: String,
    status: String,
    event: Event,
}

// Mirror RavenMediaTypeConverters before matching, including the VIDEO fallback for older rows.
fn media_kind(raw: String, download: bool) -> String {
    match raw.as_str() {
        "VIDEO" | "COMIC" | "PHOTO" | "AUDIO" | "NOVEL" => raw,
        "SERIAL_COMIC" if !download => raw,
        _ => "VIDEO".into(),
    }
}

impl Item {
    fn presence(&self) -> i32 {
        i32::from(!self.title.trim().is_empty())
            | (i32::from(!self.url.trim().is_empty()) << 1)
            | (i32::from(!self.cover.trim().is_empty()) << 2)
    }
}

// Reuse the schema projections and SQL ordering behind the original subscriptions.
fn visit(db: &Connection, select: i32, mut read: impl FnMut(&Row<'_>) -> Result<()>) -> Result<()> {
    let sql = queries::sql(select, 0).ok_or(Error::InvalidQuery)?;
    let mut stmt = db.prepare_cached(&sql)?;
    let mut rows = stmt.query([])?;
    while let Some(row) = rows.next()? {
        read(row)?;
    }
    Ok(())
}

struct Reading {
    item: Item,
    series: Option<String>,
    title: Option<String>,
    url: Option<String>,
    updated: i64,
}

impl Reading {
    fn work(&self) -> &str {
        work_id(self.series.as_deref(), &self.item.id, &self.item.kind)
    }
    fn title(&self) -> &str {
        if let Some(title) = self.title.as_deref() {
            return title;
        }
        let raw = &self.item.title;
        if self.work() != self.item.id {
            if let Some((title, _)) = raw.split_once(" · ").filter(|(s, _)| !s.trim().is_empty()) {
                return title;
            }
        }
        raw
    }
}

fn readings(db: &Connection, v: &Visibility<'_>, items: &mut Vec<Item>) -> Result<()> {
    let mut rows = Vec::new();
    visit(db, 503, |r| {
        let site = r.get::<_, String>(0)?;
        let id = r.get::<_, String>(1)?;
        if !v.allows(&site, &id) {
            return Ok(());
        }
        let updated = r.get(9)?;
        let series: Option<String> = r.get(11)?;
        let reading = Reading {
            item: Item {
                site,
                id,
                url: r.get(2)?,
                title: r.get(3)?,
                cover: r.get(4)?,
                kind: media_kind(r.get(5)?, false),
                status: String::new(),
                event: Event::Read {
                    updated,
                    page: i64::from(r.get::<_, i64>(6)? as i32),
                    total: i64::from(r.get::<_, i64>(7)? as i32),
                    finished: r.get(10)?,
                    series: series.is_some(),
                },
            },
            series,
            title: r.get(12)?,
            url: r.get(13)?,
            updated,
        };
        if v.allows(&reading.item.site, reading.work()) {
            rows.push(reading);
        }
        Ok(())
    })?;
    let mut history = History::default();
    for (i, row) in rows.iter().enumerate() {
        history.push(
            i,
            Chapter {
                site: &row.item.site,
                work: row.work(),
                media: &row.item.id,
                updated: row.updated,
                implicit_series: row.series.is_none(),
                has_title: row.title.is_some(),
                has_url: row.url.is_some(),
                has_fallback_title: row.title() != row.work(),
                has_cover: !row.item.cover.trim().is_empty(),
            },
        );
    }
    for merged in history.finish() {
        let last = &rows[merged.latest];
        let url = &rows[merged.url.unwrap_or(merged.latest)];
        let mut event = last.item.event;
        if let Event::Read { ref mut series, .. } = event {
            *series |= merged.set_series;
        }
        items.push(Item {
            site: last.item.site.clone(),
            id: last.work().to_owned(),
            title: rows[merged.title.unwrap_or(merged.latest)]
                .title()
                .to_owned(),
            url: url.url.as_ref().unwrap_or(&url.item.url).clone(),
            cover: rows[merged.cover].item.cover.clone(),
            kind: last.item.kind.clone(),
            status: String::new(),
            event,
        });
    }
    Ok(())
}

fn sources(db: &Connection, v: &Visibility<'_>) -> Result<Vec<Item>> {
    let mut items = Vec::new();
    visit(db, 543, |r| {
        let site = r.get::<_, String>(1)?;
        let id = r.get::<_, String>(2)?;
        if v.allows(&site, &id) {
            items.push(Item {
                site,
                id,
                url: r.get(3)?,
                kind: media_kind(r.get(4)?, false),
                title: r.get(5)?,
                cover: r.get(6)?,
                status: String::new(),
                event: Event::Saved { added: r.get(8)? },
            });
        }
        Ok(())
    })?;
    // The older media-favorites subset omits NOVEL. Keep non-work identities out.
    visit(db, 510, |r| {
        let kind = r.get::<_, String>(1)?;
        if !matches!(
            kind.as_str(),
            "VIDEO" | "COMIC" | "PHOTO" | "AUDIO" | "NOVEL"
        ) {
            return Ok(());
        }
        let site = r.get::<_, String>(0)?;
        let id = r.get::<_, String>(2)?;
        if v.allows(&site, &id) {
            items.push(Item {
                site,
                id,
                kind,
                title: r.get(3)?,
                url: r.get(4)?,
                cover: r.get(5)?,
                status: String::new(),
                event: Event::Saved { added: r.get(6)? },
            });
        }
        Ok(())
    })?;
    visit(db, 502, |r| {
        let site = r.get::<_, String>(0)?;
        let id = r.get::<_, String>(1)?;
        if v.allows(&site, &id) {
            let audio = raven_library::is_audio_track(r.get::<_, Option<String>>(9)?.as_deref());
            items.push(Item {
                site,
                id,
                title: r.get(3)?,
                url: r.get(2)?,
                cover: r.get(4)?,
                kind: if audio { "AUDIO" } else { "VIDEO" }.into(),
                status: String::new(),
                event: Event::Watch {
                    updated: r.get(7)?,
                    position: r.get(5)?,
                    duration: r.get(6)?,
                    finished: r.get(8)?,
                    audio,
                },
            });
        }
        Ok(())
    })?;
    readings(db, v, &mut items)?;
    visit(db, 547, |r| {
        let site = r.get::<_, String>(1)?;
        let id = r.get::<_, String>(2)?;
        if v.allows(&site, &id) {
            let mut status = r.get::<_, String>(7)?;
            // An empty wire status means no download. Unknown stored statuses map to QUEUED.
            if status.is_empty() {
                status = "QUEUED".into();
            }
            let kind = r.get::<_, String>(6)?;
            items.push(Item {
                site,
                id,
                title: r.get(4)?,
                url: r.get(3)?,
                cover: r.get(5)?,
                kind: media_kind(kind, true),
                event: Event::Download {
                    created: r.get(8)?,
                    updated: r.get(9)?,
                    ready: status == "COMPLETED",
                },
                status,
            });
        }
        Ok(())
    })?;
    Ok(items)
}

fn tags(db: &Connection, items: &[Item], selected: &[Entry]) -> Result<HashMap<i32, String>> {
    let keys: HashMap<_, _> = selected
        .iter()
        .map(|e| {
            let item = &items[e.kind as usize];
            ((item.site.as_str(), item.id.as_str()), e.kind)
        })
        .collect();
    let mut tags = HashMap::new();
    if !keys.is_empty() {
        let mut stmt =
            db.prepare_cached("SELECT site_id,media_id,tags_json FROM media_tag_cache")?;
        let mut rows = stmt.query([])?;
        while let Some(row) = rows.next()? {
            let site = row.get_ref(0)?.as_str().map_err(|_| Error::InvalidQuery)?;
            let media = row.get_ref(1)?.as_str().map_err(|_| Error::InvalidQuery)?;
            if let Some(&key) = keys.get(&(site, media)) {
                tags.insert(key, row.get(2)?);
            }
        }
    }
    Ok(tags)
}

fn snapshot(db: &Connection, unlocked: bool, sites: Vec<&str>) -> Result<(Vec<Item>, Vec<Entry>)> {
    if db.query_row(
        "SELECT EXISTS(SELECT 1 FROM backup_restore_journal WHERE id=1)",
        [],
        |row| row.get::<_, bool>(0),
    )? {
        return Ok((Vec::new(), Vec::new()));
    }
    let visibility = Visibility::load(db, unlocked, sites)?;
    let items = sources(db, &visibility)?;
    let mut catalog = Catalog::default();
    for (i, row) in items.iter().enumerate() {
        catalog.push(
            i32::try_from(i).map_err(|_| Error::InvalidQuery)?,
            &row.site,
            &row.id,
            row.presence(),
            row.event,
        );
    }
    let entries = catalog.finish();
    Ok((items, entries))
}

fn write_item(out: &mut Vec<u8>, items: &[Item], entry: &Entry, tags: &HashMap<i32, String>) {
    let item = &items[entry.kind as usize];
    let [title, url, cover] = entry.fields.map(|i| &items[i as usize]);
    for value in [
        &item.site,
        &item.id,
        &item.kind,
        &title.title,
        &url.url,
        &cover.cover,
    ] {
        put_text(out, value);
    }
    let status = if entry.download < 0 {
        ""
    } else {
        &items[entry.download as usize].status
    };
    put_text(out, status);
    entry.write_activity(out);
    if let Some(json) = tags.get(&entry.kind) {
        write_cached_tags(out, json, true);
    } else {
        put_int(out, 0);
    }
}

fn page(
    db: &Connection,
    unlocked: bool,
    sites: Vec<&str>,
    offset: usize,
    limit: usize,
) -> Result<Vec<u8>> {
    let mut out = Vec::new();
    put_int(&mut out, 1);
    put_int(&mut out, 0); // continuation
    put_int(&mut out, 0); // row count
    let (items, entries) = snapshot(db, unlocked, sites)?;
    let selected = entries.get(offset..).ok_or(Error::InvalidQuery)?;
    let tags = tags(db, &items, selected)?;
    let mut count = 0i32;
    for entry in selected {
        let start = out.len();
        write_item(&mut out, &items, entry, &tags);
        if out.len() > limit {
            if count == 0 {
                return Err(Error::InvalidQuery);
            }
            out.truncate(start);
            out[4..8].copy_from_slice(&1i32.to_be_bytes());
            break;
        }
        count += 1;
    }
    out[8..12].copy_from_slice(&count.to_be_bytes());
    Ok(out)
}

// 572 returns counts and covers for the whole hub. 573 returns one shelf's visible rows.
// An undecodable legacy tag row must go through the existing tolerant decoder before matching.
fn project(
    db: &Connection,
    unlocked: bool,
    sites: Vec<&str>,
    filters: &[ShelfFilter<'_>],
    previews: bool,
) -> Result<Vec<u8>> {
    let fallback = || [1i32.to_be_bytes(), 0i32.to_be_bytes()].concat();
    let (items, entries) = snapshot(db, unlocked, sites)?;
    let need_keys = filters.iter().any(ShelfFilter::needs_tags);
    let tags = if need_keys || !previews {
        tags(db, &items, &entries)?
    } else {
        HashMap::new()
    };
    let mut keys = HashMap::new();
    if need_keys {
        for (&key, json) in &tags {
            let Some(values) = crate::dictionary::cached_keys(json) else {
                return Ok(fallback());
            };
            keys.insert(key, values);
        }
    }
    let mut out = [1i32.to_be_bytes(), 1i32.to_be_bytes()].concat();
    put_int(&mut out, filters.len() as i32);
    for filter in filters {
        let mut hits = raven_library::Matches::default();
        for (i, entry) in entries.iter().enumerate() {
            let row = &items[entry.kind as usize];
            filter
                .consider(
                    &mut hits,
                    i,
                    &row.site,
                    &row.kind,
                    &entry.activity,
                    |&(ns, name)| {
                        keys.get(&entry.kind)
                            .and_then(|by_name| by_name.get(name))
                            .is_some_and(|namespaces| ns.is_empty() || namespaces.contains(ns))
                    },
                )
                .ok_or(Error::InvalidQuery)?;
        }
        let (total, order) = hits.finish(filter.limit);
        put_int(&mut out, total as i32);
        if previews {
            let covers: Vec<_> = order
                .map(|i| items[entries[i].fields[2] as usize].cover.as_str())
                .filter(|cover| !cover.trim().is_empty())
                .take(3)
                .collect();
            put_int(&mut out, covers.len() as i32);
            for cover in covers {
                put_text(&mut out, cover);
            }
        } else {
            put_int(&mut out, total.min(filter.limit) as i32);
            for i in order {
                write_item(&mut out, &items, &entries[i], &tags);
                if out.len() > MAX_BYTES {
                    return Ok(fallback());
                }
            }
        }
        if out.len() > MAX_BYTES {
            return Ok(fallback());
        }
    }
    Ok(out)
}

pub(super) fn run(kind: i32, mut r: Reader<'_>) -> Option<Vec<u8>> {
    let handle = r.int()?;
    let offset = if kind == 571 {
        usize::try_from(r.int()?).ok()?
    } else {
        0
    };
    let unlocked = flag(&mut r)?;
    let sites = r.strings()?;
    let mut filters = Vec::new();
    if kind != 571 {
        let count = r.count()?;
        if count == 0 || kind == 573 && count != 1 {
            return None;
        }
        for _ in 0..count {
            let filter = ShelfFilter::read(&mut r)?;
            if filter.limit != raven_library::SMART_SHELF_LIMIT {
                return None;
            }
            filters.push(filter);
        }
    }
    r.finish()?;
    let result = (|| -> Result<Vec<u8>> {
        let connection = live::connection(handle).ok_or(Error::InvalidQuery)?;
        let guard = connection.lock().map_err(|_| Error::InvalidQuery)?;
        let db = &guard.inner;
        // A read inside a repository transaction must see that transaction's own changes.
        let tx = if db.is_autocommit() {
            Some(db.unchecked_transaction()?)
        } else {
            None
        };
        let frame = if kind == 571 {
            page(db, unlocked, sites, offset, MAX_BYTES)?
        } else {
            project(db, unlocked, sites, &filters, kind == 572)?
        };
        if let Some(tx) = tx {
            tx.commit()?;
        }
        Ok(frame)
    })();
    Some(result.unwrap_or_else(|error| {
        let mut out = Vec::new();
        put_int(&mut out, 0);
        put_text(
            &mut out,
            &format!(
                "Smart catalog query failed ({:?})",
                error.sqlite_error_code()
            ),
        );
        out
    }))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::database::connection::Connection as Store;

    #[test]
    fn pages_are_whole_stable_records_even_with_an_active_write() -> Result<()> {
        let mut store = Store::open_in_memory()?;
        store.bootstrap_schema()?;
        let db = &store.inner;
        db.execute_batch("BEGIN IMMEDIATE;
            INSERT INTO favorites VALUES ('s','NOVEL','a','one','u','c',9,'{}'),('s','PHOTO','b','two','u','c',8,'{}');")?;
        let first = page(db, false, vec![], 0, 100)?;
        let next = page(db, false, vec![], 1, 100)?;
        let full = page(db, false, vec![], 0, MAX_BYTES)?;
        assert_eq!(&first[4..12], &[0, 0, 0, 1, 0, 0, 0, 1]);
        assert_eq!(&next[4..12], &[0, 0, 0, 0, 0, 0, 0, 1]);
        assert_eq!(&full[12..], [&first[12..], &next[12..]].concat());
        assert!(page(db, false, vec![], 3, 100).is_err());
        assert!(page(db, false, vec![], 0, 20).is_err());
        assert_eq!(page(db, false, vec!["s"], 0, 100)?.len(), 12);
        db.execute_batch("ROLLBACK;")?;
        assert_eq!(page(db, false, vec![], 0, 100)?.len(), 12);
        Ok(())
    }

    #[test]
    fn direct_catalog_rejects_bad_requests_and_closed_handles() {
        let packet = |values: &[i32]| {
            values
                .iter()
                .flat_map(|n| n.to_be_bytes())
                .collect::<Vec<_>>()
        };
        for args in [
            &[0, 0, 0][..],
            &[0, -1, 0, 0],
            &[0, 0, 2, 0],
            &[0, 0, 0, 0, 1],
        ] {
            assert!(run(571, Reader(&packet(args))).is_none());
        }
        let frame =
            run(571, Reader(&packet(&[0, 0, 0, 0]))).expect("explicit invalid-handle response");
        assert_eq!(Reader(&frame).int(), Some(0));
    }
}
