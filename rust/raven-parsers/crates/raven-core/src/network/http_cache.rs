//! Disk-backed HTTP cache frames and response cache policy. Only URLs, header
//! names/values and body bytes cross this boundary; no platform services.
use super::flag;
use crate::wire::Reader;
use crate::{put_int, put_text};
use regex::Regex;
use ring::digest::{digest, SHA256};
use std::collections::{HashMap, HashSet};
use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::LazyLock;
use std::time::UNIX_EPOCH;

const META_MAGIC: &[u8] = b"RVHC\x01";
const MAX_META_BYTES: u64 = 256 * 1024;
pub(super) const MAX_CACHE_BODY_BYTES: usize = 15 * 1024 * 1024;
static MAX_AGE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?i)\bmax-age\s*=\s*(\d+)").unwrap());

struct Meta {
    code: i32,
    protocol: String,
    sent_at_ms: i64,
    received_at_ms: i64,
    headers: Vec<(String, String)>,
}

fn result_flag(value: bool) -> Vec<u8> {
    let mut out = Vec::with_capacity(4);
    put_int(&mut out, i32::from(value));
    out
}

fn read_bytes<'a>(r: &mut Reader<'a>) -> Option<&'a [u8]> {
    let len = usize::try_from(r.int()?).ok()?;
    let (bytes, rest) = r.0.split_at_checked(len)?;
    r.0 = rest;
    Some(bytes)
}

fn read_headers<'a>(r: &mut Reader<'a>) -> Option<Vec<(&'a str, &'a str)>> {
    let count = r.count()?;
    let mut headers = Vec::with_capacity(count.min(1024));
    for _ in 0..count {
        headers.push((r.text()?, r.text()?));
    }
    Some(headers)
}

fn cache_control<S: AsRef<str>, T: AsRef<str>>(headers: &[(S, T)]) -> Option<&str> {
    headers
        .iter()
        .rev()
        .find(|(name, _)| name.as_ref().eq_ignore_ascii_case("cache-control"))
        .map(|(_, value)| value.as_ref())
}

fn response_max_age_seconds<S: AsRef<str>, T: AsRef<str>>(headers: &[(S, T)]) -> Option<i64> {
    let control = cache_control(headers)?;
    MAX_AGE
        .captures(control)?
        .get(1)?
        .as_str()
        .parse::<i64>()
        .ok()
}

fn is_cacheable<S: AsRef<str>, T: AsRef<str>>(
    method: &str,
    req_no_store: bool,
    code: i32,
    headers: &[(S, T)],
) -> bool {
    if method != "GET" || code != 200 || req_no_store {
        return false;
    }
    if let Some(control) = cache_control(headers) {
        let control = control.to_ascii_lowercase();
        if control.contains("no-store") || control.contains("private") {
            return false;
        }
    }
    let has_validator = headers.iter().any(|(name, _)| {
        let name = name.as_ref();
        name.eq_ignore_ascii_case("etag") || name.eq_ignore_ascii_case("last-modified")
    });
    has_validator || response_max_age_seconds(headers).is_some()
}

fn is_fresh<S: AsRef<str>, T: AsRef<str>>(
    now_ms: i64,
    received_at_ms: i64,
    req_no_cache: bool,
    req_max_age_sec: i32,
    headers: &[(S, T)],
) -> bool {
    if req_no_cache || req_max_age_sec == 0 {
        return false;
    }
    let Some(response_max_age) = response_max_age_seconds(headers) else {
        return false;
    };
    let age_ms = now_ms.saturating_sub(received_at_ms).max(0);
    let response_limit = response_max_age.saturating_mul(1000);
    let request_limit = if req_max_age_sec >= 0 {
        i64::from(req_max_age_sec).saturating_mul(1000)
    } else {
        i64::MAX
    };
    age_ms < response_limit.min(request_limit)
}

