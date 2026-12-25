use crate::{put_int, wire::Reader};
use std::{borrow::Cow, cmp::Ordering};

// Big-endian UTF-16 code units preserve Android's String.compareTo order.
// Both keys come from the same Android runtime so case mapping stays version-compatible.
type Unit = [u8; 2];
const ZERO: Unit = [0, b'0'];

fn read<'a>(input: &mut &'a [Unit]) -> Option<&'a [Unit]> {
    let (&size, tail) = input.split_first()?;
    let (key, rest) = tail.split_at_checked(u16::from_be_bytes(size) as usize)?;
    *input = rest;
    Some(key)
}

fn digit(c: Unit) -> bool {
    c[0] == 0 && c[1].is_ascii_digit()
}

fn number<'a>(text: &mut &'a [Unit]) -> &'a [Unit] {
    let end = text.iter().position(|&c| !digit(c)).unwrap_or(text.len());
    let (digits, rest) = text.split_at(end);
    *text = rest;
    let start = digits.iter().position(|&c| c != ZERO).unwrap_or(end - 1);
    &digits[start..]
}

pub(super) fn compare(mut a: &[Unit], mut b: &[Unit]) -> Ordering {
    while !a.is_empty() && !b.is_empty() {
        let order = if digit(a[0]) && digit(b[0]) {
            let x = number(&mut a);
            let y = number(&mut b);
            x.len().cmp(&y.len()).then_with(|| x.cmp(y))
        } else if !digit(a[0]) && !digit(b[0]) {
            let (x, left) = a.split_at(a.iter().position(|&c| digit(c)).unwrap_or(a.len()));
            let (y, right) = b.split_at(b.iter().position(|&c| digit(c)).unwrap_or(b.len()));
            a = left;
            b = right;
            x.cmp(y)
        } else {
            return a[0].cmp(&b[0]);
        };
        if order != Ordering::Equal {
            return order;
        }
    }
    a.len().cmp(&b.len())
}

// An empty original always has a zero-length lowercase key in the legacy format.
const TOKENIZED: [u8; 4] = 65535_i32.to_be_bytes();
const TOKENIZED_UTF16: [u8; 4] = 65534_i32.to_be_bytes();

fn token_text<'a>(r: &mut Reader<'a>, utf16: bool) -> Option<Cow<'a, [Unit]>> {
    if !utf16 {
        return Some(Cow::Owned(
            r.text()?.encode_utf16().map(u16::to_be_bytes).collect(),
        ));
    }
    let size = usize::try_from(r.int()?).ok()?;
    let (bytes, rest) = r.0.split_at_checked(size)?;
    let (units, tail) = bytes.as_chunks::<2>();
    r.0 = rest;
    tail.is_empty().then_some(Cow::Borrowed(units))
}

fn significant(digits: &[Unit]) -> &[Unit] {
    let start = digits
        .iter()
        .position(|&c| c != ZERO)
        .unwrap_or(digits.len());
    &digits[start..]
}

fn token_order(mut r: Reader<'_>, utf16: bool) -> Option<Vec<u8>> {
    let count = r.count()?;
    if !(2..=65536).contains(&count) {
        return None;
    }
    let mut rows = Vec::with_capacity(count);
    for index in 0..count {
        let original = token_text(&mut r, utf16)?;
        let mut tokens = Vec::new();
        for _ in 0..r.count()? {
            let numeric = match r.int()? {
                0 => false,
                1 => true,
                _ => return None,
            };
            let raw = token_text(&mut r, utf16)?;
            if raw.is_empty() {
                return None;
            }
            tokens.push((numeric, raw));
        }
        rows.push((tokens, original, index));
    }
    r.finish()?;
    rows.sort_unstable_by(|a, b| {
        for ((nx, x), (ny, y)) in a.0.iter().zip(&b.0) {
            let order = if *nx && *ny {
                let x = significant(x);
                let y = significant(y);
                x.len().cmp(&y.len()).then_with(|| x.cmp(y))
            } else {
                x.cmp(y)
            };
            if order != Ordering::Equal {
                return order;
            }
        }
        a.0.len()
            .cmp(&b.0.len())
            .then_with(|| a.1.cmp(&b.1))
            .then_with(|| a.2.cmp(&b.2))
    });
    let mut out = Vec::with_capacity(count * 4);
    for (_, _, index) in rows {
        put_int(&mut out, index as i32);
    }
    Some(out)
}

