use crate::{
    natural::compare,
    wire::{indices, Reader},
};

struct Row<'a> {
    index: usize,
    id: &'a str,
    title: &'a str,
    lower: Vec<[u8; 2]>,
    primary: i64,
    created: i64,
    progress: f32,
}

pub(super) fn sorted(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let mode = r.text()?;
    if !matches!(
        mode,
        "RECENT" | "NEWEST" | "OLDEST" | "TITLE" | "SIZE" | "PROGRESS" | "QUEUE"
    ) {
        return None;
    }
    let mut rows = Vec::new();
    for index in 0..r.count()? {
        let id = r.text()?;
        let (title, lower) = if mode == "QUEUE" {
            ("", Vec::new())
        } else {
            let original = r.text()?;
            let lower = r.text()?.encode_utf16().map(u16::to_be_bytes).collect();
            (original, lower)
        };
        let created = r.long()?;
        let updated = r.long()?;
        let primary = match mode {
            "NEWEST" | "OLDEST" => created,
            "QUEUE" => i64::from(r.int()?),
            "SIZE" => r.long()?.max(0),
            _ => updated,
        };
        let progress = if mode == "PROGRESS" {
            let complete = r.int()? != 0;
            let done = r.int()?;
            let count = r.int()?;
            let fraction = f32::from_bits(r.int()? as u32);
            let p = if complete {
                1.0
            } else if count > 0 {
                done as f32 / count as f32
            } else {
                fraction
            };
            if !p.is_finite() {
                return None;
            }
            p.clamp(0., 1.)
        } else {
            0.
        };
        rows.push(Row {
            index,
            id,
            title,
            lower,
            primary,
            created,
            progress,
        });
    }
    rows.sort_by(|a, b| {
        let title = || {
            compare(&a.lower, &b.lower)
                .then_with(|| a.title.encode_utf16().cmp(b.title.encode_utf16()))
        };
        match mode {
            "QUEUE" => b
                .primary
                .cmp(&a.primary)
                .then_with(|| a.created.cmp(&b.created)),
            "PROGRESS" => b.progress.total_cmp(&a.progress).then_with(title),
            "TITLE" => title().then_with(|| b.primary.cmp(&a.primary)),
            "OLDEST" => a.primary.cmp(&b.primary).then_with(title),
            _ => b.primary.cmp(&a.primary).then_with(title),
        }
        .then_with(|| a.id.encode_utf16().cmp(b.id.encode_utf16()))
    });
    Some(indices(rows.into_iter().map(|row| row.index)))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{put_int, put_text};
    #[test]
    fn stable_natural_titles_and_queue_priority_use_distinct_tie_breaks() {
        for (mode, order) in [
            ("NEWEST", [2, 1, 0]),
            ("TITLE", [1, 2, 0]),
            ("QUEUE", [0, 1, 2]),
        ] {
            let mut data = Vec::new();
            put_text(&mut data, mode);
            put_int(&mut data, 3);
            for (title, created, priority) in [("b10", 1_i64, 2), ("b2", 1, 1), ("b4", 2, 1)] {
                put_text(&mut data, title);
                if mode != "QUEUE" {
                    put_text(&mut data, title);
                    put_text(&mut data, title);
                }
                data.extend(created.to_be_bytes());
                data.extend(0_i64.to_be_bytes());
                if mode == "QUEUE" {
                    put_int(&mut data, priority);
                }
            }
            assert_eq!(sorted(&mut Reader(&data)), Some(indices(order)));
        }
    }
}