fn merge_revalidated<S: AsRef<str>, T: AsRef<str>>(
    cached: &[(S, T)],
    network: &[(S, T)],
) -> Vec<(String, String)> {
    let mut merged = Vec::with_capacity(cached.len() + network.len());
    let mut replaced = HashSet::new();
    for (name, value) in network {
        let lower = name.as_ref().to_ascii_lowercase();
        if lower != "content-length" {
            merged.push((name.as_ref().to_owned(), value.as_ref().to_owned()));
            replaced.insert(lower);
        }
    }
    for (name, value) in cached {
        let lower = name.as_ref().to_ascii_lowercase();
        if !replaced.contains(&lower) {
            merged.push((name.as_ref().to_owned(), value.as_ref().to_owned()));
        }
    }
    merged
}

fn key_of(url: &str) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut key = String::with_capacity(64);
    for &byte in digest(&SHA256, url.as_bytes()).as_ref() {
        key.push(char::from(HEX[usize::from(byte >> 4)]));
        key.push(char::from(HEX[usize::from(byte & 0x0f)]));
    }
    key
}

fn encode_meta(
    code: i32,
    protocol: &str,
    sent_at_ms: i64,
    received_at_ms: i64,
    headers: &[(&str, &str)],
) -> Vec<u8> {
    let mut out = Vec::with_capacity(64 + headers.len() * 32);
    out.extend_from_slice(META_MAGIC);
    put_int(&mut out, code);
    put_text(&mut out, protocol);
    out.extend_from_slice(&sent_at_ms.to_be_bytes());
    out.extend_from_slice(&received_at_ms.to_be_bytes());
    put_int(&mut out, headers.len() as i32);
    for (name, value) in headers {
        put_text(&mut out, name);
        put_text(&mut out, value);
    }
    out
}

fn decode_meta(bytes: &[u8]) -> Option<Meta> {
    let mut r = Reader(bytes);
    if !r.0.starts_with(META_MAGIC) {
        return None;
    }
    r.0 = &r.0[META_MAGIC.len()..];
    let code = r.int()?;
    let protocol = r.text()?.to_owned();
    let sent_at_ms = r.long()?;
    let received_at_ms = r.long()?;
    let count = r.count()?;
    let mut headers = Vec::with_capacity(count.min(1024));
    for _ in 0..count {
        let name = r.text()?.to_owned();
        let value = r.text()?.to_owned();
        headers.push((name, value));
    }
    r.finish()?;
    Some(Meta {
        code,
        protocol,
        sent_at_ms,
        received_at_ms,
        headers,
    })
}

fn remove_cache_files(meta: &Path, body: &Path) {
    let _ = fs::remove_file(meta);
    let _ = fs::remove_file(body);
}

fn replace_file(tmp: &Path, dst: &Path) -> io::Result<()> {
    match fs::rename(tmp, dst) {
        Ok(()) => Ok(()),
        Err(error) => {
            #[cfg(windows)]
            {
                if dst.exists() {
                    fs::remove_file(dst)?;
                    return fs::rename(tmp, dst);
                }
            }
            Err(error)
        }
    }
}

fn write_pair(
    body_tmp: &Path,
    body: &[u8],
    meta_tmp: &Path,
    meta: &[u8],
    body_path: &Path,
    meta_path: &Path,
) -> io::Result<()> {
    fs::write(body_tmp, body)?;
    fs::write(meta_tmp, meta)?;
    replace_file(body_tmp, body_path)?;
    replace_file(meta_tmp, meta_path)?;
    Ok(())
}

