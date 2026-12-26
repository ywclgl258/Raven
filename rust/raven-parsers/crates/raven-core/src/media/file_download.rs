//! Shared audio track / novel chapter download policy. Only app-selected
//! folders and simple filenames are accepted for on-disk reconciliation.
use super::flag;
use crate::{
    put_int,
    wire::{indices, Reader},
};
use std::collections::HashMap;
use std::{fs, path::Path};

// Last update wins, but a replacement must keep the original chapter position.
pub(super) fn manifest(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let old = r.count()?;
    let mut positions = HashMap::new();
    let mut order = Vec::new();
    let mut total = 0_i64;
    let count = r.count()?;
    if count <= old {
        return None;
    }
    for i in 0..count {
        let key = r.text()?;
        if i >= old {
            total = total.saturating_add(r.long()?.max(0));
        }
        let index = positions.entry(key).or_insert(order.len());
        if *index == order.len() {
            order.push(i);
        } else {
            order[*index] = i;
        }
    }
    let mut out = total.to_be_bytes().to_vec();
    out.extend(indices(order));
    Some(out)
}

// One contiguous verified run becomes one progress write. Never count a later
// valid chapter across a gap. The first bad unit after a fetch is terminal.
pub(super) fn inspect(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    checkpoint(r, None)
}

pub(super) fn scan(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let folder = Path::new(r.text()?);
    if !folder.is_absolute() || !fs::symlink_metadata(folder).ok()?.is_dir() {
        return None;
    }
    checkpoint(r, Some(folder))
}

pub(super) fn valid_name(name: &str) -> bool {
    !name.is_empty()
        && !name.contains(['/', '\\', '\0', ':'])
        && !matches!(name, "." | "..")
        && !name.eq_ignore_ascii_case("raven-download.json")
}

pub(super) fn size(dir: &Path, name: &str) -> Option<i64> {
    match fs::symlink_metadata(dir.join(name)) {
        Ok(meta) if meta.is_file() => i64::try_from(meta.len()).ok(),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Some(0),
        _ => None,
    }
}

