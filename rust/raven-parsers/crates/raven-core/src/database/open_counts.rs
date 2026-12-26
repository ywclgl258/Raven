//! The DataStore counters are ordered JSON objects. Preserve their iteration
//! order, including the original position of a key overwritten during cleanup.
use crate::{put_int, put_text, wire::Reader};
use serde::{
    de::{MapAccess, Visitor},
    Deserialize, Deserializer, Serialize, Serializer,
};
use std::{collections::HashMap, fmt, marker::PhantomData};

#[derive(Default)]
pub(super) struct Fields<T>(pub(super) Vec<(String, T)>);

impl<T: Serialize> Serialize for Fields<T> {
    fn serialize<S: Serializer>(&self, output: S) -> Result<S::Ok, S::Error> {
        output.collect_map(self.0.iter().map(|(key, value)| (key, value)))
    }
}

impl<'de, T: Deserialize<'de>> Deserialize<'de> for Fields<T> {
    fn deserialize<D: Deserializer<'de>>(input: D) -> Result<Self, D::Error> {
        struct Ordered<T>(PhantomData<T>);
        impl<'de, T: Deserialize<'de>> Visitor<'de> for Ordered<T> {
            type Value = Fields<T>;

            fn expecting(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
                f.write_str("a counter map")
            }

            fn visit_map<A: MapAccess<'de>>(self, mut map: A) -> Result<Self::Value, A::Error> {
                let mut entries = Vec::new();
                while let Some(entry) = map.next_entry()? {
                    entries.push(entry);
                }
                Ok(Fields::unique(entries.into_iter()))
            }
        }
        input.deserialize_map(Ordered(PhantomData))
    }
}

impl<T> Fields<T> {
    fn unique(entries: impl Iterator<Item = (String, T)>) -> Self {
        let mut positions = HashMap::new();
        let mut rows = Vec::new();
        for (key, value) in entries {
            let pos = *positions.entry(key.clone()).or_insert(rows.len());
            if pos == rows.len() {
                rows.push((key, value));
            } else {
                rows[pos] = (key, value);
            }
        }
        Self(rows)
    }
}

pub(super) fn trimmed(raw: &str) -> &str {
    raw.trim_matches(|c: char| {
        matches!(c, '\u{1c}'..='\u{1f}') || (c.is_whitespace() && c != '\u{85}')
    })
}

type Counts = Fields<i32>;
type Sections = Fields<Counts>;

fn cleaned(rows: Counts, site: bool) -> Counts {
    Fields::unique(rows.0.into_iter().filter_map(|(key, count)| {
        let key = trimmed(&key);
        if key.is_empty() || count <= 0 {
            return None;
        }
        Some((
            if site {
                key.to_lowercase()
            } else {
                key.to_owned()
            },
            count,
        ))
    }))
}

fn sites(raw: &str) -> Option<Counts> {
    if trimmed(raw).is_empty() {
        return Some(Counts::default());
    }
    Some(cleaned(serde_json::from_str(raw).ok()?, true))
}

fn sections(raw: &str) -> Option<Sections> {
    if trimmed(raw).is_empty() {
        return Some(Sections::default());
    }
    let rows: Sections = serde_json::from_str(raw).ok()?;
    Some(Fields::unique(rows.0.into_iter().filter_map(
        |(site, inner)| {
            let site = trimmed(&site);
            let counts = cleaned(inner, false);
            (!site.is_empty() && !counts.0.is_empty()).then(|| (site.to_lowercase(), counts))
        },
    )))
}

impl<T: Default> Fields<T> {
    fn value(&mut self, key: &str) -> &mut T {
        let index = self
            .0
            .iter()
            .position(|(k, _)| k == key)
            .unwrap_or_else(|| {
                self.0.push((key.to_owned(), T::default()));
                self.0.len() - 1
            });
        &mut self.0[index].1
    }
}

fn increment(count: &mut i32) {
    *count = count.wrapping_add(1).max(1);
}

fn write_counts(out: &mut Vec<u8>, counts: Counts) {
    put_int(out, counts.0.len() as i32);
    for (key, value) in counts.0 {
        put_text(out, &key);
        put_int(out, value);
    }
}

pub(super) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    match r.int()? {
        0 => {
            write_counts(&mut out, sites(r.text()?)?);
            let sections = sections(r.text()?)?;
            put_int(&mut out, sections.0.len() as i32);
            for (site, counts) in sections.0 {
                put_text(&mut out, &site);
                write_counts(&mut out, counts);
            }
        }
        1 => {
            let mut rows = sites(r.text()?)?;
            increment(rows.value(r.text()?));
            put_text(&mut out, &serde_json::to_string(&rows).ok()?);
        }
        2 => {
            let mut rows = sections(r.text()?)?;
            let site = r.text()?;
            let section = r.text()?;
            if section.is_empty() || trimmed(section) != section {
                return None;
            }
            increment(rows.value(site).value(section));
            put_text(&mut out, &serde_json::to_string(&rows).ok()?);
        }
        _ => return None,
    }
    r.finish()?;
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn request(mode: i32, args: &[&str]) -> Option<Vec<u8>> {
        let mut input = mode.to_be_bytes().to_vec();
        for field in args {
            put_text(&mut input, field);
        }
        crate::database::run(510, &input)
    }

    #[test]
    fn updates_preserve_order_case_and_integer_overflow_contract() {
        let sites = r#"{" Z ":3,"a":7,"z":2147483647,"b":0,"gone":9,"gone":-1}"#;
        let packet = request(1, &[sites, "z"]).unwrap();
        assert_eq!(Reader(&packet).text(), Some(r#"{"z":1,"a":7}"#));
        let sections = r#"{" Site ":{" X ":1," x ":3," ":4},"empty":{"x":0}}"#;
        let packet = request(2, &[sections, "site", "X"]).unwrap();
        assert_eq!(Reader(&packet).text(), Some(r#"{"site":{"X":2,"x":3}}"#));
        let packet = request(0, &[sites, sections]).unwrap();
        let mut reader = Reader(&packet);
        assert_eq!(reader.count(), Some(2));
        for (site, count) in [("z", i32::MAX), ("a", 7)] {
            assert_eq!(reader.text(), Some(site));
            assert_eq!(reader.int(), Some(count));
        }
        assert_eq!(reader.count(), Some(1));
        assert_eq!(reader.text(), Some("site"));
        assert_eq!(reader.count(), Some(2));
        assert_eq!(reader.text(), Some("X"));
        assert_eq!(reader.int(), Some(1));
        assert_eq!(reader.text(), Some("x"));
        assert_eq!(reader.int(), Some(3));
        assert!(reader.finish().is_some());
        assert!(request(1, &["{", "site"]).is_none());
        assert!(request(2, &["{}", "site"]).is_none());
        assert!(request(0, &["{}", "{}", "extra"]).is_none());
    }
}