fn trim_dir(dir: &Path, max_size_bytes: i64) -> io::Result<()> {
    let max = max_size_bytes.max(0) as u64;
    let mut files: Vec<(PathBuf, u64, u128)> = Vec::new();
    let mut total = 0u64;
    for entry in fs::read_dir(dir)? {
        let entry = entry?;
        let path = entry.path();
        let Ok(metadata) = fs::metadata(&path) else {
            continue;
        };
        if !metadata.is_file() {
            continue;
        }
        let len = metadata.len();
        let modified = metadata
            .modified()
            .ok()
            .and_then(|time| time.duration_since(UNIX_EPOCH).ok())
            .map_or(0, |duration| duration.as_nanos());
        total = total.saturating_add(len);
        files.push((path, len, modified));
    }
    if total <= max {
        return Ok(());
    }
    let mut groups: HashMap<String, (u128, Vec<(PathBuf, u64)>)> = HashMap::new();
    for (path, len, modified) in files {
        let name = path
            .file_name()
            .and_then(|name| name.to_str())
            .unwrap_or("");
        let stem = name
            .split_once('.')
            .map_or(name, |(stem, _)| stem)
            .to_owned();
        let group = groups.entry(stem).or_insert((0, Vec::new()));
        group.0 = group.0.max(modified);
        group.1.push((path, len));
    }
    let mut ordered: Vec<(u128, Vec<(PathBuf, u64)>)> = groups.into_values().collect();
    ordered.sort_by_key(|(modified, _)| *modified);
    for (_, group) in ordered {
        if total <= max {
            break;
        }
        for (path, len) in group {
            if fs::remove_file(&path).is_ok() {
                total = total.saturating_sub(len);
            }
        }
    }
    Ok(())
}

fn get(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let dir = r.text()?;
    let url = r.text()?;
    r.finish()?;
    let dir = Path::new(dir);
    let key = key_of(url);
    let meta_path = dir.join(format!("{key}.meta"));
    let body_path = dir.join(format!("{key}.body"));
    let Ok(meta_info) = fs::metadata(&meta_path) else {
        return Some(result_flag(false));
    };
    let Ok(body_info) = fs::metadata(&body_path) else {
        return Some(result_flag(false));
    };
    if !meta_info.is_file() || !body_info.is_file() {
        return Some(result_flag(false));
    }
    if body_info.len() > MAX_CACHE_BODY_BYTES as u64 || meta_info.len() > MAX_META_BYTES {
        remove_cache_files(&meta_path, &body_path);
        return Some(result_flag(false));
    }
    let Ok(meta_bytes) = fs::read(&meta_path) else {
        remove_cache_files(&meta_path, &body_path);
        return Some(result_flag(false));
    };
    let Some(meta) = decode_meta(&meta_bytes) else {
        remove_cache_files(&meta_path, &body_path);
        return Some(result_flag(false));
    };
    let Ok(body) = fs::read(&body_path) else {
        remove_cache_files(&meta_path, &body_path);
        return Some(result_flag(false));
    };
    if body.len() > MAX_CACHE_BODY_BYTES {
        remove_cache_files(&meta_path, &body_path);
        return Some(result_flag(false));
    }
    let mut out = Vec::with_capacity(body.len() + meta_bytes.len() + 32);
    put_int(&mut out, 1);
    put_int(&mut out, meta.code);
    put_text(&mut out, &meta.protocol);
    out.extend_from_slice(&meta.sent_at_ms.to_be_bytes());
    out.extend_from_slice(&meta.received_at_ms.to_be_bytes());
    put_int(&mut out, i32::try_from(meta.headers.len()).ok()?);
    for (name, value) in &meta.headers {
        put_text(&mut out, name);
        put_text(&mut out, value);
    }
    put_int(&mut out, i32::try_from(body.len()).ok()?);
    out.extend_from_slice(&body);
    Some(out)
}

