//! Restore only removes favorites absent from the merged snapshot. Deleting and
//! reinserting a retained favorite would cascade into its local folder memberships.
use crate::{
    put_int,
    wire::{indices, Reader},
};
use std::collections::{HashMap, HashSet};

fn key<'a>(reader: &mut Reader<'a>) -> Option<(&'a str, &'a str, &'a str)> {
    Some((reader.text()?, reader.text()?, reader.text()?))
}

pub(super) fn removed_favorites(mut reader: Reader<'_>) -> Option<Vec<u8>> {
    let mut retained = HashSet::new();
    for _ in 0..reader.count()? {
        retained.insert(key(&mut reader)?);
    }
    let mut removed = Vec::new();
    for i in 0..reader.count()? {
        if !retained.contains(&key(&mut reader)?) {
            removed.push(i);
        }
    }
    reader.finish()?;
    Some(indices(removed))
}

fn flag(reader: &mut Reader<'_>) -> Option<bool> {
    match reader.int()? {
        0 => Some(false),
        1 => Some(true),
        _ => None,
    }
}

fn key_id(reader: &mut Reader<'_>) -> Option<i32> {
    reader.int().filter(|&id| id >= 0)
}

// Snapshot keys and complete values use distinct, packet-local equality tokens.
// Preserve input order for inserts, including the first occurrence of a repeated key.
pub(super) fn favorite_delta(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut original = HashMap::new();
    let mut keys = Vec::new();
    for _ in 0..r.count()? {
        let key = key_id(&mut r)?;
        if original.insert(key, key_id(&mut r)?).is_some() {
            return None; // an actual Room snapshot has one row per primary key
        }
        keys.push(key);
    }
    let mut retained = HashSet::new();
    let mut edited = Vec::new();
    let mut added = Vec::new();
    for row in 0..r.count()? {
        let key = key_id(&mut r)?;
        let value = key_id(&mut r)?;
        retained.insert(key);
        if let Some(current) = original.get_mut(&key) {
            if value != *current {
                edited.push(row);
                *current = value;
            }
        } else {
            added.push(row);
        }
    }
    r.finish()?;
    let mut result = indices(
        keys.iter()
            .enumerate()
            .filter_map(|(row, key)| (!retained.contains(key)).then_some(row)),
    );
    result.extend(indices(edited));
    result.extend(indices(added));
    Some(result)
}

fn optional_id(reader: &mut Reader<'_>) -> Option<i32> {
    reader.int().filter(|&id| id >= -1)
}

fn sites_visible(reader: &mut Reader<'_>, hidden: &HashSet<i32>) -> Option<bool> {
    let mut visible = true;
    for _ in 0..reader.count()? {
        visible &= !hidden.contains(&key_id(reader)?);
    }
    Some(visible)
}

