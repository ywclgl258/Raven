//! Public gallery metadata and deterministic page URLs. No script evaluation.
use super::*;
use serde_json::Value;
use std::collections::HashSet;

/// Route a whole gallery from the data-only gg.js table. Only numeric path
/// components and lowercase hexadecimal file IDs can enter the fixed origins.
pub(super) fn pages(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let prefix = r.text()?.strip_suffix('/')?;
    let default = r.int()?;
    if prefix.is_empty()
        || !prefix.bytes().all(|c| c.is_ascii_digit())
        || !(0..=1).contains(&default)
    {
        return None;
    }
    let mut routing = [default as u8; 4096];
    for _ in 0..r.count()? {
        let slot = usize::try_from(r.int()?).ok()?;
        let server = r.int()?;
        if !(0..=1).contains(&server) {
            return None;
        }
        *routing.get_mut(slot)? = server as u8;
    }
    let count = r.count()?;
    if count == 0 {
        return None;
    }
    let mut out = Vec::new();
    put_int(&mut out, count as i32);
    for _ in 0..count {
        let file = r.text()?;
        if file.len() != 64
            || !file
                .bytes()
                .all(|b| b.is_ascii_hexdigit() && !b.is_ascii_uppercase())
        {
            return None;
        }
        let dir1 = &file[63..];
        let dir2 = &file[61..63];
        let bucket =
            usize::from_str_radix(dir1, 16).ok()? * 256 + usize::from_str_radix(dir2, 16).ok()?;
        let server = routing[bucket];
        let shard = char::from(b'a' + server);
        put_text(
            &mut out,
            &format!(
                "https://w{}.gold-usergeneratedcontent.net/{prefix}/{bucket}/{file}.webp",
                server + 1
            ),
        );
        put_text(&mut out, &format!("https://{shard}tn.gold-usergeneratedcontent.net/webpbigtn/{dir1}/{dir2}/{file}.webp"));
        put_int(&mut out, r.int()?.max(0));
        put_int(&mut out, r.int()?.max(0));
        if out.len() > crate::MAX_BYTES {
            return None;
        }
    }
    r.finish()?;
    Some(out)
}

fn string(value: &Value) -> Option<&str> {
    match value {
        Value::String(s) => Some(s),
        Value::Null => Some(""),
        _ => None,
    }
}
fn int(value: &Value) -> i32 {
    value
        .as_i64()
        .and_then(|n| n.try_into().ok())
        .or_else(|| value.as_str()?.parse().ok())
        .unwrap_or_default()
}

fn array(value: &Value) -> &[Value] {
    value.as_array().map(Vec::as_slice).unwrap_or_default()
}

pub(super) fn gallery(input: &[u8]) -> Option<Vec<u8>> {
    // -1 requests the script wrapper. Do not accept arbitrary JSON on this
    // route or execute script content. The ordinary 368 input stays JSON-only.
    if let Some(packet) = input.strip_prefix(&(-1_i32).to_be_bytes()) {
        let mut r = Reader(packet);
        let script = r.text()?;
        r.finish()?;
        return Some(script_record(script).unwrap_or_default());
    }
    Some(gallery_record(input).unwrap_or_default())
}

fn script_record(script: &str) -> Option<Vec<u8>> {
    let rest = script.trim_ascii().strip_prefix("var")?;
    if !rest.as_bytes().first()?.is_ascii_whitespace() {
        return None;
    }
    let raw = rest
        .trim_ascii_start()
        .strip_prefix("galleryinfo")?
        .trim_ascii_start()
        .strip_prefix('=')?
        .trim_ascii();
    let json = raw.strip_suffix(';').unwrap_or(raw).trim_ascii_end();
    if json.len() > crate::MAX_TEXT {
        return None;
    }
    gallery_record(json.as_bytes())
}

