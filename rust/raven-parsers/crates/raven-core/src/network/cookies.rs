//! Reconcile cookie identity and precedence using per-call IDs. Cookie values,
//! domains, paths and names never leave the Android credential boundary.
use super::flag;
use crate::wire::{indices, Reader};
use std::collections::{HashMap, HashSet};

fn id(r: &mut Reader<'_>) -> Option<i32> {
    r.int().filter(|id| *id >= 0)
}

// The first N items are existing records. Each authorized network update replaces
// earlier records with the same name/domain/path, in HTTP header order. An explicit
// expiry removes only exact matches and never removes a sibling account alias.
pub(super) fn reconcile(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let old = r.count()?;
    let count = r.count()?;
    if old > count {
        return None;
    }
    let mut active = vec![false; count];
    let mut exact: HashMap<(i32, i32, i32), Vec<usize>> = HashMap::new();
    let mut siblings: HashMap<i32, Vec<usize>> = HashMap::new();
    for i in 0..count {
        let name = id(&mut r)?;
        let identity = (name, id(&mut r)?, id(&mut r)?);
        let same_site = flag(&mut r)?;
        let expired = flag(&mut r)?;
        if i >= old {
            if !same_site {
                return None;
            }
            if let Some(previous) = exact.remove(&identity) {
                for row in previous {
                    active[row] = false;
                }
            }
            if expired {
                continue;
            }
            if let Some(aliases) = siblings.remove(&name) {
                for row in aliases {
                    active[row] = false;
                }
            }
        } else if !same_site {
            siblings.entry(name).or_default().push(i);
        }
        exact.entry(identity).or_default().push(i);
        active[i] = true;
    }
    r.finish()?;
    Some(indices((0..count).filter(|i| active[*i])))
}

// Host matching, expiry, clearance exclusion and credentials stay in the host.
// Direct matches win, then the first eligible alias of each remaining name.
// HTTPS defaults replace every matching name even when the injection is invalid.
pub(super) fn select(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut taken = HashSet::new();
    for _ in 0..r.count()? {
        taken.insert(id(&mut r)?);
    }
    let mut direct = Vec::new();
    let mut aliases = Vec::new();
    for i in 0..r.count()? {
        let name = id(&mut r)?;
        if flag(&mut r)? {
            aliases.push((name, i));
        } else if !taken.contains(&name) {
            direct.push((name, i));
        }
    }
    r.finish()?;
    taken.extend(direct.iter().map(|(name, _)| *name));
    Some(indices(
        direct.into_iter().map(|(_, i)| i).chain(
            aliases
                .into_iter()
                .filter_map(|(name, i)| taken.insert(name).then_some(i)),
        ),
    ))
}

#[cfg(test)]
mod tests {
    use super::*;
    fn bytes(values: &[i32]) -> Vec<u8> {
        values.iter().flat_map(|n| n.to_be_bytes()).collect()
    }

    #[test]
    fn explicit_deletes_are_narrower_than_replacements() {
        let old = [2, 3, 0, 1, 1, 1, 0, 0, 2, 1, 0, 0];
        for (new, rows) in [
            ([0, 1, 1, 1, 1], vec![1]),
            ([0, 1, 1, 1, 0], vec![2]),
            ([0, 1, 2, 1, 0], vec![0, 2]),
            ([1, 1, 1, 1, 1], vec![0, 1]),
        ] {
            let packet = bytes(&[old.as_slice(), new.as_slice()].concat());
            assert_eq!(reconcile(Reader(&packet)), Some(indices(rows)));
        }
        let invalid = bytes(&[0, 1, 0, 1, 1, 0, 0]);
        assert!(reconcile(Reader(&invalid)).is_none());
    }

    #[test]
    fn alias_precedence_is_independent_of_input_order() {
        let packet = bytes(&[1, 0, 7, 0, 0, 1, 1, 2, 1, 1, 0, 2, 1, 1, 0, 3, 1]);
        assert_eq!(select(Reader(&packet)), Some(indices([3, 5, 2, 6])));
        assert!(select(Reader(&packet[..packet.len() - 1])).is_none());
    }
}