fn put(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let dir = r.text()?;
    let max_size_bytes = r.long()?;
    let method = r.text()?;
    let req_no_store = flag(&mut r)?;
    let url = r.text()?;
    let code = r.int()?;
    let protocol = r.text()?;
    let sent_at_ms = r.long()?;
    let received_at_ms = r.long()?;
    let header_count = r.count()?;
    let mut headers: Vec<(&str, &str)> = Vec::with_capacity(header_count.min(1024));
    for _ in 0..header_count {
        headers.push((r.text()?, r.text()?));
    }
    let body = read_bytes(&mut r)?;
    r.finish()?;
    if !is_cacheable(method, req_no_store, code, &headers) {
        return Some(result_flag(false));
    }
    if max_size_bytes < 0 || body.len() > MAX_CACHE_BODY_BYTES {
        return Some(result_flag(false));
    }
    let Ok(body_len) = i64::try_from(body.len()) else {
        return Some(result_flag(false));
    };
    if body_len > max_size_bytes / 2 {
        return Some(result_flag(false));
    }
    let dir_path = Path::new(dir);
    if fs::create_dir_all(dir_path).is_err() {
        return Some(result_flag(false));
    }
    let key = key_of(url);
    let meta_path = dir_path.join(format!("{key}.meta"));
    let body_path = dir_path.join(format!("{key}.body"));
    let meta_tmp = dir_path.join(format!("{key}.meta.tmp"));
    let body_tmp = dir_path.join(format!("{key}.body.tmp"));
    let meta = encode_meta(code, protocol, sent_at_ms, received_at_ms, &headers);
    if write_pair(&body_tmp, body, &meta_tmp, &meta, &body_path, &meta_path).is_err() {
        let _ = fs::remove_file(&body_tmp);
        let _ = fs::remove_file(&meta_tmp);
        return Some(result_flag(false));
    }
    if trim_dir(dir_path, max_size_bytes).is_err() {
        return Some(result_flag(false));
    }
    Some(result_flag(true))
}

fn evict_all(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let dir = r.text()?;
    r.finish()?;
    if let Ok(entries) = fs::read_dir(dir) {
        for entry in entries.flatten() {
            if entry.file_type().is_ok_and(|kind| kind.is_file()) {
                let _ = fs::remove_file(entry.path());
            }
        }
    }
    Some(result_flag(true))
}

fn read_freshness(r: &mut Reader<'_>) -> Option<bool> {
    let now_ms = r.long()?;
    let received_at_ms = r.long()?;
    let req_no_cache = flag(r)?;
    let req_max_age_sec = r.int()?;
    let headers = read_headers(r)?;
    Some(is_fresh(
        now_ms,
        received_at_ms,
        req_no_cache,
        req_max_age_sec,
        &headers,
    ))
}

fn policy_and_merge(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mode = r.int()?;
    match mode {
        0 => {
            let method = r.text()?;
            let req_no_store = flag(&mut r)?;
            let code = r.int()?;
            let headers = read_headers(&mut r)?;
            r.finish()?;
            Some(result_flag(is_cacheable(
                method,
                req_no_store,
                code,
                &headers,
            )))
        }
        1 => {
            let fresh = read_freshness(&mut r)?;
            r.finish()?;
            Some(result_flag(fresh))
        }
        2 => {
            let cached = read_headers(&mut r)?;
            let network = read_headers(&mut r)?;
            r.finish()?;
            let merged = merge_revalidated(&cached, &network);
            let mut out = Vec::new();
            put_int(&mut out, i32::try_from(merged.len()).ok()?);
            for (name, value) in &merged {
                put_text(&mut out, name);
                put_text(&mut out, value);
            }
            Some(out)
        }
        3 => {
            let only_cached = flag(&mut r)?;
            let present = flag(&mut r)?;
            let fresh = present && read_freshness(&mut r)?;
            r.finish()?;
            let action = match (fresh, only_cached, present) {
                (true, _, _) => "FRESH",
                (_, true, true) => "STALE",
                (_, true, false) => "MISS",
                _ => "NETWORK",
            };
            let mut out = Vec::new();
            put_text(&mut out, action);
            Some(out)
        }
        _ => None,
    }
}