fn gallery_record(input: &[u8]) -> Option<Vec<u8>> {
    let obj: Value = serde_json::from_slice(input).ok()?;
    // Never emit records on a blocked or ambiguous access flag. The host
    // owns the exact Forbidden and mismatch error mapping.
    match &obj["blocked"] {
        Value::Null | Value::Bool(false) => {}
        Value::Number(n) if n.as_i64() == Some(0) => {}
        Value::String(s) if s == "0" || s == "false" => {}
        _ => return None,
    }
    let id = match &obj["id"] {
        Value::Number(n) => n.as_u64()?.to_string(),
        Value::String(s) if !s.is_empty() && s.bytes().all(|b| b.is_ascii_digit()) => s.clone(),
        _ => return None,
    };
    let mut out = Vec::new();
    put_text(&mut out, &id);
    for (key, alt) in [
        ("title", "japanese_title"),
        ("japanese_title", "japanese_title"),
        ("language_localname", "language"),
        ("type", "type"),
        ("date", "date"),
    ] {
        let value = string(&obj[key])?;
        put_text(
            &mut out,
            if value.trim().is_empty() {
                string(&obj[alt])?
            } else {
                value
            },
        );
    }
    let files = obj["files"].as_array()?;
    if files.is_empty() {
        return None;
    }
    put_int(&mut out, files.len() as i32);
    for file in files {
        put_text(&mut out, file["hash"].as_str()?);
        put_int(&mut out, int(&file["width"]));
        put_int(&mut out, int(&file["height"]));
    }
    let mut seen = HashSet::new();
    let related: Vec<_> = array(&obj["related"])
        .iter()
        .map(int)
        .filter(|n| *n > 0 && seen.insert(*n))
        .collect();
    put_int(&mut out, related.len() as i32);
    for n in related {
        put_int(&mut out, n);
    }
    for (key, prop, kind) in [
        ("artists", "artist", "artist"),
        ("groups", "group", "group"),
        ("parodys", "parody", "series"),
        ("characters", "character", "character"),
        ("tags", "tag", "tag"),
    ] {
        for row in array(&obj[key]) {
            let label = string(&row[prop])?;
            if label.trim().is_empty() {
                continue;
            }
            let one = |k: &str| row[k].as_i64() == Some(1) || row[k].as_str() == Some("1");
            let namespace = if kind == "tag" && one("female") {
                "female"
            } else if kind == "tag" && one("male") {
                "male"
            } else {
                kind
            };
            put_text(&mut out, namespace);
            put_text(&mut out, label);
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn page_routes_preserve_file_order_and_server_overrides() {
        let mut input = Vec::new();
        put_text(&mut input, "123/");
        for n in [0, 1, 0xcab, 1, 2] {
            put_int(&mut input, n);
        }
        let files = [format!("{}abc", "0".repeat(61)), "0".repeat(64)];
        for file in &files {
            put_text(&mut input, file);
            put_int(&mut input, -1);
            put_int(&mut input, 300);
        }
        let bytes = crate::books::run(331, &input).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(2));
        for (i, server, thumb, bucket, dirs) in [(0, 2, "b", 0xcab, "c/ab"), (1, 1, "a", 0, "0/00")]
        {
            let file = &files[i];
            assert_eq!(
                r.text().unwrap(),
                format!("https://w{server}.gold-usergeneratedcontent.net/123/{bucket}/{file}.webp")
            );
            assert_eq!(
                r.text().unwrap(),
                format!(
                    "https://{thumb}tn.gold-usergeneratedcontent.net/webpbigtn/{dirs}/{file}.webp"
                )
            );
            assert_eq!(r.int(), Some(0));
            assert_eq!(r.int(), Some(300));
        }
        r.finish().unwrap();
        assert!(pages(Reader(&input[..input.len() - 1])).is_none());
        input[4] = b'.';
        assert!(pages(Reader(&input)).is_none());
    }

    const GALLERY: &str = r#"{"id":100,"blocked":false,"japanese_title":"Alt","language":"zh",
        "files":[{"hash":"image","width":120,"height":"300"}],
        "related":[0, "4", 4, 1, 7],"artists":[{"artist":"Author"}],
        "parodys":[{"parody":"Series"}],"tags":[{"tag":"Tag","female":"1","male":1}]}"#;
    #[test]
    fn metadata_keeps_site_facet_order_and_deduplicates_related_ids() {
        let bytes = gallery(GALLERY.as_bytes()).unwrap();
        let mut r = Reader(&bytes);
        for field in ["100", "Alt", "Alt", "zh", "", ""] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("image"));
        for n in [120, 300, 3, 4, 1, 7] {
            assert_eq!(r.int(), Some(n));
        }
        for field in ["artist", "Author", "series", "Series", "female", "Tag"] {
            assert_eq!(r.text(), Some(field));
        }
        assert!(r.finish().is_some());
    }

    #[test]
    fn script_route_accepts_only_data_assignments_and_respects_blocked_flag() {
        let wrap = |text: &str| {
            let mut packet = (-1_i32).to_be_bytes().to_vec();
            put_text(&mut packet, text);
            gallery(&packet)
        };
        let expected = gallery(GALLERY.as_bytes());
        assert_eq!(wrap(&format!(" var\tgalleryinfo = {GALLERY};\n")), expected);
        assert_eq!(wrap(&format!("var galleryinfo={GALLERY}")), expected);
        for script in [
            GALLERY.to_string(),
            format!("vargalleryinfo={GALLERY}"),
            format!("var galleryinfo={GALLERY};extra()"),
            format!("var galleryinfo={}", GALLERY.replace("false", "true")),
        ] {
            assert_eq!(wrap(&script), Some(Vec::new()));
        }
    }

    #[test]
    fn blocked_or_ambiguous_metadata_never_emits_a_record() {
        for body in [
            "<html>",
            "{}",
            r#"{"id":1,"files":[]}"#,
            r#"{"id":1,"files":[{}]}"#,
        ] {
            assert_eq!(gallery(body.as_bytes()), Some(Vec::new()));
        }
        for value in ["true", "1", "\"1\"", "\"True\"", "{}", "\"unknown\""] {
            assert_eq!(
                gallery(GALLERY.replace("false", value).as_bytes()),
                Some(Vec::new())
            );
        }
    }
}