pub fn order(input: &[u8]) -> Option<Vec<u8>> {
    if let Some(body) = input.strip_prefix(&TOKENIZED) {
        return token_order(Reader(body), false);
    }
    if let Some(body) = input.strip_prefix(&TOKENIZED_UTF16) {
        return token_order(Reader(body), true);
    }
    let (mut units, tail) = input.as_chunks::<2>();
    if !tail.is_empty() {
        return None;
    }
    let mut rows = Vec::new();
    while !units.is_empty() {
        if rows.len() >= 65536 {
            return None;
        }
        let original = read(&mut units)?;
        let lower = read(&mut units)?;
        rows.push((lower, original, rows.len()));
    }
    rows.sort_unstable_by(|a, b| {
        compare(a.0, b.0)
            .then_with(|| a.1.cmp(b.1))
            .then_with(|| a.2.cmp(&b.2))
    });
    let mut output = Vec::with_capacity(rows.len() * 4);
    for (_, _, index) in rows {
        put_int(&mut output, index as i32);
    }
    Some(output)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn put_units(data: &mut Vec<u8>, units: &[u16]) {
        put_int(data, std::mem::size_of_val(units) as i32);
        data.extend(units.iter().copied().flat_map(u16::to_be_bytes));
    }

    #[test]
    fn utf16_tokens_keep_lone_surrogates_numeric_ties_and_duplicate_indices() {
        let emoji = &[0xd83d, 0xde00][..];
        let rows = [
            (emoji, "１０"),
            (&[0xdc00], "1"),
            (emoji, "２"),
            (emoji, "2"),
            (&[0xd800], "1"),
            (emoji, "02"),
            (emoji, "２"),
            (emoji, "000"),
        ];
        let mut data = TOKENIZED_UTF16.to_vec();
        put_int(&mut data, rows.len() as i32);
        for (prefix, digits) in rows {
            let digits: Vec<_> = digits.encode_utf16().collect();
            put_units(&mut data, &[prefix, &digits].concat());
            put_int(&mut data, 2);
            put_int(&mut data, 0);
            put_units(&mut data, prefix);
            put_int(&mut data, 1);
            put_units(&mut data, &digits);
        }
        assert_eq!(
            order(&data),
            Some([4_i32, 7, 5, 3, 2, 6, 0, 1].map(i32::to_be_bytes).concat())
        );
        data.pop();
        assert!(order(&data).is_none());
    }

    #[test]
    fn utf16_tokens_accept_long_keys_and_reject_odd_byte_lengths() {
        let mut data = TOKENIZED_UTF16.to_vec();
        put_int(&mut data, 2);
        let long = vec![0x61; 65_536];
        for key in [&long[..], &long[..1]] {
            put_units(&mut data, key);
            put_int(&mut data, 1);
            put_int(&mut data, 0);
            put_units(&mut data, key);
        }
        assert_eq!(
            order(&data),
            Some([1_i32, 0].map(i32::to_be_bytes).concat())
        );
        data.pop();
        let last_length = data.len() - 2;
        data[last_length] = 1;
        assert!(order(&data).is_none());
    }

    #[test]
    fn platform_tokens_preserve_unicode_boundaries_and_utf16_ties() {
        let mut data = TOKENIZED.to_vec();
        put_int(&mut data, 5);
        for (prefix, digits) in [
            ("😀", "１０"),
            ("😀", "２"),
            ("\u{e000}", "1"),
            ("😀", "２"),
            ("😀", "02"),
        ] {
            crate::put_text(&mut data, &format!("{prefix}{digits}"));
            put_int(&mut data, 2);
            put_int(&mut data, 0);
            crate::put_text(&mut data, prefix);
            put_int(&mut data, 1);
            crate::put_text(&mut data, digits);
        }
        assert_eq!(
            order(&data),
            Some([4_i32, 1, 3, 0, 2].map(i32::to_be_bytes).concat())
        );
        data.pop();
        assert!(order(&data).is_none());
    }

    #[test]
    fn numeric_runs_keep_original_case_and_stable_ties() {
        let mut data = Vec::new();
        for raw in [
            "Page10",
            "page2",
            "Page02",
            "page2",
            "page0",
            "",
            "page9999999999999999999999",
        ] {
            for key in [raw.to_owned(), raw.to_lowercase()] {
                data.extend_from_slice(&(key.len() as u16).to_be_bytes());
                data.extend(key.encode_utf16().flat_map(u16::to_be_bytes));
            }
        }
        let expected = [5, 4, 2, 1, 3, 0, 6]
            .into_iter()
            .flat_map(i32::to_be_bytes)
            .collect();
        assert_eq!(order(&data), Some(expected));
        assert!(order(&data[1..]).is_none());
        assert!(order(&[0, 2, 1, 2]).is_none());
    }
}