fn checkpoint(r: &mut Reader<'_>, folder: Option<&Path>) -> Option<Vec<u8>> {
    let total = r.int()?;
    let mut done = r.int()?;
    let mut bytes = r.long()?;
    let fetched = flag(r)?;
    let offline = folder.is_some() && !flag(r)? && !fetched;
    let count = r.count()?;
    if done < 0
        || done >= total
        || count == 0
        || count > (total - done) as usize
        || bytes < 0
        || folder.is_some() && count > 128
    {
        return None;
    }
    let before = done;
    let mut gap = false;
    for _ in 0..count {
        let (actual, expected) = if let Some(dir) = folder {
            let name = r.text()?;
            if !valid_name(name) {
                return None;
            }
            let expected = r.long()?;
            let actual = if gap || offline { 0 } else { size(dir, name)? };
            (actual, (expected != -1).then_some(expected))
        } else {
            (r.long()?, if flag(r)? { Some(r.long()?) } else { None })
        };
        gap |= actual <= 0 || expected.is_some_and(|n| n != actual);
        if !gap {
            done += 1;
            bytes = bytes.saturating_add(actual);
        }
    }
    let action = if offline {
        4 // preserve the running checkpoint while network policy disallows a new unit
    } else if done == total {
        3 // all units verified
    } else if before != done {
        2 // persist verified run, then probe again
    } else if fetched {
        1 // fetched file still invalid
    } else {
        0 // fetch only the first missing unit
    };
    let mut out = Vec::with_capacity(20);
    put_int(&mut out, action);
    put_int(&mut out, done);
    out.extend(bytes.to_be_bytes());
    out.extend((done as f32 / total as f32).to_be_bytes());
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn manifest_requires_a_nonempty_update_and_consistent_counts() {
        for (old, count) in [(-1, 1), (0, -1), (0, 0), (1, 1), (2, 1)] {
            let mut data = Vec::new();
            put_int(&mut data, old);
            put_int(&mut data, count);
            for _ in 0..count {
                crate::put_text(&mut data, "old");
            }
            assert!(crate::media::run(721, &data).is_none());
        }
    }

    #[test]
    fn repeated_partial_refresh_keeps_neighbors_and_uses_the_last_replacement() {
        let mut data = Vec::new();
        put_int(&mut data, 3);
        put_int(&mut data, 5);
        put_texts(&mut data, &["a", "b", "c", "b"]);
        data.extend(7_i64.to_be_bytes());
        crate::put_text(&mut data, "b");
        data.extend(11_i64.to_be_bytes());
        let out = crate::media::run(721, &data).unwrap();
        let mut r = Reader(&out);
        assert_eq!((r.long(), r.count()), (Some(18), Some(3)));
        assert_eq!((r.int(), r.int(), r.int()), (Some(0), Some(4), Some(2)));
        assert!(r.finish().is_some());
    }

    #[test]
    fn refresh_is_position_stable_and_totals_only_the_incoming_volume() {
        let mut data = Vec::new();
        put_int(&mut data, 2);
        put_int(&mut data, 4);
        put_texts(&mut data, &["x", "y", "x"]);
        data.extend(10_i64.to_be_bytes());
        crate::put_text(&mut data, "z");
        data.extend(20_i64.to_be_bytes());
        let out = crate::media::run(721, &data).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.long(), Some(30));
        assert_eq!(r.count(), Some(3));
        assert_eq!((r.int(), r.int(), r.int()), (Some(2), Some(1), Some(3)));
        assert!(r.finish().is_some());
        data.pop();
        assert!(crate::media::run(721, &data).is_none());
    }

    fn put_texts(out: &mut Vec<u8>, values: &[&str]) {
        for value in values {
            crate::put_text(out, value);
        }
    }

    #[test]
    fn empty_or_short_units_block_even_a_valid_suffix() {
        for (actual, expected) in [(0_i64, None), (0, Some(0_i64)), (4, Some(5))] {
            for (fetched, action) in [(0, 0), (1, 1)] {
                let mut data = Vec::new();
                put_int(&mut data, 3);
                put_int(&mut data, 1);
                data.extend(7_i64.to_be_bytes());
                put_int(&mut data, fetched);
                put_int(&mut data, 2);
                data.extend(actual.to_be_bytes());
                put_int(&mut data, i32::from(expected.is_some()));
                if let Some(n) = expected {
                    data.extend(n.to_be_bytes());
                }
                data.extend(9_i64.to_be_bytes());
                put_int(&mut data, 0);

                let out = crate::media::run(722, &data).unwrap();
                let mut r = Reader(&out);
                assert_eq!(
                    (r.int(), r.int(), r.long()),
                    (Some(action), Some(1), Some(7))
                );
                assert_eq!(r.int(), Some((1.0_f32 / 3.0).to_bits() as i32));
                assert!(r.finish().is_some());
            }
        }
    }

    #[test]
    fn corrupt_chapter_stops_the_verified_run_and_cannot_pass_after_fetch() {
        for (done, fetched, action, expected_done) in
            [(0, 0, 2, 2), (2, 0, 0, 2), (2, 1, 1, 2), (3, 1, 3, 4)]
        {
            let mut data = Vec::new();
            put_int(&mut data, 4);
            put_int(&mut data, done);
            data.extend((i64::from(done) * 20).to_be_bytes());
            put_int(&mut data, fetched);
            put_int(&mut data, 4 - done);
            for i in done..4 {
                data.extend(if i == 2 { 19_i64 } else { 20_i64 }.to_be_bytes());
                put_int(&mut data, 1);
                data.extend(20_i64.to_be_bytes());
            }
            let out = crate::media::run(722, &data).unwrap();
            let mut r = Reader(&out);
            assert_eq!(
                (r.int(), r.int(), r.long()),
                (
                    Some(action),
                    Some(expected_done),
                    Some(i64::from(expected_done) * 20)
                )
            );
            data.pop();
            assert_eq!(crate::media::run(722, &data), None);
        }
    }
}
