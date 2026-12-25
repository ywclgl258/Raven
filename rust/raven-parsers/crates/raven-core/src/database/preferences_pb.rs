//! Zero-dependency decoder for Android DataStore `preferences_pb` (proto3 wire format).
//!
//! Schema (`androidx.datastore.preferences.PreferencesProto`):
//! - `PreferenceMap`: repeated field 1 (length-delimited) `Entry`
//! - `Entry`: field 1 (string) `key`, field 2 (length-delimited) `Value`
//! - `Value`: oneof `1=bool, 2=float, 3=int32, 4=int64, 5=string, 6=StringSet, 7=double, 8=bytes`
//! - `StringSet`: repeated field 1 (string) `strings`

use crate::{put_int, put_text};
use std::collections::BTreeSet;

const WIRE_VARINT: u64 = 0;
const WIRE_I64: u64 = 1;
const WIRE_LEN: u64 = 2;
const WIRE_I32: u64 = 5;

const TYPE_STRING: &str = "string";
const TYPE_BOOLEAN: &str = "boolean";
const TYPE_INT: &str = "int";
const TYPE_LONG: &str = "long";
const TYPE_FLOAT: &str = "float";
const TYPE_STRING_SET: &str = "stringset";

const MAX_ENTRIES: usize = 4096;

#[derive(Debug, PartialEq, Eq)]
struct DecodedEntry {
    key: String,
    kind: &'static str,
    value: String,
}

fn fail(message: &str) -> Vec<u8> {
    let mut out = Vec::new();
    put_int(&mut out, 0);
    put_text(&mut out, message);
    out
}

pub(super) fn run(data: &[u8]) -> Option<Vec<u8>> {
    match decode_preference_map(data) {
        Ok(entries) => {
            let mut out = Vec::new();
            put_int(&mut out, 1);
            put_int(&mut out, entries.len() as i32);
            for entry in entries {
                put_text(&mut out, &entry.key);
                put_text(&mut out, entry.kind);
                put_text(&mut out, &entry.value);
            }
            Some(out)
        }
        Err(msg) => Some(fail(&msg)),
    }
}

struct ProtoReader<'a> {
    bytes: &'a [u8],
    pos: usize,
}

impl<'a> ProtoReader<'a> {
    fn new(bytes: &'a [u8]) -> Self {
        Self { bytes, pos: 0 }
    }

    fn is_eof(&self) -> bool {
        self.pos >= self.bytes.len()
    }

    fn read_varint(&mut self) -> Result<u64, String> {
        let mut result: u64 = 0;
        let mut shift = 0u32;
        loop {
            if self.pos >= self.bytes.len() {
                return Err("truncated varint in preferences_pb".into());
            }
            let b = self.bytes[self.pos];
            self.pos += 1;
            if shift == 63 && b > 1 {
                return Err("varint overflow in preferences_pb".into());
            }
            result |= u64::from(b & 0x7f) << shift;
            if (b & 0x80) == 0 {
                return Ok(result);
            }
            shift += 7;
            if shift >= 64 {
                return Err("varint exceeds 64 bits in preferences_pb".into());
            }
        }
    }

    fn read_tag(&mut self) -> Result<(u64, u64), String> {
        let tag = self.read_varint()?;
        let field = tag >> 3;
        let wire = tag & 0x07;
        if field == 0 {
            return Err("invalid field number 0 in preferences_pb".into());
        }
        Ok((field, wire))
    }

    fn read_fixed32(&mut self) -> Result<u32, String> {
        let end = self
            .pos
            .checked_add(4)
            .filter(|e| *e <= self.bytes.len())
            .ok_or_else(|| "truncated fixed32 in preferences_pb".to_owned())?;
        let raw = [
            self.bytes[self.pos],
            self.bytes[self.pos + 1],
            self.bytes[self.pos + 2],
            self.bytes[self.pos + 3],
        ];
        self.pos = end;
        Ok(u32::from_le_bytes(raw))
    }

    fn read_len_delimited(&mut self) -> Result<&'a [u8], String> {
        let len = usize::try_from(self.read_varint()?)
            .map_err(|_| "length overflow in preferences_pb".to_owned())?;
        let end = self
            .pos
            .checked_add(len)
            .filter(|e| *e <= self.bytes.len())
            .ok_or_else(|| "truncated length-delimited field in preferences_pb".to_owned())?;
        let slice = &self.bytes[self.pos..end];
        self.pos = end;
        Ok(slice)
    }

    fn read_string(&mut self) -> Result<String, String> {
        let raw = self.read_len_delimited()?;
        std::str::from_utf8(raw)
            .map(str::to_owned)
            .map_err(|_| "invalid UTF-8 string in preferences_pb".into())
    }

    fn skip_field(&mut self, wire: u64) -> Result<(), String> {
        match wire {
            WIRE_VARINT => {
                self.read_varint()?;
                Ok(())
            }
            WIRE_I64 => {
                let end = self
                    .pos
                    .checked_add(8)
                    .filter(|e| *e <= self.bytes.len())
                    .ok_or_else(|| "truncated fixed64 in preferences_pb".to_owned())?;
                self.pos = end;
                Ok(())
            }
            WIRE_LEN => {
                self.read_len_delimited()?;
                Ok(())
            }
            WIRE_I32 => {
                self.read_fixed32()?;
                Ok(())
            }
            other => Err(format!("unsupported wire type {other} in preferences_pb")),
        }
    }
}

