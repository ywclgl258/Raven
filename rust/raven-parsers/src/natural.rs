use crate::put_int;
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

pub fn order(input: &[u8]) -> Option<Vec<u8>> {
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
