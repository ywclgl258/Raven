//! Operation 96. Only keys, presence flags and numeric state cross the bridge.
//! Results select fields in the input order (saved rows, watches, works, downloads).
use crate::{
    put_int,
    wire::{flag, Reader},
    MAX_BYTES,
};
use raven_library::{reading_done, watch_done, Activity};
use std::{cmp::Reverse, collections::HashMap};

const ROW_BYTES: usize = 44;

pub(crate) struct Entry {
    pub(crate) kind: i32,
    pub(crate) fields: [i32; 3],
    present: i32,
    pub(crate) download: i32,
    ready: bool,
    fraction: Option<f32>,
    pub(crate) activity: Activity,
}

impl Entry {
    fn new(index: i32, site: &str, added: i64) -> Self {
        Self {
            kind: index,
            fields: [index; 3],
            present: 0,
            download: -1,
            ready: false,
            fraction: None,
            activity: Activity {
                added,
                updated: added,
                offline: site == "local",
                ..Default::default()
            },
        }
    }

    fn metadata(&mut self, index: i32, fields: i32, replace: bool) {
        for (i, value) in self.fields.iter_mut().enumerate() {
            let bit = 1 << i;
            if self.present & bit == 0 || replace && fields & bit != 0 {
                *value = index;
            }
        }
        self.present |= fields;
    }

    fn progress(&mut self, position: i64, total: i64, finished: bool, completed: bool) {
        self.activity.started |= position > 0 || finished;
        self.activity.completed = completed;
        if completed {
            self.fraction = Some(1.0);
        } else if total > 0 {
            self.fraction = Some((position as f32 / total as f32).clamp(0.0, 1.0));
        }
    }

    fn write(&self, out: &mut Vec<u8>) {
        put_int(out, self.kind);
        for value in self.fields {
            put_int(out, value);
        }
        put_int(out, self.download);
        self.write_activity(out);
    }

    pub(crate) fn write_activity(&self, out: &mut Vec<u8>) {
        let a = &self.activity;
        out.extend(a.updated.to_be_bytes());
        out.extend(a.added.to_be_bytes());
        put_int(out, self.fraction.map_or(-1, |f| f.to_bits() as i32));
        put_int(
            out,
            i32::from(a.started) | (i32::from(a.completed) << 1) | (i32::from(a.offline) << 2),
        );
    }
}

#[derive(Clone, Copy)]
pub(crate) enum Event {
    Saved {
        added: i64,
    },
    Watch {
        updated: i64,
        position: i64,
        duration: i64,
        finished: bool,
        audio: bool,
    },
    Read {
        updated: i64,
        page: i64,
        total: i64,
        finished: bool,
        series: bool,
    },
    Download {
        created: i64,
        updated: i64,
        ready: bool,
    },
}

#[derive(Default)]
pub(crate) struct Catalog<'a> {
    positions: HashMap<(&'a str, &'a str), usize>,
    entries: Vec<Entry>,
}

impl<'a> Catalog<'a> {
    pub(crate) fn push(
        &mut self,
        index: i32,
        site: &'a str,
        work: &'a str,
        fields: i32,
        event: Event,
    ) {
        let (added, updated) = match event {
            Event::Saved { added } => (added, added),
            Event::Watch { updated, .. } | Event::Read { updated, .. } => (0, updated),
            Event::Download {
                created, updated, ..
            } => (if created > 0 { created } else { updated }, updated),
        };
        let pos = *self
            .positions
            .entry((site, work))
            .or_insert(self.entries.len());
        if pos == self.entries.len() {
            self.entries.push(Entry::new(index, site, added));
        }
        let entry = &mut self.entries[pos];
        entry.metadata(index, fields, !matches!(event, Event::Saved { .. }));
        entry.activity.added = entry.activity.added.max(added);
        entry.activity.updated = entry.activity.updated.max(added).max(updated);
        match event {
            Event::Saved { .. } => {}
            Event::Watch {
                position,
                duration,
                finished,
                audio,
                ..
            } => {
                entry.progress(
                    position,
                    duration,
                    finished,
                    watch_done(position, duration, finished, audio),
                );
            }
            Event::Read {
                page,
                total,
                finished,
                series,
                ..
            } => {
                entry.kind = index;
                entry.progress(
                    page,
                    total,
                    finished,
                    !series && reading_done(page, total, finished),
                );
            }
            Event::Download { ready, .. } => {
                if !entry.ready {
                    entry.download = index;
                    entry.ready = ready;
                }
                entry.activity.offline |= ready;
            }
        }
    }

    pub(crate) fn finish(mut self) -> Vec<Entry> {
        self.entries.sort_by_key(|e| Reverse(e.activity.updated));
        self.entries
    }
}

pub(super) fn build(mut r: Reader<'_>) -> Option<Vec<u8>> {
    if r.int()? != 1 {
        return None;
    }
    let mut catalog = Catalog::default();
    let mut previous = 0;
    let mut index = 0;
    while !r.0.is_empty() {
        let source = r.int()?;
        let site = r.text()?;
        let work = r.text()?;
        let fields = r.int()?;
        if source < previous || !(0..=7).contains(&fields) || site.is_empty() {
            return None;
        }
        previous = source;
        let event = match source {
            0 => Event::Saved { added: r.long()? },
            1 => Event::Watch {
                updated: r.long()?,
                position: r.long()?,
                duration: r.long()?,
                finished: flag(&mut r)?,
                audio: flag(&mut r)?,
            },
            2 => Event::Read {
                updated: r.long()?,
                page: r.long()?,
                total: r.long()?,
                finished: flag(&mut r)?,
                series: flag(&mut r)?,
            },
            3 => Event::Download {
                created: r.long()?,
                updated: r.long()?,
                ready: flag(&mut r)?,
            },
            _ => return None,
        };
        catalog.push(index, site, work, fields, event);
        if catalog.entries.len() > (MAX_BYTES - 4) / ROW_BYTES {
            return None;
        }
        index += 1;
    }
    let entries = catalog.finish();
    let mut out = Vec::with_capacity(4 + ROW_BYTES * entries.len());
    put_int(&mut out, entries.len() as i32);
    for entry in entries {
        entry.write(&mut out);
    }
    Some(out)
}
