//! Browser cookie export parsing, domain/expiry filtering, and safety validation (op 782).
use crate::{
    put_int, put_text,
    wire::{flag, Reader},
};
use serde_json::Value;
use std::collections::{HashMap, HashSet};

fn is_safe_cookie_value(value: &str) -> bool {
    !value.is_empty()
        && value.encode_utf16().count() <= 4096
        && value.chars().all(|c| ('!'..='~').contains(&c) && c != ';')
}

fn json_primitive_string(value: &Value) -> Option<String> {
    match value {
        Value::String(s) => Some(s.clone()),
        Value::Number(n) => Some(n.to_string()),
        Value::Bool(b) => Some(if *b { "true" } else { "false" }.to_owned()),
        _ => None,
    }
}

#[derive(Default)]
struct OrderedCookies {
    entries: Vec<(String, String)>,
    positions: HashMap<String, usize>,
}

impl OrderedCookies {
    fn insert(&mut self, name: String, value: String) {
        if let Some(&pos) = self.positions.get(&name) {
            self.entries[pos].1 = value;
        } else {
            let pos = self.entries.len();
            self.positions.insert(name.clone(), pos);
            self.entries.push((name, value));
        }
    }
}

fn accepts_jar_cookie(
    domain: &str,
    name: &str,
    value: &str,
    expires: i64,
    now_sec: i64,
    allowed_names: &HashSet<&str>,
    allowed_hosts: &HashSet<&str>,
) -> bool {
    let normalized_domain = domain.strip_prefix('.').unwrap_or(domain).to_lowercase();
    allowed_hosts.contains(normalized_domain.as_str())
        && allowed_names.contains(name)
        && is_safe_cookie_value(value)
        && ((-1..=0).contains(&expires) || expires > now_sec)
}

fn encode_result(status: i32, entries: &[(String, String)]) -> Vec<u8> {
    let mut out = Vec::new();
    put_int(&mut out, status);
    if status == 0 {
        put_int(&mut out, entries.len() as i32);
        for (name, value) in entries {
            put_text(&mut out, name);
            put_text(&mut out, value);
        }
    }
    out
}