fn decode_preference_map(bytes: &[u8]) -> Result<Vec<DecodedEntry>, String> {
    let mut reader = ProtoReader::new(bytes);
    let mut entries = Vec::new();
    while !reader.is_eof() {
        let (field, wire) = reader.read_tag()?;
        if field == 1 {
            if wire != WIRE_LEN {
                return Err("preference map entry must be length-delimited".into());
            }
            if entries.len() >= MAX_ENTRIES {
                return Err("preferences_pb exceeds maximum entry count".into());
            }
            let entry_bytes = reader.read_len_delimited()?;
            if let Some(entry) = decode_entry(entry_bytes)? {
                entries.push(entry);
            }
        } else {
            reader.skip_field(wire)?;
        }
    }
    Ok(entries)
}

fn decode_entry(bytes: &[u8]) -> Result<Option<DecodedEntry>, String> {
    let mut reader = ProtoReader::new(bytes);
    let mut key: Option<String> = None;
    let mut value: Option<(&'static str, String)> = None;
    while !reader.is_eof() {
        let (field, wire) = reader.read_tag()?;
        match field {
            1 => {
                if wire != WIRE_LEN {
                    return Err("preference entry key must be length-delimited".into());
                }
                key = Some(reader.read_string()?);
            }
            2 => {
                if wire != WIRE_LEN {
                    return Err("preference entry value must be length-delimited".into());
                }
                let val_bytes = reader.read_len_delimited()?;
                value = Some(decode_value(val_bytes)?);
            }
            _ => reader.skip_field(wire)?,
        }
    }
    let Some(key) = key.filter(|k| !k.is_empty()) else {
        return Ok(None);
    };
    let Some((kind, value)) = value else {
        return Ok(None);
    };
    Ok(Some(DecodedEntry { key, kind, value }))
}

fn decode_value(bytes: &[u8]) -> Result<(&'static str, String), String> {
    let mut reader = ProtoReader::new(bytes);
    let mut decoded: Option<(&'static str, String)> = None;
    while !reader.is_eof() {
        let (field, wire) = reader.read_tag()?;
        decoded = match field {
            1 => {
                if wire != WIRE_VARINT {
                    return Err("boolean preference must use varint encoding".into());
                }
                let v = reader.read_varint()? != 0;
                Some((TYPE_BOOLEAN, v.to_string()))
            }
            2 => {
                if wire != WIRE_I32 {
                    return Err("float preference must use fixed32 encoding".into());
                }
                let f = f32::from_bits(reader.read_fixed32()?);
                Some((TYPE_FLOAT, f.to_string()))
            }
            3 => {
                if wire != WIRE_VARINT {
                    return Err("integer preference must use varint encoding".into());
                }
                let v = reader.read_varint()? as i32;
                Some((TYPE_INT, v.to_string()))
            }
            4 => {
                if wire != WIRE_VARINT {
                    return Err("long preference must use varint encoding".into());
                }
                let v = reader.read_varint()? as i64;
                Some((TYPE_LONG, v.to_string()))
            }
            5 => {
                if wire != WIRE_LEN {
                    return Err("string preference must use length-delimited encoding".into());
                }
                Some((TYPE_STRING, reader.read_string()?))
            }
            6 => {
                if wire != WIRE_LEN {
                    return Err("string set preference must use length-delimited encoding".into());
                }
                let set_bytes = reader.read_len_delimited()?;
                let json = decode_string_set(set_bytes)?;
                Some((TYPE_STRING_SET, json))
            }
            7 => {
                return Err("unsupported preference value type double".into());
            }
            8 => {
                return Err("unsupported preference value type bytes".into());
            }
            _ => {
                reader.skip_field(wire)?;
                decoded
            }
        };
    }
    decoded.ok_or_else(|| "empty preference value in preferences_pb".into())
}

fn decode_string_set(bytes: &[u8]) -> Result<String, String> {
    let mut reader = ProtoReader::new(bytes);
    let mut items = BTreeSet::new();
    while !reader.is_eof() {
        let (field, wire) = reader.read_tag()?;
        if field == 1 {
            if wire != WIRE_LEN {
                return Err("string set item must be length-delimited".into());
            }
            items.insert(reader.read_string()?);
        } else {
            reader.skip_field(wire)?;
        }
    }
    let ordered: Vec<String> = items.into_iter().collect();
    serde_json::to_string(&ordered).map_err(|_| "failed to encode string set JSON".into())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn put_varint(out: &mut Vec<u8>, mut value: u64) {
        loop {
            let mut byte = (value & 0x7f) as u8;
            value >>= 7;
            if value != 0 {
                byte |= 0x80;
            }
            out.push(byte);
            if value == 0 {
                break;
            }
        }
    }

    fn put_pb_tag(out: &mut Vec<u8>, field: u64, wire: u64) {
        put_varint(out, (field << 3) | wire);
    }

    fn put_pb_bytes(out: &mut Vec<u8>, field: u64, bytes: &[u8]) {
        put_pb_tag(out, field, WIRE_LEN);
        put_varint(out, bytes.len() as u64);
        out.extend_from_slice(bytes);
    }

    fn put_pb_entry(out: &mut Vec<u8>, key: &str, value_bytes: &[u8]) {
        let mut entry = Vec::new();
        put_pb_bytes(&mut entry, 1, key.as_bytes());
        put_pb_bytes(&mut entry, 2, value_bytes);
        put_pb_bytes(out, 1, &entry);
    }

    #[test]
    fn decodes_all_supported_preference_types() {
        let mut pb = Vec::new();

        let mut v_bool = Vec::new();
        put_pb_tag(&mut v_bool, 1, WIRE_VARINT);
        put_varint(&mut v_bool, 1);
        put_pb_entry(&mut pb, "auto_fullscreen", &v_bool);

        let mut v_float = Vec::new();
        put_pb_tag(&mut v_float, 2, WIRE_I32);
        v_float.extend_from_slice(&1.25f32.to_bits().to_le_bytes());
        put_pb_entry(&mut pb, "subtitle_font_scale", &v_float);

        let mut v_int = Vec::new();
        put_pb_tag(&mut v_int, 3, WIRE_VARINT);
        put_varint(&mut v_int, 42);
        put_pb_entry(&mut pb, "reader_prefetch_pages", &v_int);

        let mut v_long = Vec::new();
        put_pb_tag(&mut v_long, 4, WIRE_VARINT);
        put_varint(&mut v_long, 1_700_000_000_000u64);
        put_pb_entry(&mut pb, "webdav_last_sync_at", &v_long);

        let mut v_str = Vec::new();
        put_pb_bytes(&mut v_str, 5, b"DARK");
        put_pb_entry(&mut pb, "theme_mode", &v_str);

        let mut ss = Vec::new();
        put_pb_bytes(&mut ss, 1, b"nhentai");
        put_pb_bytes(&mut ss, 1, b"iwara");
        let mut v_set = Vec::new();
        put_pb_bytes(&mut v_set, 6, &ss);
        put_pb_entry(&mut pb, "pinned_site_ids", &v_set);

        let decoded = decode_preference_map(&pb).unwrap();
        assert_eq!(
            decoded,
            vec![
                DecodedEntry {
                    key: "auto_fullscreen".into(),
                    kind: TYPE_BOOLEAN,
                    value: "true".into()
                },
                DecodedEntry {
                    key: "subtitle_font_scale".into(),
                    kind: TYPE_FLOAT,
                    value: "1.25".into()
                },
                DecodedEntry {
                    key: "reader_prefetch_pages".into(),
                    kind: TYPE_INT,
                    value: "42".into()
                },
                DecodedEntry {
                    key: "webdav_last_sync_at".into(),
                    kind: TYPE_LONG,
                    value: "1700000000000".into()
                },
                DecodedEntry {
                    key: "theme_mode".into(),
                    kind: TYPE_STRING,
                    value: "DARK".into()
                },
                DecodedEntry {
                    key: "pinned_site_ids".into(),
                    kind: TYPE_STRING_SET,
                    value: "[\"iwara\",\"nhentai\"]".into()
                },
            ]
        );
    }

    #[test]
    fn rejects_double_bytes_and_truncated_frames() {
        let mut pb_double = Vec::new();
        let mut v_double = Vec::new();
        put_pb_tag(&mut v_double, 7, WIRE_I64);
        v_double.extend_from_slice(&1.5f64.to_bits().to_le_bytes());
        put_pb_entry(&mut pb_double, "bad_double", &v_double);
        assert!(decode_preference_map(&pb_double).is_err());

        let mut pb_bytes = Vec::new();
        let mut v_bytes = Vec::new();
        put_pb_bytes(&mut v_bytes, 8, &[1, 2, 3]);
        put_pb_entry(&mut pb_bytes, "bad_bytes", &v_bytes);
        assert!(decode_preference_map(&pb_bytes).is_err());

        assert!(decode_preference_map(&[0x0a, 0x05, 0x01]).is_err());
        assert!(decode_preference_map(&[0x08, 0x80]).is_err());
        assert_eq!(decode_preference_map(&[]).unwrap(), vec![]);
    }
}
