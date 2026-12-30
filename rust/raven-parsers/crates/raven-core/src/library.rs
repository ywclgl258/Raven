pub(crate) mod catalog;
use crate::{
    put_int,
    wire::{indices, Reader},
};
use raven_library::{Activity, Matches, Rule};
use std::collections::HashSet;

#[cfg(test)]
use raven_library::DAY;
type Tag<'a> = (&'a str, &'a str);

fn tags<'a>(r: &mut Reader<'a>) -> Option<Vec<Tag<'a>>> {
    (0..r.count()?)
        .map(|_| Some((r.text()?, r.text()?)))
        .collect()
}

pub(crate) struct ShelfFilter<'a> {
    policy: Rule<'a>,
    sites: HashSet<&'a str>,
    kinds: HashSet<&'a str>,
    include: Vec<Tag<'a>>,
    exclude: Vec<Tag<'a>>,
    pub(crate) limit: usize,
}

impl<'a> ShelfFilter<'a> {
    pub(crate) fn read(r: &mut Reader<'a>) -> Option<Self> {
        let now = r.long()?;
        let limit = usize::try_from(r.int()?).ok()?;
        let name = r.text()?;
        let sites = r.strings()?.into_iter().collect();
        let kinds = r.strings()?.into_iter().collect();
        let policy = Rule {
            name,
            now,
            offline_only: r.int()? != 0,
            completion: r.text()?,
            days: r.int()?,
        };
        Some(Self {
            policy,
            sites,
            kinds,
            include: tags(r)?,
            exclude: tags(r)?,
            limit,
        })
    }

    #[cfg(feature = "sqlite")]
    pub(crate) fn needs_tags(&self) -> bool {
        !self.include.is_empty() || !self.exclude.is_empty()
    }

    pub(crate) fn consider(
        &self,
        hits: &mut Matches,
        index: usize,
        site: &str,
        kind: &str,
        activity: &Activity,
        contains: impl Fn(&Tag<'_>) -> bool,
    ) -> Option<()> {
        if !self.sites.is_empty() && !self.sites.contains(site)
            || !self.kinds.is_empty() && !self.kinds.contains(kind)
        {
            return Some(());
        }
        if self.policy.accepts(activity, || {
            self.include.iter().all(&contains) && !self.exclude.iter().any(contains)
        })? {
            hits.add(index, self.policy.rank(activity));
        }
        Some(())
    }
}

fn shelf(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let filter = ShelfFilter::read(&mut r)?;
    let mut matches = Matches::default();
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
        let activity = Activity {
            added,
            updated: last,
            offline: available,
            started,
            completed: done,
        };
        filter.consider(&mut matches, i, site, kind, &activity, |key| {
            keys.contains(key)
        })?;
    }
    r.finish()?;
    let mut result = Vec::new();
    let (total, order) = matches.finish(filter.limit);
    put_int(&mut result, total as i32);
    result.extend(indices(order));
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
        96 => catalog::build(Reader(input)),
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
    fn catalog_uses_visible_row_positions_and_refuses_ambiguous_frames() {
        let mut data = 1i32.to_be_bytes().to_vec();
        let row = |bytes: &mut Vec<u8>, source, fields| {
            put_int(bytes, source);
            put_text(bytes, "local");
            put_text(bytes, "work");
            put_int(bytes, fields);
        };
        row(&mut data, 0, 3);
        data.extend(5i64.to_be_bytes());
        row(&mut data, 1, 6);
        for n in [12i64, 41_000, 60_000] {
            data.extend(n.to_be_bytes());
        }
        put_int(&mut data, 0);
        put_int(&mut data, 1);
        row(&mut data, 3, 1);
        data.extend(0i64.to_be_bytes());
        data.extend(10i64.to_be_bytes());
        put_int(&mut data, 1);

        let mut expected = Vec::new();
        for n in [1, 0, 2, 1, 1, 2] {
            put_int(&mut expected, n);
        }
        expected.extend(12i64.to_be_bytes());
        expected.extend(10i64.to_be_bytes());
        expected.extend((41_000f32 / 60_000f32).to_be_bytes());
        put_int(&mut expected, 5);
        assert_eq!(run(96, &data), Some(expected));
        assert_eq!(run(96, &data[..data.len() - 1]), None);
        data.extend(0i32.to_be_bytes());
        assert_eq!(run(96, &data), None);
        data.truncate(4);
        row(&mut data, 0, 8);
        data.extend(1i64.to_be_bytes());
        assert_eq!(run(96, &data), None);
        assert_eq!(run(96, &2i32.to_be_bytes()), None);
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
