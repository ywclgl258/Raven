use crate::{put_int, put_text, wire::Reader};
use regex::Regex;
use std::{
    collections::{BTreeMap, HashSet},
    sync::LazyLock,
};

// Data-only extraction. The remote routing script is never evaluated.
pub fn routing(script: &str) -> Option<Vec<u8>> {
    static PREFIX: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r#"\bb\s*:\s*['"]([0-9]+/)['"]"#).unwrap());
    static DEFAULT: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"var\s+o\s*=\s*([01])\s*;").unwrap());
    static BLOCK: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r"((?:\s*case\s+\d+\s*:\s*)+)o\s*=\s*([01])\s*;\s*break\s*;").unwrap()
    });
    static CASE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"case\s+(\d+)").unwrap());
    let mut out = Vec::new();
    put_text(&mut out, &PREFIX.captures(script)?[1]);
    put_int(&mut out, DEFAULT.captures(script)?[1].parse().ok()?);
    let mut overrides = BTreeMap::new();
    for block in BLOCK.captures_iter(script) {
        let server = block[2].parse::<i32>().ok()?;
        for case in CASE.captures_iter(&block[1]) {
            let bucket = case[1].parse::<i32>().ok()?;
            if !(0..=4095).contains(&bucket) {
                return None;
            }
            overrides.insert(bucket, server);
        }
    }
    if overrides.is_empty() {
        return None;
    }
    for (bucket, server) in overrides {
        put_int(&mut out, bucket);
        put_int(&mut out, server);
    }
    Some(out)
}

pub fn terms(mut r: Reader<'_>) -> Option<Vec<u8>> {
    static TOKEN: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r#"-?(?:[^\s"]|"[^"]*")+"#).unwrap());
    let query = r.text()?;
    let facets = r.strings()?;
    r.finish()?;
    let mut out = Vec::new();
    let mut seen = HashSet::new();
    for token in TOKEN.find_iter(query) {
        let raw = token.as_str();
        let neg = raw.starts_with('-');
        let cleaned = raw
            .strip_prefix('-')
            .unwrap_or(raw)
            .replace('"', "")
            .replace('_', " ");
        let cleaned = cleaned.trim();
        let mut emit = |word: &str| {
            if seen.insert((neg, word.to_owned())) {
                put_int(&mut out, neg.into());
                put_text(&mut out, word);
            }
        };
        let valid = |s: &str| !s.is_empty() && s.encode_utf16().count() <= 200;
        if let Some((field, value)) = cleaned.split_once(':') {
            let field = field.trim();
            if !value.is_empty() && facets.contains(&field) && !cleaned.contains(['/', '#']) {
                if valid(value.trim()) {
                    emit(&format!("{field}:{}", value.trim()));
                }
                continue;
            }
        }
        if cleaned.contains(['/', '#', ':']) {
            for word in cleaned.split(|c: char| c.is_whitespace() || matches!(c, '/' | '#' | ':')) {
                if valid(word) {
                    emit(word);
                }
            }
        } else if valid(cleaned) {
            emit(cleaned);
        }
    }
    Some(out)
}

#[test]
fn routing_groups_and_overrides_do_not_execute_script() {
    let script = "var o=0; b:'123/';case 12: case 13: o=1; break; case 13: o=0; break;";
    let bytes = routing(script).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.text(), Some("123/"));
    for val in [0, 12, 1, 13, 0] {
        assert_eq!(r.int(), Some(val));
    }
    assert_eq!(r.finish(), Some(()));
    assert_eq!(routing(&script.replace("12:", "4096:")), None);
    assert_eq!(routing("var o=0; b:'123/';"), None);
}

