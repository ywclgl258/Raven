//! Op 778 keeps the authenticated source in Rust across the user confirmation.
//! Only metadata and bounded pages for the dynamic site policy reach Android.
//! Index offsets refer to immutable JSON, not a second graph of backup objects.
use super::{
    authenticate, each, error, native, HashMap, HashSet, RawValue, FORMAT_LEGACY_R34V, INVALID,
};
use crate::{
    database::mutations::restore, put_int, put_text, security::zeroize_bytes, wire::Reader,
};
use std::ops::Range;
use std::sync::{Arc, LazyLock, Mutex};
use std::time::{Duration, Instant};

type Ticket = [u8; 16];
static OPEN: LazyLock<Mutex<HashMap<Ticket, Arc<Prepared>>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));
const MAX_OPEN: usize = 4;
const MAX_RETAINED: usize = 96 << 20;
const PAGE_BYTES: usize = 256 << 10;
const PAGE_ROWS: usize = 150;
const BUSY: i32 = 5;
const OVERSIZED: i32 = 3;

struct Sensitive(Vec<u8>);
impl Drop for Sensitive {
    fn drop(&mut self) {
        zeroize_bytes(&mut self.0);
    }
}

pub(crate) struct Prepared {
    frame: Sensitive,
    exported_at: i64,
    rows: HashMap<&'static str, Vec<Range<u32>>>,
    created: Instant,
}

impl Prepared {
    fn size(&self) -> usize {
        self.frame.0.capacity()
            + self
                .rows
                .values()
                .map(|v| v.capacity() * size_of::<Range<u32>>())
                .sum::<usize>()
    }

    fn index(frame: Sensitive, settings: &HashSet<&str>) -> Result<(Self, Vec<u8>), i32> {
        let mut reader = Reader(&frame.0);
        if reader.int() != Some(1) {
            return Err(reader.int().unwrap_or(INVALID));
        }
        let format = reader.int().ok_or(INVALID)?;
        let json = reader.bytes().ok_or(INVALID)?;
        if format == FORMAT_LEGACY_R34V {
            // 776 returns the source on expansion overflow, never treat it as mapped Raven JSON.
            if reader.int() != Some(0) {
                return Err(OVERSIZED);
            }
            native(json, settings).ok_or(INVALID)?;
        }
        reader.finish().ok_or(INVALID)?;
        let root: HashMap<String, &RawValue> = super::unique_object(json).ok_or(INVALID)?;
        let exported_at = root
            .get("exportedAt")
            .ok_or(INVALID)?
            .get()
            .parse()
            .map_err(|_| INVALID)?;
        let metadata = [
            "schemaVersion",
            "exportedAt",
            "appVersion",
            "settings",
            "siteLanguages",
        ]
        .into_iter()
        .filter_map(|name| root.get(name).map(|value| (name, *value)))
        .collect::<std::collections::BTreeMap<_, _>>();
        let mut out = Vec::new();
        put_int(&mut out, 1);
        put_int(&mut out, format);
        put_int(&mut out, 0);
        serde_json::to_writer(&mut out, &metadata).map_err(|_| INVALID)?;
        let size = out.len() - 12;
        if size > crate::MAX_BYTES {
            return Err(OVERSIZED);
        }
        out[8..12].copy_from_slice(&(size as i32).to_be_bytes());
        let mut rows = HashMap::new();
        let base = frame.0.as_ptr() as usize;
        for &(name, _) in restore::COLLECTIONS {
            let Some(values) = root.get(name) else {
                continue;
            };
            let mut spans = Vec::new();
            each(values, |index, row| {
                // The first row of a page must not bypass the bound on nested
                // lists. A series can legitimately have 10,000 chapter IDs.
                if index >= 400_000 || (row.get().len() > PAGE_BYTES && name != "seriesFollows") {
                    return None;
                }
                if name == "seriesFollows" && row.get().len() > PAGE_BYTES {
                    let fields: HashMap<String, &RawValue> =
                        super::unique_object(row.get().as_bytes())?;
                    if let Some(ids) = fields.get("seenChapterIds") {
                        each(ids, |i, _| (i < 10_000).then_some(()))?;
                    }
                }
                let start = (row.get().as_ptr() as usize).checked_sub(base)?;
                let end = start.checked_add(row.get().len())?;
                if end > frame.0.len() {
                    return None;
                }
                spans.push(start as u32..end as u32);
                Some(())
            })
            .ok_or(INVALID)?;
            if !spans.is_empty() {
                rows.insert(name, spans);
            }
        }
        put_int(&mut out, rows.len() as i32);
        for &(name, _) in restore::COLLECTIONS {
            if rows.contains_key(name) {
                put_text(&mut out, name);
            }
        }
        Ok((
            Self {
                frame,
                exported_at,
                rows,
                created: Instant::now(),
            },
            out,
        ))
    }

