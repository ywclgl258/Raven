//! The request and result frames use signed big-endian integers and length-prefixed UTF-8.
use crate::put_int;
use serde::de::{Deserialize, Deserializer, Error, MapAccess, Visitor};
use std::collections::HashMap;

pub fn flag(r: &mut Reader<'_>) -> Option<bool> {
    match r.int()? {
        0 => Some(false),
        1 => Some(true),
        _ => None,
    }
}

/// Reject ambiguous duplicate keys before interpreting a policy or signed rule.
pub(crate) fn unique_object<'a, V: Deserialize<'a>>(plain: &'a [u8]) -> Option<HashMap<String, V>> {
    struct Object<T>(std::marker::PhantomData<T>);
    impl<'de, T: Deserialize<'de>> Visitor<'de> for Object<T> {
        type Value = HashMap<String, T>;
        fn expecting(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
            f.write_str("JSON object with unique fields")
        }
        fn visit_map<A: MapAccess<'de>>(self, mut map: A) -> Result<Self::Value, A::Error> {
            let mut values = HashMap::new();
            while let Some((key, value)) = map.next_entry()? {
                if values.insert(key, value).is_some() {
                    return Err(A::Error::custom("duplicate JSON field"));
                }
            }
            Ok(values)
        }
    }
    let mut parser = serde_json::Deserializer::from_slice(plain);
    let result = parser
        .deserialize_map(Object(std::marker::PhantomData))
        .ok()?;
    parser.end().ok()?;
    Some(result)
}

pub struct Reader<'a>(pub &'a [u8]);

impl<'a> Reader<'a> {
    pub fn int(&mut self) -> Option<i32> {
        let (bytes, rest) = self.0.split_first_chunk()?;
        self.0 = rest;
        Some(i32::from_be_bytes(*bytes))
    }

    pub fn long(&mut self) -> Option<i64> {
        let (bytes, rest) = self.0.split_first_chunk()?;
        self.0 = rest;
        Some(i64::from_be_bytes(*bytes))
    }

    pub fn count(&mut self) -> Option<usize> {
        let count = usize::try_from(self.int()?).ok()?;
        (count <= self.0.len() / 4).then_some(count)
    }

    pub fn bytes(&mut self) -> Option<&'a [u8]> {
        let size = usize::try_from(self.int()?).ok()?;
        let (bytes, rest) = self.0.split_at_checked(size)?;
        self.0 = rest;
        Some(bytes)
    }

    pub fn text(&mut self) -> Option<&'a str> {
        let size = usize::try_from(self.int()?).ok()?;
        let (bytes, rest) = self.0.split_at_checked(size)?;
        self.0 = rest;
        std::str::from_utf8(bytes).ok()
    }

    pub fn strings(&mut self) -> Option<Vec<&'a str>> {
        (0..self.count()?).map(|_| self.text()).collect()
    }

    pub fn finish(self) -> Option<()> {
        self.0.is_empty().then_some(())
    }
}

pub fn indices(values: impl IntoIterator<Item = usize>) -> Vec<u8> {
    let mut out = vec![0; 4];
    for value in values {
        put_int(&mut out, value as i32);
    }
    let count = (out.len() / 4 - 1) as i32;
    out[..4].copy_from_slice(&count.to_be_bytes());
    out
}

#[test]
fn rejects_truncated_or_oversized_frames() {
    assert!(Reader(&[255; 4]).text().is_none());
    assert!(Reader(&[0, 0, 0, 2, 1]).text().is_none());
    assert!(Reader(&[0, 0, 0, 1, 255]).text().is_none());
    assert!(Reader(&[127, 255, 255, 255]).strings().is_none());
    assert!(Reader(&[0; 7]).long().is_none());
    assert!(Reader(&[0]).finish().is_none());
}
