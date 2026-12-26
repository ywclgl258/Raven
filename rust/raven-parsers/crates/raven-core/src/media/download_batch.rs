//! Select service work on one repository snapshot. Preserve input order, so
//! retries and foreground wakeups follow the existing queue order.
use crate::wire::{indices, Reader};
use std::collections::HashSet;

pub(super) fn select(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let action = r.int()?;
    let targets = match r.int()? {
        0 => None,
        1 if action == 4 => Some(r.strings()?.into_iter().collect::<HashSet<_>>()),
        _ => return None,
    };
    if !(0..=5).contains(&action) {
        return None;
    }
    let mut selected = Vec::new();
    for idx in 0..r.count()? {
        let kind = r.text()?;
        let status = r.text()?;
        let gallery = matches!(kind, "COMIC" | "PHOTO");
        let file = matches!(kind, "AUDIO" | "NOVEL");
        let pending = matches!(status, "QUEUED" | "DOWNLOADING");
        let allowed = if let Some(set) = &targets {
            set.contains(r.text()?)
        } else {
            true
        };
        let eligible = match action {
            0 => gallery && (pending || status == "RETRY_WAIT"),
            1 => gallery && status == "PAUSED",
            2 => file && (pending || status == "RETRY_WAIT"),
            3 => file && status == "PAUSED",
            4 => allowed && status == "FAILED",
            5 => gallery && status == "QUEUED",
            _ => return None,
        };
        if eligible {
            selected.push(idx);
        }
    }
    Some(indices(selected))
}

#[cfg(test)]
mod tests {
    use crate::{media::run, put_int, put_text, wire::indices};
    #[test]
    fn batch_retry_keeps_requested_failures_only() {
        let mut data = Vec::new();
        for i in [4, 1, 2] {
            put_int(&mut data, i);
        }
        for id in ["B", "D"] {
            put_text(&mut data, id);
        }
        put_int(&mut data, 4);
        for row in [
            ["NOVEL", "FAILED", "A"],
            ["VIDEO", "FAILED", "B"],
            ["AUDIO", "PAUSED", "D"],
            ["COMIC", "FAILED", "D"],
        ] {
            for value in row {
                put_text(&mut data, value);
            }
        }
        assert_eq!(run(715, &data), Some(indices([1, 3])));
        data.pop();
        assert!(run(715, &data).is_none());
    }
}
