//! Merge a completed multi-site response against the subscription reloaded inside
//! the transaction. Documents and account data never enter this decision frame.
use crate::{
    put_int,
    wire::{indices, Reader},
};
use std::collections::HashSet;

pub(super) fn saved_search(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let now = r.long()?;
    let checked = match r.int()? {
        0 => None,
        1 => Some(r.long()?),
        _ => return None,
    };
    let targets = r.strings()?;
    let mut previous: HashSet<_> = r.strings()?.into_iter().collect();
    let responses: HashSet<_> = r.strings()?.into_iter().collect();
    // Ignore answers from sites removed while the request was in flight.
    let successes: HashSet<_> = targets
        .iter()
        .copied()
        .filter(|site| responses.contains(site))
        .collect();
    let mut seen: HashSet<_> = r.strings()?.into_iter().collect();
    seen.extend(r.strings()?);
    // An old backup may predate per-site baselines. Existing and dismissed
    // inbox entries prove a previous response, even if the inbox is now empty.
    if checked.is_some() {
        previous.extend(
            seen.iter()
                .map(|key| key.split_once(':').map_or(*key, |(site, _)| site)),
        );
    }
    let mut result = indices(targets.iter().enumerate().filter_map(|(index, site)| {
        (previous.contains(site) || successes.contains(site)).then_some(index)
    }));
    result.extend(now.max(checked.unwrap_or(0)).to_be_bytes());
    put_int(&mut result, i32::from(!successes.is_subset(&previous)));
    let counts = result.len();
    result.extend([0; 8]);
    let mut unread = 0;
    let mut added: i32 = 0;
    for index in 0..r.count()? {
        let site = r.text()?;
        let key = r.text()?;
        if !successes.contains(site) || !seen.insert(key) {
            continue;
        }
        let read = !previous.contains(site);
        put_int(&mut result, index as i32);
        put_int(&mut result, i32::from(read));
        result.extend(now.saturating_sub(i64::from(added)).max(0).to_be_bytes());
        unread += i32::from(!read);
        added += 1;
    }
    r.finish()?;
    result[counts..counts + 4].copy_from_slice(&unread.to_be_bytes());
    result[counts + 4..counts + 8].copy_from_slice(&added.to_be_bytes());
    Some(result)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_text;

    fn strings(packet: &mut Vec<u8>, values: &[&str]) {
        put_int(packet, values.len() as i32);
        for value in values {
            put_text(packet, value);
        }
    }

    #[test]
    fn accepts_empty_responses_and_preserves_target_order_after_legacy_recovery() {
        let mut input = Vec::new();
        input.extend(1_i64.to_be_bytes());
        put_int(&mut input, 1);
        input.extend(100_i64.to_be_bytes());
        strings(&mut input, &["empty", "hidden", "failed", "new", "old"]);
        strings(&mut input, &["removed"]);
        strings(&mut input, &["old", "new", "empty", "removed", "hidden"]);
        strings(&mut input, &["old:1"]);
        strings(&mut input, &["hidden:1:ch"]);
        let items = [
            ("removed", "removed:1"),
            ("new", "new:1"),
            ("old", "old:1"),
            ("hidden", "hidden:1:ch"),
            ("old", "old:2"),
            ("new", "new:1"),
            ("hidden", "hidden:2:ch"),
            ("failed", "failed:1"),
        ];
        put_int(&mut input, items.len() as i32);
        for (site, key) in items {
            put_text(&mut input, site);
            put_text(&mut input, key);
        }
        let bytes = saved_search(Reader(&input)).unwrap();
        let mut out = Reader(&bytes);
        assert_eq!(out.int(), Some(4));
        for index in [0, 1, 3, 4] {
            assert_eq!(out.int(), Some(index));
        }
        assert_eq!(out.long(), Some(100));
        assert_eq!(out.int(), Some(1));
        assert_eq!(out.int(), Some(2));
        assert_eq!(out.int(), Some(3));
        for (index, read, timestamp) in [(1, 1, 1), (4, 0, 0), (6, 0, 0)] {
            assert_eq!(out.int(), Some(index));
            assert_eq!(out.int(), Some(read));
            assert_eq!(out.long(), Some(timestamp));
        }
        assert_eq!(out.finish(), Some(()));
        input.pop();
        assert!(saved_search(Reader(&input)).is_none());
    }
}