#[test]
fn terms_keep_exclusion_and_only_known_facets() {
    let mut req = Vec::new();
    put_text(&mut req, r#"-artist:"a name" a_word a_word unknown:a/b#c"#);
    put_int(&mut req, 1);
    put_text(&mut req, "artist");
    let bytes = terms(Reader(&req)).unwrap();
    let mut r = Reader(&bytes);
    for (neg, value) in [
        (1, "artist:a name"),
        (0, "a word"),
        (0, "unknown"),
        (0, "a"),
        (0, "b"),
        (0, "c"),
    ] {
        assert_eq!(r.int(), Some(neg));
        assert_eq!(r.text(), Some(value));
    }
    assert_eq!(r.finish(), Some(()));
}

// Sort in the JNI-owned buffer. Positive big-endian IDs compare lexicographically.
// Unlike a result page, a language index must keep duplicate entries.
pub fn sorted_ids(mut input: Vec<u8>) -> Option<Vec<u8>> {
    let (ids, tail) = input.as_chunks_mut::<4>();
    if !tail.is_empty()
        || ids.len() > 2_500_000
        || ids.iter().any(|id| i32::from_be_bytes(*id) <= 0)
    {
        return None;
    }
    ids.sort_unstable();
    Some(input)
}

pub fn node_lookup(input: &[u8], key: u32) -> Option<Vec<u8>> {
    // A lone negative address denotes malformed input. (0, 0) is a valid missing leaf.
    let Some((address, length)) = lookup_pointer(input, key) else {
        return Some((-1_i64).to_be_bytes().to_vec());
    };
    let mut out = address.to_be_bytes().to_vec();
    put_int(&mut out, length);
    Some(out)
}

// Inspect a single index node, including *unselected* pointers, before reporting
// a match. A zero data length designates a child pointer, including a missing leaf.
fn lookup_pointer(input: &[u8], key: u32) -> Option<(i64, i32)> {
    use std::cmp::Ordering;
    let mut r = Reader(input);
    let n = r.count()?;
    if n > 16 {
        return None;
    }
    let key = key.to_be_bytes();
    let mut pos = n;
    let mut matched = false;
    for i in 0..n {
        let len = usize::try_from(r.int()?).ok()?;
        if !(1..=32).contains(&len) {
            return None;
        }
        let (bytes, rest) = r.0.split_at_checked(len)?;
        r.0 = rest;
        let ordering = key.as_slice().cmp(bytes);
        if pos == n && ordering != Ordering::Greater {
            pos = i;
            matched = ordering == Ordering::Equal;
        }
    }
    if r.count()? != n {
        return None;
    }
    let mut address = 0_i64;
    let mut length = 0_i32;
    for i in 0..n {
        let offset = r.long()?;
        let size = r.int()?;
        if offset < 0 || !(1..=16 * 1024 * 1024).contains(&size) {
            return None;
        }
        if matched && i == pos {
            address = offset;
            length = size;
        }
    }
    for i in 0..17 {
        let child = r.long()?;
        if child < 0 {
            return None;
        }
        if !matched && i == pos {
            address = child;
        }
    }
    Some((address, length))
}

#[test]
fn language_ids_keep_duplicates_and_reject_invalid_values() {
    let data = |values: &[i32]| {
        values
            .iter()
            .flat_map(|n| n.to_be_bytes())
            .collect::<Vec<_>>()
    };
    assert_eq!(
        sorted_ids(data(&[256, 1, i32::MAX, 1])),
        Some(data(&[1, 1, 256, i32::MAX]))
    );
    assert_eq!(sorted_ids(data(&[1, 0])), None);
    assert_eq!(sorted_ids(vec![1]), None);
}

#[test]
fn node_lookup_checks_unused_offsets_and_unsigned_order() {
    let mut node = Vec::new();
    put_int(&mut node, 1);
    put_int(&mut node, 4);
    node.extend_from_slice(&0x80000000_u32.to_be_bytes());
    put_int(&mut node, 1);
    node.extend_from_slice(&123_i64.to_be_bytes());
    put_int(&mut node, 99);
    for i in 0_i64..17 {
        node.extend_from_slice(&(10 + i).to_be_bytes());
    }
    for (key, address, length) in [(0, 10, 0), (0x80000000, 123, 99), (u32::MAX, 11, 0)] {
        let bytes = node_lookup(&node, key).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.long(), Some(address));
        assert_eq!(r.int(), Some(length));
        assert_eq!(r.finish(), Some(()));
    }
    let invalid = Some((-1_i64).to_be_bytes().to_vec());
    node[28 + 16 * 8] = 0xff;
    assert_eq!(node_lookup(&node, 0x80000000), invalid);
    assert_eq!(node_lookup(&node[..12], 0), invalid);
}

// Search results are a count followed by positive, big-endian signed IDs.
// Negative totals carry a domain error without any trailing IDs.
const INVALID_LENGTH: i32 = -1;
const INVALID_ID: i32 = -2;

