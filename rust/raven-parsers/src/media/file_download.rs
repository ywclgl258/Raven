//! Shared audio track / novel chapter download policy. The host supplies file
//! lengths and logical keys only. Rust never opens paths or receives headers.
use super::flag;
use crate::{
    put_int,
    wire::{indices, Reader},
};
use std::collections::HashMap;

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
    let total = r.int()?;
    let mut done = r.int()?;
    let mut bytes = r.long()?;
    let fetched = flag(r)?;
    let count = r.count()?;
    if done < 0 || done >= total || count == 0 || count > (total - done) as usize || bytes < 0 {
        return None;
    }
    let before = done;
    let mut gap = false;
    for _ in 0..count {
        let actual = r.long()?;
        let expected = if flag(r)? { Some(r.long()?) } else { None };
        gap |= actual <= 0 || expected.is_some_and(|n| n != actual);
        if !gap {
            done += 1;
            bytes = bytes.saturating_add(actual);
        }
    }
    let action = if done == total {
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
    }

    fn put_texts(out: &mut Vec<u8>, values: &[&str]) {
        for value in values {
            crate::put_text(out, value);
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