    fn slice(&self, span: &Range<u32>) -> &[u8] {
        &self.frame.0[span.start as usize..span.end as usize]
    }

    pub(crate) fn collection(&self, name: &str) -> impl Iterator<Item = Option<&RawValue>> {
        self.rows
            .get(name)
            .into_iter()
            .flatten()
            .map(|span| serde_json::from_slice(self.slice(span)).ok())
    }

    fn page(&self, name: &str, offset: usize) -> Option<Vec<u8>> {
        let spans = self.rows.get(name)?;
        let mut out = vec![0; 8];
        // Names can only come from the static collection list above.
        out.extend_from_slice(
            format!(r#"{{"exportedAt":{},"{name}":["#, self.exported_at).as_bytes(),
        );
        let mut end = offset;
        for span in spans.get(offset..)?.iter().take(PAGE_ROWS) {
            let row = self.slice(span);
            if end != offset {
                if out.len() + row.len() > PAGE_BYTES {
                    break;
                }
                out.push(b',');
            }
            out.extend_from_slice(row);
            end += 1;
        }
        if end == offset {
            return None;
        }
        out.extend_from_slice(b"]}");
        let next = if end == spans.len() { 0 } else { end as i32 };
        let size = i32::try_from(out.len() - 8).ok()?;
        out[..4].copy_from_slice(&next.to_be_bytes());
        out[4..8].copy_from_slice(&size.to_be_bytes());
        Some(out)
    }
}

fn open(key: Ticket, r: Reader<'_>) -> Option<Vec<u8>> {
    let (frame, settings) = authenticate(r, MAX_RETAINED)?;
    let (prepared, mut output) = match Prepared::index(Sensitive(frame), &settings) {
        Ok(value) => value,
        Err(code) => return Some(error(code)),
    };
    let mut sessions = OPEN.lock().ok()?;
    // Explicit CLOSE is the normal lifecycle. Reclaim abandoned tickets on the next open.
    sessions.retain(|_, value| value.created.elapsed() < Duration::from_secs(3600));
    let used: usize = sessions.values().map(|s| s.size()).sum();
    if sessions.len() >= MAX_OPEN
        || sessions.contains_key(&key)
        || prepared.size() + used > MAX_RETAINED
    {
        zeroize_bytes(&mut output);
        return Some(error(BUSY));
    }
    sessions.insert(key, Arc::new(prepared));
    Some(output)
}

pub(crate) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let action = r.text()?;
    let key = Ticket::try_from(r.bytes()?).ok()?;
    match action {
        "OPEN" => open(key, r),
        "CLOSE" => {
            r.finish()?;
            let removed = OPEN.lock().ok()?.remove(&key);
            drop(removed);
            Some(1i32.to_be_bytes().to_vec())
        }
        "PAGE" => {
            let name = r.text()?;
            let offset = usize::try_from(r.int()?).ok()?;
            r.finish()?;
            let session = OPEN.lock().ok()?.get(&key)?.clone();
            session.page(name, offset)
        }
        "MERGE" => {
            let connection = r.int()?;
            let now = r.long()?;
            r.finish()?;
            let session = OPEN.lock().ok()?.get(&key)?.clone();
            restore::merge_prepared(connection, now, &session)
        }
        _ => None,
    }
}