// Anonymous equality tokens are local to one export. Room's authorized snapshot
// provides access to individual works, including expanded hidden series.
pub(super) fn locked_export(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let query_limit = r.int().filter(|&v| v > 0)?;
    let mut hidden = HashSet::new();
    for _ in 0..r.count()? {
        hidden.insert(key_id(&mut r)?);
    }

    let mut visible_shelves = HashSet::new();
    let mut missing_covers = HashSet::new();
    let mut shelves = Vec::new();
    for _ in 0..r.count()? {
        let id = key_id(&mut r)?;
        let cover = optional_id(&mut r)?;
        let marked = flag(&mut r)?;
        let allowed = flag(&mut r)? && !marked;
        if allowed {
            visible_shelves.insert(id);
            if cover != -1 {
                missing_covers.insert((id, cover));
            }
        }
        shelves.push((id, cover, allowed));
    }

    // Reserve the shelf decisions until the items have established which covers survive.
    let mut out = vec![0; 4 * (1 + shelves.len())];
    out[..4].copy_from_slice(&(shelves.len() as i32).to_be_bytes());
    let items = r.count()?;
    put_int(&mut out, items as i32);
    for _ in 0..items {
        let shelf = key_id(&mut r)?;
        let media = optional_id(&mut r)?;
        let keep = flag(&mut r)? && visible_shelves.contains(&shelf);
        if keep {
            missing_covers.remove(&(shelf, media));
        }
        put_int(&mut out, i32::from(keep));
    }
    for (slot, (id, cover, allowed)) in out[4..].as_chunks_mut::<4>().0.iter_mut().zip(shelves) {
        let action: i32 = if !allowed {
            0
        } else if missing_covers.contains(&(id, cover)) {
            2
        } else {
            1
        };
        *slot = action.to_be_bytes();
    }

    let smart = r.count()?;
    put_int(&mut out, smart as i32);
    for _ in 0..smart {
        let single = optional_id(&mut r)?;
        let keep = sites_visible(&mut r, &hidden)? && !hidden.contains(&single);
        put_int(&mut out, i32::from(keep));
    }

    // Record private source IDs before applying the backup query length limit.
    // Oversized public queries must not hide their otherwise public inbox entries.
    let mut hidden_searches = HashSet::new();
    let mut searches = Vec::new();
    for _ in 0..r.count()? {
        let id = key_id(&mut r)?;
        let length = r.int().filter(|&n| n >= 0)?;
        if !sites_visible(&mut r, &hidden)? {
            hidden_searches.insert(id);
        }
        searches.push((id, length));
    }
    put_int(&mut out, searches.len() as i32);
    for (id, length) in searches {
        put_int(
            &mut out,
            i32::from(length <= query_limit && !hidden_searches.contains(&id)),
        );
    }
    let inbox = r.count()?;
    put_int(&mut out, inbox as i32);
    for _ in 0..inbox {
        let allowed = flag(&mut r)?;
        let source = match r.int()? {
            0 => !hidden_searches.contains(&key_id(&mut r)?),
            1 => !hidden.contains(&optional_id(&mut r)?),
            2 => flag(&mut r)?,
            _ => return None,
        };
        put_int(&mut out, i32::from(allowed && source));
    }
    r.finish()?;
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_text;

    fn frame(words: &[i32]) -> Vec<u8> {
        words.iter().flat_map(|word| word.to_be_bytes()).collect()
    }

    fn reject_partial_frames(operation: i32, request: &[u8]) {
        for end in 0..request.len() {
            assert_eq!(
                crate::database::run(operation, &request[..end]),
                None,
                "cut at {end}"
            );
        }
        let mut trailing = request.to_vec();
        trailing.push(0);
        assert_eq!(crate::database::run(operation, &trailing), None);
    }

    #[test]
    fn invalid_counts_tokens_and_inbox_flags_reject_the_entire_frame() {
        for count in [-1, i32::MAX] {
            assert!(removed_favorites(Reader(&frame(&[0, count]))).is_none());
            assert!(favorite_delta(Reader(&frame(&[0, count]))).is_none());
            assert!(locked_export(Reader(&frame(&[4, 0, 0, 0, 0, 0, count]))).is_none());
        }
        assert!(favorite_delta(Reader(&frame(&[0, 1, 1, -1]))).is_none());
        for [allowed, source, visible] in [[-1, 2, 1], [1, 3, 1], [0, 2, 2]] {
            let bytes = frame(&[4, 0, 0, 0, 0, 0, 1, allowed, source, visible]);
            assert!(locked_export(Reader(&bytes)).is_none());
        }
    }

    #[test]
    fn repeated_merge_preserves_unchanged_rows_and_replays_the_last_edit() {
        let merged = [5, 1, 11, 2, 21, 2, 21, 2, 22, 3, 30];
        let first = frame(&[&[2, 1, 11, 2, 20][..], &merged].concat());
        reject_partial_frames(509, &first);
        let expected = [indices([]), indices([1, 3]), indices([4])].concat();
        assert_eq!(favorite_delta(Reader(&first)), Some(expected));

        // Replaying the conflicting history still ends at 22. No existing
        // key is deleted, so its local folder memberships survive both passes.
        let committed = [3, 1, 11, 2, 22, 3, 30];
        let replay = frame(&[&committed[..], &merged].concat());
        let edits = [indices([]), indices([1, 3]), indices([])].concat();
        assert_eq!(favorite_delta(Reader(&replay)), Some(edits));
        let stable = frame(&[committed, committed].concat());
        assert_eq!(favorite_delta(Reader(&stable)), Some(vec![0; 12]));
    }

    #[test]
    fn favorite_delta_handles_edits_back_to_original_and_repeated_inserts() {
        let input = [
            3i32, 0, 10, 1, 11, 2, 12, // local keys 0..2
            6, 0, 20, 1, 11, 3, 30, 0, 10, 0, 10, 3, 31, // merged
        ];
        let bytes: Vec<_> = input.into_iter().flat_map(i32::to_be_bytes).collect();
        let expected = [indices([2]), indices([0, 3]), indices([2, 5])].concat();
        assert_eq!(crate::database::run(509, &bytes), Some(expected));
        assert!(favorite_delta(Reader(&bytes[0..bytes.len() - 1])).is_none());
        let mut duplicate = bytes;
        duplicate[12..16].copy_from_slice(&0i32.to_be_bytes());
        assert!(favorite_delta(Reader(&duplicate)).is_none());
    }

    #[test]
    fn locked_export_keeps_covers_local_to_their_shelf_and_redacts_inbox_sources() {
        let input = [
            4i32, 1, 9, // query limit, one hidden site
            4, 1, 11, 0, 1, 2, 11, 0, 1, 3, -1, 1, 1, 4, -1, 0, 0, // shelves
            4, 1, 11, 1, 2, 11, 0, 3, 11, 1, 5, -1, 1, // items
            3, -1, 0, 9, 0, -1, 2, 1, 9, // smart shelves
            4, 1, 4, 1, 1, 2, 5, 1, 9, 3, 5, 1, 1, 2, 1, 0, // searches
            7, 1, 0, 1, 1, 0, 2, 1, 0, 3, 1, 1, 9, 1, 2, 0, 0, 1, -1, 1, 1, -1, // inbox
        ];
        let bytes: Vec<u8> = input.into_iter().flat_map(i32::to_be_bytes).collect();
        let expected: Vec<u8> = [
            4i32, 1, 2, 0, 0, // drop the second shelf's stale cover
            4, 1, 0, 0, 0, // only the first shelf's item survives
            3, 1, 0, 0, // hidden site in either smart filter
            4, 1, 0, 0, 0, // duplicate private search ID
            7, 1, 0, 1, 0, 0, 0, 1, // public oversized search keeps its inbox entry
        ]
        .into_iter()
        .flat_map(i32::to_be_bytes)
        .collect();
        assert_eq!(crate::database::run(508, &bytes), Some(expected));
        reject_partial_frames(508, &bytes);
        let mut corrupt = bytes;
        corrupt[7 * 4..8 * 4].copy_from_slice(&2i32.to_be_bytes());
        assert!(locked_export(Reader(&corrupt)).is_none());
    }

    #[test]
    fn only_drop_absent_favorites_by_all_three_key_columns() {
        let mut request = Vec::new();
        let kept = ["s", "COMIC", "ch:1"];
        put_int(&mut request, 2);
        for field in [kept, kept].into_iter().flatten() {
            put_text(&mut request, field);
        }
        let rows = [
            ["other", "COMIC", "ch:1"],
            kept,
            ["s", "NOVEL", "ch:1"],
            ["s", "COMIC", "ch:2"],
        ];
        put_int(&mut request, rows.len() as i32);
        for field in rows.into_iter().flatten() {
            put_text(&mut request, field);
        }
        assert_eq!(
            removed_favorites(Reader(&request)),
            Some(indices([0, 2, 3]))
        );
        reject_partial_frames(506, &request);
        request[8] = 0xff; // invalid UTF-8 in the first retained key
        assert!(removed_favorites(Reader(&request)).is_none());
        assert_eq!(removed_favorites(Reader(&[0; 8])), Some(indices([])));
    }
}
