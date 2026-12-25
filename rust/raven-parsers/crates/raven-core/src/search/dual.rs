//! Consume the maximal prefix for which both language heads are known.
//! The host resumes this plan after fetching another slice. A zero budget trims
//! duplicates at the boundary without changing the turn of the next page.
use crate::{put_int, wire::Reader};
use std::collections::HashSet;

pub(super) fn merge(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let alternating = r.int()? != 0;
    let mut turn = usize::try_from(r.int()?).ok()?;
    let budget = usize::try_from(r.int()?).ok()?;
    if turn > 1 {
        return None;
    }
    let mut seen: HashSet<_> = r.strings()?.into_iter().collect();
    let input = [r.strings()?, r.strings()?];
    r.finish()?;
    if !alternating && input.iter().flatten().any(|s| !s.is_ascii()) {
        return None;
    }
    let mut at = [0, 0];
    let mut output = vec![0; 12];
    let mut emitted = 0;
    while emitted < budget {
        // An initially empty stream has already reached EOF. A stream emptied
        // during this call may have a further page, so the host must peek first.
        if (0..2).any(|i| at[i] > 0 && at[i] == input[i].len()) {
            break;
        }
        let a = input[0].get(at[0]);
        let b = input[1].get(at[1]);
        let index = match (a, b) {
            (None, None) => break,
            (None, _) => 1,
            (_, None) => 0,
            _ if alternating => turn,
            (Some(a), Some(b)) => {
                usize::from(a.parse::<i64>().unwrap_or(0) < b.parse::<i64>().unwrap_or(0))
            }
        };
        let slot = at[index];
        at[index] += 1;
        turn ^= 1;
        if seen.insert(input[index][slot]) {
            emitted += 1;
            put_int(&mut output, index as i32);
            put_int(&mut output, slot as i32);
        }
    }
    if emitted == budget {
        for i in 0..2 {
            while input[i].get(at[i]).is_some_and(|id| seen.contains(id)) {
                at[i] += 1;
            }
        }
    }
    for (slot, v) in output
        .as_chunks_mut::<4>()
        .0
        .iter_mut()
        .zip([at[0], at[1], turn])
    {
        slot.copy_from_slice(&(v as i32).to_be_bytes());
    }
    Some(output)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_text;
    fn plan(mode: i32, budget: i32, seen: &[&str], a: &[&str], b: &[&str]) -> Vec<i32> {
        let mut data = Vec::new();
        for n in [mode, 0, budget] {
            put_int(&mut data, n);
        }
        for stream in [seen, a, b] {
            put_int(&mut data, stream.len() as i32);
            for id in stream {
                put_text(&mut data, id)
            }
        }
        merge(Reader(&data))
            .unwrap()
            .as_chunks::<4>()
            .0
            .iter()
            .map(|n| i32::from_be_bytes(*n))
            .collect()
    }
    #[test]
    fn stops_before_choosing_from_an_unknown_head() {
        assert_eq!(plan(0, 3, &[], &["9"], &["8", "6"]), [1, 0, 1, 0, 0]);
        assert_eq!(
            plan(0, 2, &[], &["9", "7"], &["9", "8", "7"]),
            [1, 2, 1, 0, 0, 1, 1]
        );
    }
    #[test]
    fn boundary_duplicates_do_not_change_the_next_popular_turn() {
        assert_eq!(
            plan(1, 1, &["x"], &["x", "b"], &["b", "b", "x", "new"]),
            [2, 3, 0, 1, 0]
        );
        assert_eq!(plan(1, 0, &["x"], &["x", "b"], &["a"]), [1, 0, 0]);
    }
}