pub(super) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let raw = r.text()?;
    let from_file = flag(&mut r)?;
    let now_sec = r.long()?;
    let allowed_names: HashSet<&str> = r.strings()?.into_iter().collect();
    let allowed_hosts: HashSet<&str> = r.strings()?.into_iter().collect();
    r.finish()?;

    let text = raw.strip_prefix('\u{feff}').unwrap_or(raw).trim();
    let mut cookies = OrderedCookies::default();

    if text.starts_with('[') || text.starts_with('{') {
        let Ok(root) = serde_json::from_str::<Value>(text) else {
            return Some(encode_result(1, &[]));
        };
        let entries = match &root {
            Value::Object(map) => map.get("cookies"),
            other => Some(other),
        };
        let Some(Value::Array(arr)) = entries else {
            return Some(encode_result(2, &[]));
        };
        for item in arr {
            let Value::Object(entry) = item else {
                continue;
            };
            if let Some(path) = entry.get("path").and_then(json_primitive_string) {
                if path != "/" {
                    continue;
                }
            }
            let expiry_str = entry
                .get("expirationDate")
                .and_then(json_primitive_string)
                .or_else(|| entry.get("expires").and_then(json_primitive_string))
                .unwrap_or_else(|| "0".to_owned());
            let Ok(expiry_num) = expiry_str.parse::<f64>() else {
                continue;
            };
            if !expiry_num.is_finite() {
                continue;
            }
            let expires = expiry_num as i64;
            let (Some(domain), Some(name), Some(value)) = (
                entry.get("domain").and_then(json_primitive_string),
                entry.get("name").and_then(json_primitive_string),
                entry.get("value").and_then(json_primitive_string),
            ) else {
                continue;
            };
            if accepts_jar_cookie(
                &domain,
                &name,
                &value,
                expires,
                now_sec,
                &allowed_names,
                &allowed_hosts,
            ) {
                cookies.insert(name, value);
            }
        }
    } else if text.starts_with('#')
        || text
            .lines()
            .any(|line| line.bytes().filter(|&b| b == b'\t').count() >= 6)
    {
        for line in text.lines() {
            let stripped = line.strip_prefix("#HttpOnly_").unwrap_or(line);
            let fields: Vec<&str> = stripped.splitn(7, '\t').collect();
            if fields.len() != 7 || fields[0].starts_with('#') || fields[2] != "/" {
                continue;
            }
            let Ok(expires) = fields[4].parse::<i64>() else {
                continue;
            };
            if accepts_jar_cookie(
                fields[0],
                fields[5],
                fields[6],
                expires,
                now_sec,
                &allowed_names,
                &allowed_hosts,
            ) {
                cookies.insert(fields[5].to_owned(), fields[6].to_owned());
            }
        }
    } else if !from_file {
        let stripped = text.trim();
        let stripped = stripped.strip_prefix("Cookie:").unwrap_or(stripped);
        let stripped = stripped.strip_prefix("cookie:").unwrap_or(stripped).trim();
        for token in stripped.split([';', '\n', '\r']) {
            let trimmed = token.trim();
            if trimmed.is_empty() {
                continue;
            }
            let Some(eq_idx) = trimmed.find('=') else {
                continue;
            };
            if eq_idx == 0 {
                continue;
            }
            let name = trimmed[..eq_idx].trim();
            let value = trimmed[eq_idx + 1..].trim();
            if allowed_names.contains(name) && is_safe_cookie_value(value) {
                cookies.insert(name.to_owned(), value.to_owned());
            }
        }
    }

    Some(encode_result(0, &cookies.entries))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::security;

    fn run_import(
        raw: &str,
        from_file: bool,
        now: i64,
        names: &[&str],
        hosts: &[&str],
    ) -> (i32, Vec<(String, String)>) {
        let mut req = Vec::new();
        put_text(&mut req, raw);
        put_int(&mut req, i32::from(from_file));
        req.extend(now.to_be_bytes());
        put_int(&mut req, names.len() as i32);
        for &n in names {
            put_text(&mut req, n);
        }
        put_int(&mut req, hosts.len() as i32);
        for &h in hosts {
            put_text(&mut req, h);
        }
        let out = security::run(782, &mut req).unwrap();
        assert!(req.iter().all(|&b| b == 0), "input buffer must be zeroized");
        let mut r = Reader(&out);
        let status = r.int().unwrap();
        let entries = if status == 0 {
            let count = r.count().unwrap();
            (0..count)
                .map(|_| (r.text().unwrap().to_owned(), r.text().unwrap().to_owned()))
                .collect()
        } else {
            Vec::new()
        };
        r.finish().unwrap();
        (status, entries)
    }

    #[test]
    fn json_array_and_wrapped_object_filter_domain_path_expiry_and_safety() {
        let names = ["ipb_member_id", "ipb_pass_hash", "igneous"];
        let hosts = ["e-hentai.org", "exhentai.org"];
        let json = r#"[
            {"domain":".ExHentai.org","path":"/","name":"ipb_member_id","value":"42","expirationDate":2000.9},
            {"domain":"exhentai.org","path":"/","name":"ipb_pass_hash","value":"abc123def456","expires":"0"},
            {"domain":"exhentai.org","path":"/","name":"igneous","value":"bad;val","expirationDate":2000},
            {"domain":"exhentai.org","path":"/sub","name":"igneous","value":"ignored","expirationDate":2000},
            {"domain":"evil.org","path":"/","name":"igneous","value":"ignored","expirationDate":2000},
            {"domain":"exhentai.org","path":"/","name":"igneous","value":"expired","expirationDate":999},
            {"domain":"exhentai.org","path":"/","name":"igneous","value":"valid_session"}
        ]"#;
        assert_eq!(
            run_import(&format!("\u{feff}{json}"), true, 1000, &names, &hosts),
            (
                0,
                vec![
                    ("ipb_member_id".to_owned(), "42".to_owned()),
                    ("ipb_pass_hash".to_owned(), "abc123def456".to_owned()),
                    ("igneous".to_owned(), "valid_session".to_owned()),
                ]
            )
        );

        let wrapped = format!(r#"{{"cookies":{json}}}"#);
        assert_eq!(run_import(&wrapped, true, 1000, &names, &hosts).1.len(), 3);
        assert_eq!(
            run_import("{bad json", true, 1000, &names, &hosts),
            (1, vec![])
        );
        assert_eq!(
            run_import(r#"{"not":"array"}"#, true, 1000, &names, &hosts),
            (2, vec![])
        );
    }

    #[test]
    fn netscape_and_pasted_header_respect_from_file_and_httponly() {
        let names = ["ipb_member_id", "ipb_pass_hash"];
        let hosts = ["exhentai.org"];
        let netscape = "\
# Netscape HTTP Cookie File
#HttpOnly_.exhentai.org\tTRUE\t/\tTRUE\t0\tipb_member_id\t99
exhentai.org\tFALSE\t/\tTRUE\t500\tipb_pass_hash\texpired
exhentai.org\tFALSE\t/\tTRUE\t2000\tipb_pass_hash\tgoodhash
evil.org\tFALSE\t/\tTRUE\t2000\tipb_pass_hash\tevil
";
        assert_eq!(
            run_import(netscape, true, 1000, &names, &hosts),
            (
                0,
                vec![
                    ("ipb_member_id".to_owned(), "99".to_owned()),
                    ("ipb_pass_hash".to_owned(), "goodhash".to_owned()),
                ]
            )
        );

        let header = "Cookie: ipb_member_id=77; other=1; ipb_pass_hash=bad;ipb_pass_hash=safe";
        assert_eq!(
            run_import(header, false, 1000, &names, &hosts),
            (
                0,
                vec![
                    ("ipb_member_id".to_owned(), "77".to_owned()),
                    ("ipb_pass_hash".to_owned(), "safe".to_owned()),
                ]
            )
        );
        assert_eq!(run_import(header, true, 1000, &names, &hosts), (0, vec![]));
    }
}