pub fn page(input: &mut [u8], mut skip: usize, limit: i32, ascending: bool) -> Option<Vec<u8>> {
    if !(1..=256).contains(&limit) {
        return None;
    }
    let Some((header, body)) = input.split_first_chunk_mut::<4>() else {
        return Some(INVALID_LENGTH.to_be_bytes().to_vec());
    };
    let (ids, tail) = body.as_chunks_mut::<4>();
    if !tail.is_empty() || u32::from_be_bytes(*header) as usize != ids.len() {
        return Some(INVALID_LENGTH.to_be_bytes().to_vec());
    }
    let Some(max) = ids.iter().try_fold(0, |max, &bytes| {
        let id = i32::from_be_bytes(bytes);
        (id > 0).then(|| (id as usize).max(max))
    }) else {
        return Some(INVALID_ID.to_be_bytes().to_vec());
    };
    let mut out = vec![0; 4];
    let end = (limit as usize + 1) * 4;
    if max >= ids.len() * 32 {
        // Big-endian bytes sort lexicographically. Reuse the JNI copy for sparse input.
        ids.sort_unstable();
        let mut previous = [0; 4];
        let mut total = 0i32;
        for index in 0..ids.len() {
            let id = ids[position(index, ids.len(), ascending)];
            if id != previous {
                if total as usize >= skip && out.len() < end {
                    out.extend_from_slice(&id);
                }
                previous = id;
                total += 1;
            }
        }
        out[..4].copy_from_slice(&total.to_be_bytes());
        return Some(out);
    }
    // Never size a bitmap from an untrusted maximum beyond the packed ID budget.
    let words = max / 64 + 1;
    let mut bits = Vec::new();
    bits.try_reserve_exact(words).ok()?;
    bits.resize(words, 0u64);
    for &id in ids.iter() {
        let id = u32::from_be_bytes(id) as usize;
        bits[id / 64] |= 1 << (id % 64);
    }
    let total: u32 = bits.iter().map(|word| word.count_ones()).sum();
    out[..4].copy_from_slice(&total.to_be_bytes());
    if skip >= total as usize {
        return Some(out);
    }
    for index in 0..words {
        let base = position(index, words, ascending);
        let mut word = bits[base];
        let count = word.count_ones() as usize;
        if skip >= count {
            skip -= count;
            continue;
        }
        while word != 0 {
            let bit = if ascending {
                word.trailing_zeros()
            } else {
                63 - word.leading_zeros()
            };
            word ^= 1 << bit;
            if skip > 0 {
                skip -= 1;
            } else {
                put_int(&mut out, (base * 64 + bit as usize) as i32);
                if out.len() == end {
                    return Some(out);
                }
            }
        }
    }
    Some(out)
}

fn position(index: usize, len: usize, ascending: bool) -> usize {
    if ascending {
        index
    } else {
        len - 1 - index
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn packed(values: &[i32]) -> Vec<u8> {
        values.iter().flat_map(|n| n.to_be_bytes()).collect()
    }

    #[test]
    fn missing_leaf_is_distinct_from_invalid_data_pointer() {
        assert_eq!(node_lookup(&[0; 144], 0), Some(vec![0; 12]));
        let mut node = [0; 464];
        node[..16].copy_from_slice(&packed(&[1, 4, -1, 1]));
        assert_eq!(node_lookup(&node, 0), Some(packed(&[-1, -1])));
    }

    #[test]
    fn dense_sparse_paging_matches_sorted_distinct() {
        for largest in [63, 64, 65, 1234, i32::MAX] {
            let mut ids = (0..245).map(|i| (i * 43 % 154) + 1).collect::<Vec<i32>>();
            ids.push(largest);
            let mut data = packed(&[ids.len() as i32]);
            data.extend(packed(&ids));
            ids.sort_unstable();
            ids.dedup();
            for ascending in [true, false] {
                if !ascending {
                    ids.reverse();
                }
                for skip in [0, 1, 12, 64, 130, 151, ids.len(), i32::MAX as usize] {
                    let mut expected = vec![ids.len() as i32];
                    expected.extend(ids.iter().skip(skip).take(12));
                    assert_eq!(
                        page(&mut data.clone(), skip, 12, ascending),
                        Some(packed(&expected))
                    );
                }
            }
        }
    }

    #[test]
    fn malformed_input_and_empty_page() {
        for mut data in [
            vec![0; 3],
            vec![0; 5],
            packed(&[1]),
            packed(&[i32::MAX]),
            packed(&[5, 1]),
        ] {
            assert_eq!(page(&mut data, 0, 12, false), Some(packed(&[-1])));
        }
        for mut data in [packed(&[1, 0]), packed(&[1, -1])] {
            assert_eq!(page(&mut data, 0, 12, false), Some(packed(&[-2])));
        }
        assert_eq!(page(&mut [0; 4], 0, 12, false), Some(vec![0; 4]));
        assert_eq!(page(&mut [0; 4], 0, 0, false), None);
    }
}