pub(super) fn run(kind: i32, data: &[u8]) -> Option<Vec<u8>> {
    match kind {
        620 => get(Reader(data)),
        621 => put(Reader(data)),
        622 => evict_all(Reader(data)),
        623 => policy_and_merge(Reader(data)),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicU64, Ordering};
    use std::time::{Duration, SystemTime};

    static NEXT_DIR: AtomicU64 = AtomicU64::new(1);

    fn temp_dir(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "raven-http-cache-{name}-{}-{}",
            std::process::id(),
            NEXT_DIR.fetch_add(1, Ordering::Relaxed)
        ));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn write_headers(packet: &mut Vec<u8>, headers: &[(&str, &str)]) {
        put_int(packet, headers.len() as i32);
        for (name, value) in headers {
            put_text(packet, name);
            put_text(packet, value);
        }
    }

    struct PutRequest<'a> {
        max_size_bytes: i64,
        method: &'a str,
        req_no_store: bool,
        url: &'a str,
        code: i32,
        protocol: &'a str,
        sent_at_ms: i64,
        received_at_ms: i64,
        headers: &'a [(&'a str, &'a str)],
        body: &'a [u8],
    }

    fn base_put<'a>(
        url: &'a str,
        headers: &'a [(&'a str, &'a str)],
        body: &'a [u8],
    ) -> PutRequest<'a> {
        PutRequest {
            max_size_bytes: 1 << 20,
            method: "GET",
            req_no_store: false,
            url,
            code: 200,
            protocol: "h1",
            sent_at_ms: 10,
            received_at_ms: 20,
            headers,
            body,
        }
    }

    fn put_packet(dir: &Path, request: &PutRequest<'_>) -> Vec<u8> {
        let mut packet = Vec::new();
        put_text(&mut packet, dir.to_str().unwrap());
        packet.extend_from_slice(&request.max_size_bytes.to_be_bytes());
        put_text(&mut packet, request.method);
        put_int(&mut packet, i32::from(request.req_no_store));
        put_text(&mut packet, request.url);
        put_int(&mut packet, request.code);
        put_text(&mut packet, request.protocol);
        packet.extend_from_slice(&request.sent_at_ms.to_be_bytes());
        packet.extend_from_slice(&request.received_at_ms.to_be_bytes());
        write_headers(&mut packet, request.headers);
        put_int(&mut packet, request.body.len() as i32);
        packet.extend_from_slice(request.body);
        packet
    }

    fn get_call(dir: &Path, url: &str) -> Option<Vec<u8>> {
        let mut packet = Vec::new();
        put_text(&mut packet, dir.to_str().unwrap());
        put_text(&mut packet, url);
        run(620, &packet)
    }

    struct Hit {
        code: i32,
        protocol: String,
        sent_at_ms: i64,
        received_at_ms: i64,
        headers: Vec<(String, String)>,
        body: Vec<u8>,
    }

    fn decode_hit(output: &[u8]) -> Option<Hit> {
        let mut r = Reader(output);
        if r.int()? != 1 {
            return None;
        }
        let code = r.int()?;
        let protocol = r.text()?.to_owned();
        let sent_at_ms = r.long()?;
        let received_at_ms = r.long()?;
        let count = r.count()?;
        let mut headers = Vec::new();
        for _ in 0..count {
            headers.push((r.text()?.to_owned(), r.text()?.to_owned()));
        }
        let body = read_bytes(&mut r)?.to_vec();
        r.finish()?;
        Some(Hit {
            code,
            protocol,
            sent_at_ms,
            received_at_ms,
            headers,
            body,
        })
    }

    fn set_mtime(path: &Path, time: SystemTime) {
        let file = fs::File::options().write(true).open(path).unwrap();
        file.set_modified(time).unwrap();
    }

    fn set_key_mtime(dir: &Path, url: &str, time: SystemTime) {
        let key = key_of(url);
        set_mtime(&dir.join(format!("{key}.meta")), time);
        set_mtime(&dir.join(format!("{key}.body")), time);
    }

    fn fresh_call(
        now_ms: i64,
        received_at_ms: i64,
        req_no_cache: bool,
        req_max_age_sec: i32,
        headers: &[(&str, &str)],
    ) -> bool {
        let mut packet = Vec::new();
        put_int(&mut packet, 1);
        packet.extend_from_slice(&now_ms.to_be_bytes());
        packet.extend_from_slice(&received_at_ms.to_be_bytes());
        put_int(&mut packet, i32::from(req_no_cache));
        put_int(&mut packet, req_max_age_sec);
        write_headers(&mut packet, headers);
        let out = run(623, &packet).unwrap();
        Reader(&out).int().unwrap() == 1
    }

    fn merge_call(cached: &[(&str, &str)], network: &[(&str, &str)]) -> Vec<(String, String)> {
        let mut packet = Vec::new();
        put_int(&mut packet, 2);
        write_headers(&mut packet, cached);
        write_headers(&mut packet, network);
        let out = run(623, &packet).unwrap();
        let mut r = Reader(&out);
        let count = r.count().unwrap();
        let mut headers = Vec::new();
        for _ in 0..count {
            headers.push((r.text().unwrap().to_owned(), r.text().unwrap().to_owned()));
        }
        r.finish().unwrap();
        headers
    }

    #[test]
    fn put_and_get_roundtrip() {
        let dir = temp_dir("roundtrip");
        let headers = [("ETag", "\"v1\""), ("Cache-Control", "max-age=60")];
        let body = b"hello body";
        let request = base_put("https://example.com/a", &headers, body);
        assert_eq!(
            run(621, &put_packet(&dir, &request)),
            Some(result_flag(true))
        );

        let hit = decode_hit(&get_call(&dir, "https://example.com/a").unwrap()).unwrap();
        assert_eq!(hit.code, 200);
        assert_eq!(hit.protocol, "h1");
        assert_eq!(hit.sent_at_ms, 10);
        assert_eq!(hit.received_at_ms, 20);
        assert_eq!(
            hit.headers,
            vec![
                ("ETag".to_owned(), "\"v1\"".to_owned()),
                ("Cache-Control".to_owned(), "max-age=60".to_owned()),
            ]
        );
        assert_eq!(hit.body, body);
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn overwrite_same_key_replaces_body_and_meta() {
        let dir = temp_dir("overwrite");
        let headers = [("ETag", "\"v1\"")];
        let first = base_put("https://example.com/a", &headers, b"first");
        assert_eq!(run(621, &put_packet(&dir, &first)), Some(result_flag(true)));
        let second_headers = [("ETag", "\"v2\"")];
        let mut second = base_put("https://example.com/a", &second_headers, b"second");
        second.sent_at_ms = 30;
        second.received_at_ms = 40;
        assert_eq!(
            run(621, &put_packet(&dir, &second)),
            Some(result_flag(true))
        );

        let hit = decode_hit(&get_call(&dir, "https://example.com/a").unwrap()).unwrap();
        assert_eq!(hit.body, b"second");
        assert_eq!(hit.headers, vec![("ETag".to_owned(), "\"v2\"".to_owned())]);
        assert_eq!(hit.sent_at_ms, 30);
        assert_eq!(hit.received_at_ms, 40);
        assert_eq!(fs::read_dir(&dir).unwrap().count(), 2);
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn corrupt_meta_is_removed_and_reported_as_miss() {
        let dir = temp_dir("corrupt");
        let headers = [("ETag", "\"v1\"")];
        let request = base_put("https://example.com/a", &headers, b"body");
        assert_eq!(
            run(621, &put_packet(&dir, &request)),
            Some(result_flag(true))
        );
        let key = key_of("https://example.com/a");
        let meta = dir.join(format!("{key}.meta"));
        let body = dir.join(format!("{key}.body"));
        fs::write(&meta, b"not a rust meta frame").unwrap();

        assert_eq!(
            get_call(&dir, "https://example.com/a"),
            Some(result_flag(false))
        );
        assert!(!meta.exists());
        assert!(!body.exists());
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn oversized_body_is_deleted_and_reported_as_miss() {
        let dir = temp_dir("oversized-body");
        let headers = [("ETag", "\"v1\"")];
        let request = base_put("https://example.com/a", &headers, b"body");
        assert_eq!(
            run(621, &put_packet(&dir, &request)),
            Some(result_flag(true))
        );
        let key = key_of("https://example.com/a");
        let meta = dir.join(format!("{key}.meta"));
        let body = dir.join(format!("{key}.body"));
        fs::File::options()
            .write(true)
            .open(&body)
            .unwrap()
            .set_len(MAX_CACHE_BODY_BYTES as u64 + 1)
            .unwrap();

        assert_eq!(
            get_call(&dir, "https://example.com/a"),
            Some(result_flag(false))
        );
        assert!(!meta.exists());
        assert!(!body.exists());
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn body_over_half_budget_or_global_cap_is_skipped() {
        let dir = temp_dir("oversized-skip");
        let headers = [("ETag", "\"v1\"")];
        let body = b"123456";
        let mut request = base_put("https://example.com/a", &headers, body);
        request.max_size_bytes = 10;
        assert_eq!(
            run(621, &put_packet(&dir, &request)),
            Some(result_flag(false))
        );
        assert_eq!(fs::read_dir(&dir).unwrap().count(), 0);

        let huge = vec![0u8; MAX_CACHE_BODY_BYTES + 1];
        let mut request = base_put("https://example.com/b", &headers, &huge);
        request.max_size_bytes = i64::MAX;
        assert_eq!(
            run(621, &put_packet(&dir, &request)),
            Some(result_flag(false))
        );
        assert_eq!(fs::read_dir(&dir).unwrap().count(), 0);
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn cacheability_rejects_uncacheable_responses() {
        let dir = temp_dir("cacheability");
        let valid = [("ETag", "\"v1\"")];

        let mut no_store = base_put("https://example.com/1", &valid, b"x");
        no_store.req_no_store = true;
        assert_eq!(
            run(621, &put_packet(&dir, &no_store)),
            Some(result_flag(false))
        );

        let private_headers = [("ETag", "\"v1\""), ("Cache-Control", "private, max-age=60")];
        let private = base_put("https://example.com/2", &private_headers, b"x");
        assert_eq!(
            run(621, &put_packet(&dir, &private)),
            Some(result_flag(false))
        );

        let no_store_headers = [("ETag", "\"v1\""), ("Cache-Control", "no-store")];
        let response_no_store = base_put("https://example.com/3", &no_store_headers, b"x");
        assert_eq!(
            run(621, &put_packet(&dir, &response_no_store)),
            Some(result_flag(false))
        );

        let mut not_ok = base_put("https://example.com/4", &valid, b"x");
        not_ok.code = 404;
        assert_eq!(
            run(621, &put_packet(&dir, &not_ok)),
            Some(result_flag(false))
        );

        let mut post = base_put("https://example.com/5", &valid, b"x");
        post.method = "POST";
        assert_eq!(run(621, &put_packet(&dir, &post)), Some(result_flag(false)));

        let no_validator = base_put("https://example.com/6", &[], b"x");
        assert_eq!(
            run(621, &put_packet(&dir, &no_validator)),
            Some(result_flag(false))
        );

        let last_modified = [("Last-Modified", "Wed, 21 Oct 2015 07:28:00 GMT")];
        let lm = base_put("https://example.com/7", &last_modified, b"x");
        assert_eq!(run(621, &put_packet(&dir, &lm)), Some(result_flag(true)));

        let max_age_only = [("Cache-Control", "public, max-age=60")];
        let fresh = base_put("https://example.com/8", &max_age_only, b"x");
        assert_eq!(run(621, &put_packet(&dir, &fresh)), Some(result_flag(true)));
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn trim_deletes_oldest_group_by_mtime() {
        let dir = temp_dir("trim");
        let headers = [("ETag", "v")];
        let body = b"0123456789";
        let mut request = base_put("https://example.com/a", &headers, body);
        request.max_size_bytes = 130;

        assert_eq!(
            run(621, &put_packet(&dir, &request)),
            Some(result_flag(true))
        );
        let now = SystemTime::now();
        set_key_mtime(
            &dir,
            "https://example.com/a",
            now - Duration::from_secs(100),
        );

        request.url = "https://example.com/b";
        assert_eq!(
            run(621, &put_packet(&dir, &request)),
            Some(result_flag(true))
        );
        set_key_mtime(
            &dir,
            "https://example.com/b",
            now - Duration::from_secs(300),
        );

        request.url = "https://example.com/c";
        assert_eq!(
            run(621, &put_packet(&dir, &request)),
            Some(result_flag(true))
        );

        assert!(decode_hit(&get_call(&dir, "https://example.com/a").unwrap()).is_some());
        assert_eq!(
            get_call(&dir, "https://example.com/b"),
            Some(result_flag(false))
        );
        assert!(decode_hit(&get_call(&dir, "https://example.com/c").unwrap()).is_some());
        assert_eq!(fs::read_dir(&dir).unwrap().count(), 4);
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn evict_all_removes_every_regular_file() {
        let dir = temp_dir("evict-all");
        let headers = [("ETag", "v")];
        for url in ["https://example.com/a", "https://example.com/b"] {
            let request = base_put(url, &headers, b"body");
            assert_eq!(
                run(621, &put_packet(&dir, &request)),
                Some(result_flag(true))
            );
        }
        assert_eq!(fs::read_dir(&dir).unwrap().count(), 4);

        let mut packet = Vec::new();
        put_text(&mut packet, dir.to_str().unwrap());
        assert_eq!(run(622, &packet), Some(result_flag(true)));
        assert_eq!(fs::read_dir(&dir).unwrap().count(), 0);
        assert_eq!(
            get_call(&dir, "https://example.com/a"),
            Some(result_flag(false))
        );

        let missing = dir.join("missing");
        let mut packet = Vec::new();
        put_text(&mut packet, missing.to_str().unwrap());
        assert_eq!(run(622, &packet), Some(result_flag(true)));
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn is_fresh_handles_limits_and_overflow() {
        let fresh_headers = [("Cache-Control", "max-age=60")];
        assert!(fresh_call(1_000, 1_000, false, -1, &fresh_headers));
        assert!(fresh_call(60_999, 1_000, false, -1, &fresh_headers));
        assert!(!fresh_call(61_000, 1_000, false, -1, &fresh_headers));
        assert!(!fresh_call(1_000, 1_000, true, -1, &fresh_headers));
        assert!(!fresh_call(1_000, 1_000, false, 0, &fresh_headers));
        assert!(!fresh_call(6_000, 1_000, false, 5, &fresh_headers));
        assert!(fresh_call(5_999, 1_000, false, 5, &fresh_headers));
        assert!(!fresh_call(1_000, 1_000, false, -1, &[("ETag", "v")]));

        let mixed_case = [("Cache-Control", "Max-Age = 60")];
        assert!(fresh_call(2_000, 1_000, false, -1, &mixed_case));

        let huge = [("Cache-Control", "max-age=9223372036854775807")];
        assert!(fresh_call(1_000, 1_000, false, -1, &huge));
        assert!(!fresh_call(i64::MAX, i64::MIN, false, -1, &huge));
    }

    #[test]
    fn cache_only_reads_never_dispatch_and_normal_stale_reads_revalidate() {
        for (only, age, expected) in [
            (0, None, "NETWORK"),
            (1, None, "MISS"),
            (0, Some(500_i64), "FRESH"),
            (1, Some(500), "FRESH"),
            (0, Some(2000), "NETWORK"),
            (1, Some(2000), "STALE"),
        ] {
            let mut packet = Vec::new();
            put_int(&mut packet, 3);
            put_int(&mut packet, only);
            put_int(&mut packet, i32::from(age.is_some()));
            if let Some(age) = age {
                packet.extend((1000 + age).to_be_bytes());
                packet.extend(1000_i64.to_be_bytes());
                put_int(&mut packet, 0);
                put_int(&mut packet, -1);
                write_headers(&mut packet, &[("Cache-Control", "max-age=1")]);
            }
            let mut reply = Vec::new();
            put_text(&mut reply, expected);
            assert_eq!(run(623, &packet), Some(reply));
            packet.pop();
            assert_eq!(run(623, &packet), None);
        }
    }

    #[test]
    fn merge_revalidated_overrides_and_keeps_old_headers() {
        let merged = merge_call(
            &[
                ("Content-Length", "10"),
                ("ETag", "\"old\""),
                ("X-Keep", "yes"),
            ],
            &[("content-length", "0"), ("ETag", "\"new\""), ("X-New", "1")],
        );
        assert_eq!(
            merged,
            vec![
                ("ETag".to_owned(), "\"new\"".to_owned()),
                ("X-New".to_owned(), "1".to_owned()),
                ("Content-Length".to_owned(), "10".to_owned()),
                ("X-Keep".to_owned(), "yes".to_owned()),
            ]
        );
    }
}
