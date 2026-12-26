use super::run;
use crate::{put_int, put_text, wire::Reader};

#[test]
fn shared_rate_limit_gates_new_claims_without_stealing_inflight_work() {
    let mut state = Vec::<u8>::new();
    let mut event = |op: &str, worker: i32, index: i32, now: i64, wait: i64| {
        let mut data = Vec::new();
        put_int(&mut data, state.len() as i32);
        data.extend(&state);
        put_text(&mut data, op);
        put_int(&mut data, worker);
        put_int(&mut data, index);
        data.extend(now.to_be_bytes());
        data.extend(wait.to_be_bytes());
        let result = run(857, &data)?;
        let mut frame = Reader(&result);
        state = frame.bytes()?.to_vec();
        let answer = (frame.int()?, frame.long()?, frame.int()?);
        frame.finish()?;
        Some(answer)
    };
    assert_eq!(event("OPEN", 2, 3, 0, 0), Some((-1, 0, 0)));
    assert_eq!(event("TAKE", 2, -1, 1, 0), None);
    assert_eq!(event("TAKE", 0, -1, 1, 0), Some((0, 0, 0)));
    assert_eq!(event("TAKE", 1, -1, 2, 0), Some((1, 0, 0)));
    assert_eq!(event("LIMIT", 0, -1, 3, 500), Some((-1, 0, 0)));
    assert_eq!(event("SAVED", 1, 0, 5, 0), None);
    assert_eq!(event("SAVED", 1, 1, 5, 0), Some((-1, 0, 0)));
    assert_eq!(event("TAKE", 1, -1, 6, 0), Some((-1, 497, 0)));
    assert_eq!(event("TAKE", 0, -1, 503, 0), Some((0, 0, 0)));
    assert_eq!(event("TAKE", 1, -1, 503, 0), Some((2, 0, 0)));
    assert_eq!(event("SAVED", 0, 0, 505, 0), Some((-1, 0, 0)));
    assert_eq!(event("SAVED", 1, 2, 506, 0), Some((-1, 0, 1)));
    assert_eq!(event("SAVED", 1, 2, 506, 0), None);
    assert_eq!(event("TAKE", 1, -1, 510, 0), Some((-1, 0, 1)));
}

#[test]
fn reader_prioritizes_visible_then_prefetch_and_keeps_oversized_next_page() {
    let mut data = Vec::new();
    for v in [1, 1, 2, 2] {
        put_int(&mut data, v);
    } // anchor relative index, behind, ahead, slots
    data.extend(10i64.to_be_bytes());
    for pages in [&[1, 3, 5, 8][..], &[3, 22], &[42], &[], &[3], &[]] {
        put_int(&mut data, pages.len() as i32);
        for &page in pages {
            put_int(&mut data, page);
        }
    }
    put_int(&mut data, 2);
    for (page, relative, size) in [(1, -1, 6i64), (5, 1, 100i64)] {
        put_int(&mut data, page);
        put_int(&mut data, relative);
        data.extend(size.to_be_bytes());
    }
    let result = run(856, &data).unwrap();
    let mut r = Reader(&result);
    assert_eq!(r.long(), Some(100));
    for expected in [&[1, 3, 5, 8, 22][..], &[1], &[22, 8]] {
        assert_eq!(r.int(), Some(expected.len() as i32));
        for &number in expected {
            assert_eq!(r.int(), Some(number));
        }
    }
    assert!(r.finish().is_some());

    // Duplicate pinned pages cannot be counted twice, even for a malformed frame.
    let second = data.len() - 16;
    data[second - 16..second - 12].copy_from_slice(&5i32.to_be_bytes());
    data[second - 8..second].copy_from_slice(&i64::MAX.to_be_bytes());
    assert_eq!(run(856, &data), None);
}
