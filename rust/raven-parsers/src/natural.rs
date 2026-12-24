use crate::{put_int, wire::Reader};
use std::cmp::Ordering;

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

// An empty original cannot have a 65535-unit lowercase key in the legacy
// format. This prefix selects host-tokenized keys for JVM/ART Unicode rules.
const TOKENIZED: [u8; 4] = 65535_i32.to_be_bytes();

fn token_order(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let count = r.count()?;
    if !(2..=65536).contains(&count) {
        return None;
    }
    let mut rows = Vec::with_capacity(count);
    for index in 0..count {
        let original = r.text()?;
        let mut tokens = Vec::new();
        for _ in 0..r.count()? {
            let numeric = match r.int()? {
                0 => false,
                1 => true,
                _ => return None,
            };
            let raw = r.text()?;
            if raw.is_empty() {
                return None;
            }
            tokens.push((numeric, raw));
        }
        rows.push((tokens, original, index));
    }
    r.finish()?;
    rows.sort_unstable_by(|a, b| {
        for (&(nx, x), &(ny, y)) in a.0.iter().zip(&b.0) {
            let order = if nx && ny {
                let x = x.trim_start_matches('0');
                let y = y.trim_start_matches('0');
                x.encode_utf16()
                    .count()
                    .cmp(&y.encode_utf16().count())
                    .then_with(|| x.encode_utf16().cmp(y.encode_utf16()))
            } else {
                x.encode_utf16().cmp(y.encode_utf16())
            };
            if order != Ordering::Equal {
                return order;
            }
        }
        a.0.len()
            .cmp(&b.0.len())
            .then_with(|| a.1.encode_utf16().cmp(b.1.encode_utf16()))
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
        return token_order(Reader(body));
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
