use crate::{
    put_int,
    wire::{indices, Reader},
};
use std::cmp::Reverse;
use std::collections::HashSet;

const DAY: i64 = 86_400_000;
type Tag<'a> = (&'a str, &'a str);

fn tags<'a>(r: &mut Reader<'a>) -> Option<Vec<Tag<'a>>> {
    (0..r.count()?)
        .map(|_| Some((r.text()?, r.text()?)))
        .collect()
}

fn shelf(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let now = r.long()?;
    let limit = usize::try_from(r.int()?).ok()?;
    let rule = r.text()?;
    let sites: HashSet<_> = r.strings()?.into_iter().collect();
    let kinds: HashSet<_> = r.strings()?.into_iter().collect();
    let offline = r.int()? != 0;
    let completion = r.text()?;
    let days = r.int()? as i64;
    let include = tags(&mut r)?;
    let exclude = tags(&mut r)?;
    let mut matches = Vec::new();
    for i in 0..r.count()? {
        let site = r.text()?;
        let kind = r.text()?;
        let added = r.long()?;
        let last = r.long()?;
        let available = r.int()? != 0;
        let started = r.int()? != 0;
        let done = r.int()? != 0;
        let mut keys = HashSet::new();
        for _ in 0..r.count()? {
            let namespace = r.text()?;
            let name = r.text()?;
            if !name.is_empty() {
                keys.insert(("", name));
                keys.insert((namespace, name));
            }
        }
        if !sites.is_empty() && !sites.contains(site) || !kinds.is_empty() && !kinds.contains(kind)
        {
            continue;
        }
        let matched = match rule {
            "UNFINISHED" => started && !done,
            "OFFLINE_UNSEEN" => available && !started,
            "RECENT" => added > 0 && now.wrapping_sub(added) <= 30 * DAY,
            "" => {
                (!offline || available)
                    && (completion != "COMPLETED" || done)
                    && (completion != "UNFINISHED" || !done)
                    && (days == 0 || last > 0 && last >= now.wrapping_sub(days * DAY))
                    && include.iter().all(|key| keys.contains(key))
                    && !exclude.iter().any(|key| keys.contains(key))
            }
            _ => return None,
        };
        if matched {
            matches.push((Reverse(if rule == "RECENT" { added } else { last }), i));
        }
    }
    r.finish()?;
    let mut result = Vec::new();
    put_int(&mut result, matches.len() as i32);
    if limit > 0 {
        if limit < matches.len() {
            matches.select_nth_unstable(limit);
            matches.truncate(limit);
        }
        matches.sort_unstable();
    } else {
        matches.clear();
    }
    result.extend(indices(matches.into_iter().map(|(_, i)| i)));
    Some(result)
}

fn exposure(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut allowed = Vec::new();
    let mut fresh = Vec::new();
    for index in 0..r.count()? {
        match r.int()? {
            0 => {
                allowed.push(index);
                fresh.push(index);
            }
            1 => allowed.push(index),
            2 => {}
            _ => return None,
        }
    }
    r.finish()?;
    Some(indices(if fresh.is_empty() { allowed } else { fresh }))
}

pub fn run(kind: i32, input: &[u8]) -> Option<Vec<u8>> {
    match kind {
        20 => shelf(Reader(input)),
        21 => exposure(Reader(input)),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_text;

    #[test]
    fn all_exposed_never_restores_blocked_items() {
        let test = |states: [i32; 4]| {
            let input: Vec<_> = states.into_iter().flat_map(i32::to_be_bytes).collect();
            run(21, &input)
        };
        assert_eq!(test([3, 2, 1, 0]), Some(indices([2])));
        assert_eq!(test([3, 2, 1, 1]), Some(indices([1, 2])));
        assert_eq!(test([3, 2, 2, 2]), Some(indices([])));
    }

    #[test]
    fn recent_cutoff_ties_and_uncapped_count() {
        let mut data = (31 * DAY).to_be_bytes().to_vec();
        put_int(&mut data, 2);
        put_text(&mut data, "RECENT");
        for _ in 0..7 {
            put_int(&mut data, 0);
        }
        put_int(&mut data, 4);
        for age in [1, 0, 2, 2] {
            data.extend([0; 8]);
            data.extend((age * DAY).to_be_bytes());
            data.extend([0; 24]);
        }
        let output = run(20, &data).unwrap();
        assert_eq!(
            output,
            [3i32.to_be_bytes().to_vec(), indices([2, 3])].concat()
        );
    }
}
