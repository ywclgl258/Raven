//! Release selection policy and WebDAV redirect safety decisions.
use super::flag;
use crate::{put_int, put_text, wire::Reader};
use ring::digest::{self, SHA256};
use std::cmp::Ordering;
use std::fs::{self, File};
use std::io::Read;
use std::path::Path;

const KNOWN_ABIS: [&str; 4] = ["arm64-v8a", "armeabi-v7a", "x86_64", "x86"];

// Raw bytes avoid a second Java byte array for the worker (up to 8 MiB).
pub(super) fn channel_digest(data: &[u8]) -> Option<Vec<u8>> {
    if data.is_empty() || data.len() > 8 << 20 {
        return None;
    }
    let mut out = Vec::new();
    put_text(
        &mut out,
        &super::stream_file::hex(digest::digest(&SHA256, data).as_ref()),
    );
    Some(out)
}

/// Check the actual bytes on disk. A staged APK is promoted only after Android's
/// package and certificate verification. A failed rename must leave the old file intact.
pub(super) fn apk(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let path = Path::new(r.text()?);
    let size = u64::try_from(r.long()?).ok()?;
    let expected = r.text()?;
    let publish = flag(&mut r)?;
    r.finish()?;
    let name = path.file_name()?.to_str()?;
    if !(1..=512 << 20).contains(&size)
        || expected.len() != 64
        || !expected
            .bytes()
            .all(|b| b.is_ascii_hexdigit() && !b.is_ascii_uppercase())
        || (publish && !(name.starts_with("download-") && name.ends_with(".apk")))
        || (!publish && name.strip_suffix(".apk") != Some(expected))
    {
        return None;
    }
    let status = match check_apk(path, size, expected, publish) {
        Ok(true) => 1_i32,
        Ok(false) => 0,
        Err(_) => -1,
    };
    Some(status.to_be_bytes().to_vec())
}

fn check_apk(path: &Path, size: u64, expected: &str, publish: bool) -> std::io::Result<bool> {
    let metadata = fs::symlink_metadata(path)?;
    if !metadata.is_file() || metadata.len() != size {
        return Ok(false);
    }
    let mut file = File::open(path)?.take(size + 1);
    let mut digest = digest::Context::new(&SHA256);
    let mut buffer = vec![0; 64 * 1024];
    loop {
        let n = file.read(&mut buffer)?;
        if n == 0 {
            break;
        }
        digest.update(&buffer[..n]);
    }
    if file.limit() != 1 || super::stream_file::hex(digest.finish().as_ref()) != expected {
        return Ok(false);
    }
    drop(file);
    if publish {
        fs::rename(path, path.with_file_name(format!("{expected}.apk")))?;
    }
    Ok(true)
}

pub fn update(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mode = r.int()?;
    match mode {
        0 => is_newer_tag(r),
        1 => choose_asset(r),
        2 => parse_semver_wire(r),
        3 => compare_semver_wire(r),
        _ => None,
    }
}

fn parse_semver_wire(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let raw = r.text()?;
    r.finish()?;
    let mut out = Vec::new();
    match parse_semver(raw) {
        None => put_int(&mut out, 0),
        Some(v) => {
            put_int(&mut out, 1);
            put_int(&mut out, v.numbers.len() as i32);
            for n in v.numbers {
                put_int(&mut out, n);
            }
            match v.prerelease {
                None => put_int(&mut out, 0),
                Some(pre) => {
                    put_int(&mut out, 1);
                    put_text(&mut out, &pre);
                }
            }
        }
    }
    Some(out)
}

fn compare_semver_wire(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let a = r.text()?;
    let b = r.text()?;
    r.finish()?;
    let mut out = Vec::new();
    match (parse_semver(a), parse_semver(b)) {
        (Some(va), Some(vb)) => {
            put_int(&mut out, 1);
            put_int(
                &mut out,
                match compare_versions(&va, &vb) {
                    Ordering::Less => -1,
                    Ordering::Equal => 0,
                    Ordering::Greater => 1,
                },
            );
        }
        _ => put_int(&mut out, 0),
    }
    Some(out)
}

fn is_newer_tag(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let remote = r.text()?;
    let current = r.text()?;
    r.finish()?;
    let newer = match (parse_semver(remote), parse_semver(current)) {
        (Some(remote), Some(current)) => compare_versions(&remote, &current) == Ordering::Greater,
        _ => false,
    };
    Some(i32::from(newer).to_be_bytes().to_vec())
}

struct ParsedVersion {
    numbers: Vec<i32>,
    prerelease: Option<String>,
}

fn parse_semver(raw: &str) -> Option<ParsedVersion> {
    let trimmed = raw.trim();
    let stripped = trimmed.strip_prefix('v').unwrap_or(trimmed);
    let stripped = stripped.strip_prefix('V').unwrap_or(stripped);
    let cleaned = stripped.split('+').next().unwrap_or("");
    if cleaned.is_empty() {
        return None;
    }
    let (numeric_part, prerelease) = match cleaned.split_once('-') {
        Some((numeric, prerelease)) => {
            let prerelease = prerelease.trim();
            (
                numeric,
                if prerelease.is_empty() {
                    None
                } else {
                    Some(prerelease.to_owned())
                },
            )
        }
        None => (cleaned, None),
    };
    let numbers = numeric_part
        .split('.')
        .map(|segment| segment.parse::<i32>().ok().filter(|number| *number >= 0))
        .collect::<Option<Vec<_>>>()?;
    Some(ParsedVersion {
        numbers,
        prerelease,
    })
}

fn compare_versions(a: &ParsedVersion, b: &ParsedVersion) -> Ordering {
    let len = a.numbers.len().max(b.numbers.len());
    for i in 0..len {
        let left = a.numbers.get(i).copied().unwrap_or(0);
        let right = b.numbers.get(i).copied().unwrap_or(0);
        let ordering = left.cmp(&right);
        if ordering != Ordering::Equal {
            return ordering;
        }
    }
    match (&a.prerelease, &b.prerelease) {
        (None, None) => Ordering::Equal,
        (Some(left), Some(right)) if left == right => Ordering::Equal,
        (None, Some(_)) => Ordering::Greater,
        (Some(_), None) => Ordering::Less,
        (Some(left), Some(right)) => compare_prerelease(left, right),
    }
}

fn compare_prerelease(a: &str, b: &str) -> Ordering {
    let parts_a: Vec<&str> = a
        .split(['.', '-', '_'])
        .filter(|part| !part.is_empty())
        .collect();
    let parts_b: Vec<&str> = b
        .split(['.', '-', '_'])
        .filter(|part| !part.is_empty())
        .collect();
    for i in 0..parts_a.len().max(parts_b.len()) {
        let Some(left) = parts_a.get(i) else {
            return Ordering::Less;
        };
        let Some(right) = parts_b.get(i) else {
            return Ordering::Greater;
        };
        let ordering = match (left.parse::<i32>().ok(), right.parse::<i32>().ok()) {
            (Some(left), Some(right)) => left.cmp(&right),
            _ => left.to_lowercase().cmp(&right.to_lowercase()),
        };
        if ordering != Ordering::Equal {
            return ordering;
        }
    }
    Ordering::Equal
}

fn is_compat_package(name: &str) -> bool {
    let lower = name.to_lowercase();
    lower.contains("-compat") || lower.contains("_compat")
}

fn best_abi_asset(
    assets: &[(i64, i64, String)],
    candidates: &[usize],
    supported_abis: &[&str],
) -> Option<usize> {
    if candidates.is_empty() {
        return None;
    }
    let normalized: Vec<String> = supported_abis
        .iter()
        .map(|abi| abi.trim().to_lowercase())
        .filter(|abi| !abi.is_empty())
        .collect();
    for abi in &normalized {
        if let Some(index) = candidates.iter().copied().find(|&index| {
            let lower = assets[index].2.to_lowercase();
            KNOWN_ABIS
                .iter()
                .copied()
                .find(|known| lower.contains(known))
                == Some(abi.as_str())
        }) {
            return Some(index);
        }
    }
    if let Some(index) = candidates
        .iter()
        .copied()
        .find(|&index| assets[index].2.to_lowercase().contains("universal"))
    {
        return Some(index);
    }
    if let Some(index) = candidates.iter().copied().find(|&index| {
        let lower = assets[index].2.to_lowercase();
        KNOWN_ABIS.iter().all(|known| !lower.contains(known))
    }) {
        return Some(index);
    }
    if normalized.is_empty() {
        candidates.first().copied()
    } else {
        None
    }
}

fn choose_asset(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let max_apk_bytes = r.long()?;
    let compatibility_mode = flag(&mut r)?;
    let supported_abis = r.strings()?;
    let count = r.count()?;
    let mut assets = Vec::new();
    for _ in 0..count {
        let id = r.long()?;
        let size = r.long()?;
        let name = r.text()?;
        assets.push((id, size, name.to_owned()));
    }
    r.finish()?;

    let candidates: Vec<usize> = assets
        .iter()
        .enumerate()
        .filter_map(|(index, (id, size, name))| {
            let lower = name.to_lowercase();
            (*id > 0
                && *size >= 1
                && *size <= max_apk_bytes
                && lower.ends_with(".apk")
                && !lower.contains("debug"))
            .then_some(index)
        })
        .collect();
    if candidates.is_empty() {
        return Some((-1_i32).to_be_bytes().to_vec());
    }
    let compatible: Vec<usize> = if compatibility_mode {
        candidates
            .iter()
            .copied()
            .filter(|&index| is_compat_package(&assets[index].2))
            .collect()
    } else {
        Vec::new()
    };
    let regular: Vec<usize> = candidates
        .iter()
        .copied()
        .filter(|&index| !is_compat_package(&assets[index].2))
        .collect();
    let selected = best_abi_asset(&assets, &compatible, &supported_abis)
        .or_else(|| best_abi_asset(&assets, &regular, &supported_abis))
        .map_or(-1, |index| index as i32);
    Some(selected.to_be_bytes().to_vec())
}

pub fn webdav_redirect(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let status_code = r.int()?;
    let method = r.text()?;
    let current_url = r.text()?;
    let has_location = flag(&mut r)?;
    let location = r.text()?;
    let origin_host = r.text()?;
    let origin_port = r.int()?;
    let has_conditional_header = flag(&mut r)?;
    let hops = r.int()?;
    let max_redirects = r.int()?;
    r.finish()?;

    let (action, next_url, error_message) = redirect_decision(
        status_code,
        method,
        current_url,
        has_location,
        location,
        origin_host,
        origin_port,
        has_conditional_header,
        hops,
        max_redirects,
    );
    let mut out = Vec::new();
    put_int(&mut out, action);
    put_text(&mut out, &next_url);
    put_text(&mut out, &error_message);
    Some(out)
}

#[allow(clippy::too_many_arguments)]
fn redirect_decision(
    status_code: i32,
    method: &str,
    current_url: &str,
    has_location: bool,
    location: &str,
    origin_host: &str,
    origin_port: i32,
    has_conditional_header: bool,
    hops: i32,
    max_redirects: i32,
) -> (i32, String, String) {
    if !matches!(status_code, 301 | 302 | 303 | 307 | 308) {
        return (0, String::new(), String::new());
    }
    if has_conditional_header {
        return (3, String::new(), String::new());
    }
    if !has_location || location.trim().is_empty() {
        return (
            5,
            String::new(),
            format!("WebDAV 返回了缺少 Location 的重定向 (HTTP {status_code})"),
        );
    }
    if hops >= max_redirects {
        return (
            5,
            String::new(),
            "WebDAV 重定向次数过多，已中止操作".to_owned(),
        );
    }
    let Ok(base) = reqwest::Url::parse(current_url) else {
        return (4, String::new(), String::new());
    };
    let Ok(next) = base.join(location) else {
        return (4, String::new(), String::new());
    };
    let same_origin = next.scheme() == "https"
        && next
            .host_str()
            .is_some_and(|host| host.eq_ignore_ascii_case(origin_host))
        && next.port_or_known_default().map(i32::from) == Some(origin_port);
    if !same_origin {
        return (4, String::new(), String::new());
    }
    let next_url = next.as_str().to_owned();
    if status_code == 307 || status_code == 308 {
        return (1, next_url, String::new());
    }
    if method != "GET" && method != "HEAD" {
        return (
            5,
            String::new(),
            format!(
                "WebDAV 以 HTTP {status_code} 重定向写入请求，无法在保留备份内容的前提下继续，已中止上传"
            ),
        );
    }
    (2, next_url, String::new())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn apk_publish_checks_disk_bytes_and_never_removes_the_previous_file_on_failure() {
        let root = std::env::temp_dir().join(format!("raven-apk-{}", std::process::id()));
        fs::create_dir(&root).unwrap();
        let temp = root.join("download-1.apk");
        let digest = super::super::run(651, b"abc").unwrap();
        let hash = Reader(&digest).text().unwrap();
        assert_eq!(
            hash,
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
        let target = root.join(format!("{hash}.apk"));
        let run = |path: &Path, publish: bool| {
            let mut request = Vec::new();
            put_text(&mut request, path.to_str().unwrap());
            request.extend(3_i64.to_be_bytes());
            put_text(&mut request, hash);
            put_int(&mut request, publish.into());
            super::super::run(652, &request).and_then(|out| Reader(&out).int())
        };
        fs::write(&target, b"old").unwrap();
        fs::write(&temp, b"bad").unwrap();
        assert_eq!(run(&temp, true), Some(0));
        assert_eq!(fs::read(&target).unwrap(), b"old");
        assert_eq!(run(&target, true), None);
        fs::write(&temp, b"abc").unwrap();
        assert_eq!(run(&temp, true), Some(1));
        assert_eq!(run(&target, false), Some(1));
        assert!(!temp.exists());
        fs::remove_file(target).unwrap();
        fs::remove_dir(root).unwrap();
    }

    fn newer(remote: &str, current: &str) -> bool {
        let mut data = Vec::new();
        put_int(&mut data, 0);
        put_text(&mut data, remote);
        put_text(&mut data, current);
        let output = update(Reader(&data)).unwrap();
        let mut r = Reader(&output);
        let flag = r.int().unwrap();
        r.finish().unwrap();
        flag == 1
    }

    fn choose(
        max_bytes: i64,
        compatibility_mode: bool,
        supported_abis: &[&str],
        assets: &[(i64, i64, &str)],
    ) -> i32 {
        let mut data = Vec::new();
        put_int(&mut data, 1);
        data.extend(max_bytes.to_be_bytes());
        put_int(&mut data, i32::from(compatibility_mode));
        put_int(&mut data, supported_abis.len() as i32);
        for abi in supported_abis {
            put_text(&mut data, abi);
        }
        put_int(&mut data, assets.len() as i32);
        for (id, size, name) in assets {
            data.extend(id.to_be_bytes());
            data.extend(size.to_be_bytes());
            put_text(&mut data, name);
        }
        let output = update(Reader(&data)).unwrap();
        let mut r = Reader(&output);
        let index = r.int().unwrap();
        r.finish().unwrap();
        index
    }

    #[allow(clippy::too_many_arguments)]
    fn redirect(
        status_code: i32,
        method: &str,
        current_url: &str,
        has_location: bool,
        location: &str,
        origin_host: &str,
        origin_port: i32,
        conditional: bool,
        hops: i32,
        max_redirects: i32,
    ) -> (i32, String, String) {
        let mut data = Vec::new();
        put_int(&mut data, status_code);
        put_text(&mut data, method);
        put_text(&mut data, current_url);
        put_int(&mut data, i32::from(has_location));
        put_text(&mut data, location);
        put_text(&mut data, origin_host);
        put_int(&mut data, origin_port);
        put_int(&mut data, i32::from(conditional));
        put_int(&mut data, hops);
        put_int(&mut data, max_redirects);
        let output = webdav_redirect(Reader(&data)).unwrap();
        let mut r = Reader(&output);
        let action = r.int().unwrap();
        let next_url = r.text().unwrap().to_owned();
        let error = r.text().unwrap().to_owned();
        r.finish().unwrap();
        (action, next_url, error)
    }

    #[test]
    fn semver_orders_numeric_and_prerelease_versions() {
        assert!(newer("v1.2.0", "1.1.15"));
        assert!(newer("1.2.0", "1.2.0-rc.1"));
        assert!(newer("1.2.0-rc.10", "1.2.0-rc.2"));
        assert!(newer("1.0.0", "1.0.0-beta.1"));
        assert!(newer("v1.0.0-rc.2", "1.0.0-rc.1"));
        assert!(newer("2.0", "1.9.9"));
        assert!(!newer("1.2", "1.2.0"));
        assert!(!newer("1.2.0", "1.2"));
        assert!(!newer("1.0.0-beta.1", "1.0.0"));
        assert!(!newer("not-a-version", "1.0.0"));
        assert!(!newer("1.0.0", "not-a-version"));
        assert!(!newer("1.0.0+build.5", "1.0.0"));
        assert!(newer("1.0.1+build.5", "1.0.0"));
    }

    #[test]
    fn asset_selection_filters_and_prioritizes_compat_and_abi() {
        let assets = [
            (1, 256, "checksums.txt"),
            (2, 5_000, "raven-1.2.0-debug.apk"),
            (3, 8_000, "raven-1.2.0-armeabi-v7a-release.apk"),
            (4, 9_000, "raven-1.2.0-arm64-v8a-release.apk"),
            (5, 12_000, "raven-1.2.0-universal-release.apk"),
            (6, 11_000, "raven-1.2.0-compat-2.0.0.apk"),
            (7, 0, "raven-zero.apk"),
            (0, 9_000, "raven-invalid-id.apk"),
            (8, 13_000, "raven-oversized.apk"),
        ];
        let max = 12_000;
        assert_eq!(
            choose(max, false, &["arm64-v8a", "armeabi-v7a"], &assets),
            3
        );
        assert_eq!(choose(max, false, &["x86_64"], &assets), 4);
        assert_eq!(choose(max, true, &["arm64-v8a"], &assets), 5);
        // A compat package that encodes a mismatched ABI falls back to the regular pool.
        let mismatched_compat = [
            (12, 11_000, "raven-x86_64-compat.apk"),
            (5, 12_000, "raven-1.2.0-universal-release.apk"),
        ];
        assert_eq!(choose(max, true, &["x86"], &mismatched_compat), 1);
        assert_eq!(choose(max, true, &["x86"], &mismatched_compat[..1]), -1);
        // No ABI match and no universal: only a name without any known ABI qualifies.
        let no_abi = [
            (10, 1_000, "raven-release.apk"),
            (11, 1_000, "raven-x86.apk"),
        ];
        assert_eq!(choose(max, false, &["arm64-v8a"], &no_abi), 0);
        // Empty ABI list still prefers universal before the first candidate.
        assert_eq!(choose(max, false, &[], &assets), 4);
        // Only mismatched ABI and no ABI-less asset -> none.
        assert_eq!(
            choose(max, false, &["x86"], &[(4, 9_000, "raven-arm64-v8a.apk")]),
            -1
        );
        // Oversized and debug entries never become candidates.
        assert_eq!(choose(max, false, &[], &assets[..2]), -1);
    }

    #[test]
    fn webdav_redirect_preserves_methods_and_rejects_unsafe_hops() {
        let url = "https://dav.example.com/vault/backup.rvnbk";
        let origin = "dav.example.com";
        let port = 443;

        assert_eq!(
            redirect(
                307,
                "PUT",
                url,
                true,
                "/dav-root/backup.rvnbk",
                origin,
                port,
                false,
                0,
                5
            ),
            (
                1,
                "https://dav.example.com/dav-root/backup.rvnbk".to_owned(),
                String::new()
            )
        );
        assert_eq!(
            redirect(308, "POST", url, true, "/next", origin, port, false, 0, 5),
            (1, "https://dav.example.com/next".to_owned(), String::new())
        );
        assert_eq!(
            redirect(301, "GET", url, true, "/next", origin, port, false, 0, 5),
            (2, "https://dav.example.com/next".to_owned(), String::new())
        );
        assert_eq!(
            redirect(
                302,
                "HEAD",
                url,
                true,
                "https://DAV.example.com:443/next",
                origin,
                port,
                false,
                0,
                5
            ),
            (2, "https://dav.example.com/next".to_owned(), String::new())
        );
        assert_eq!(
            redirect(303, "GET", url, true, "/next", origin, port, false, 0, 5),
            (2, "https://dav.example.com/next".to_owned(), String::new())
        );
        assert_eq!(
            redirect(302, "PUT", url, true, "/next", origin, port, false, 0, 5),
            (
                5,
                String::new(),
                "WebDAV 以 HTTP 302 重定向写入请求，无法在保留备份内容的前提下继续，已中止上传"
                    .to_owned()
            )
        );
        assert_eq!(
            redirect(307, "PUT", url, true, "/next", origin, port, true, 0, 5),
            (3, String::new(), String::new())
        );
        assert_eq!(
            redirect(
                307,
                "PUT",
                url,
                true,
                "https://evil.example/backup.rvnbk",
                origin,
                port,
                false,
                0,
                5
            ),
            (4, String::new(), String::new())
        );
        assert_eq!(
            redirect(
                307,
                "PUT",
                url,
                true,
                "http://dav.example.com/backup.rvnbk",
                origin,
                port,
                false,
                0,
                5
            ),
            (4, String::new(), String::new())
        );
        assert_eq!(
            redirect(
                307,
                "PUT",
                url,
                true,
                "https://dav.example.com:8443/backup.rvnbk",
                origin,
                port,
                false,
                0,
                5
            ),
            (4, String::new(), String::new())
        );
        assert_eq!(
            redirect(
                307,
                "PUT",
                url,
                true,
                "http://[bad",
                origin,
                port,
                false,
                0,
                5
            ),
            (4, String::new(), String::new())
        );
        assert_eq!(
            redirect(302, "GET", url, false, "", origin, port, false, 0, 5),
            (
                5,
                String::new(),
                "WebDAV 返回了缺少 Location 的重定向 (HTTP 302)".to_owned()
            )
        );
        assert_eq!(
            redirect(302, "GET", url, true, "   ", origin, port, false, 0, 5),
            (
                5,
                String::new(),
                "WebDAV 返回了缺少 Location 的重定向 (HTTP 302)".to_owned()
            )
        );
        assert_eq!(
            redirect(307, "PUT", url, true, "/next", origin, port, false, 5, 5),
            (
                5,
                String::new(),
                "WebDAV 重定向次数过多，已中止操作".to_owned()
            )
        );
        assert_eq!(
            redirect(200, "PUT", url, true, "/ignored", origin, port, false, 0, 5),
            (0, String::new(), String::new())
        );
    }

    #[test]
    fn webdav_redirect_compares_effective_ports_and_custom_ports() {
        let url = "https://dav.example.com:8443/vault/backup.rvnbk";
        assert_eq!(
            redirect(
                307,
                "PUT",
                url,
                true,
                "/next",
                "dav.example.com",
                8443,
                false,
                0,
                5
            ),
            (
                1,
                "https://dav.example.com:8443/next".to_owned(),
                String::new()
            )
        );
        assert_eq!(
            redirect(
                307,
                "PUT",
                url,
                true,
                "https://dav.example.com/next",
                "dav.example.com",
                8443,
                false,
                0,
                5
            ),
            (4, String::new(), String::new())
        );
        assert_eq!(
            redirect(
                307,
                "PUT",
                url,
                true,
                "https://dav.example.com:8443/next",
                "dav.example.com",
                443,
                false,
                0,
                5
            ),
            (4, String::new(), String::new())
        );
    }

    #[test]
    fn semver_wire_modes_parse_and_compare() {
        let mut parse_ok = Vec::new();
        put_int(&mut parse_ok, 2);
        put_text(&mut parse_ok, "v1.2.3-rc.1+build");
        let out = update(Reader(&parse_ok)).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(3));
        assert_eq!((r.int(), r.int(), r.int()), (Some(1), Some(2), Some(3)));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("rc.1"));
        assert!(r.finish().is_some());

        let mut parse_bad = Vec::new();
        put_int(&mut parse_bad, 2);
        put_text(&mut parse_bad, "not-a-version");
        assert_eq!(
            update(Reader(&parse_bad)),
            Some(0_i32.to_be_bytes().to_vec())
        );

        let mut cmp = Vec::new();
        put_int(&mut cmp, 3);
        put_text(&mut cmp, "1.2.3-alpha.1");
        put_text(&mut cmp, "1.2.3");
        let out = update(Reader(&cmp)).unwrap();
        let mut r = Reader(&out);
        assert_eq!((r.int(), r.int()), (Some(1), Some(-1)));
        assert!(r.finish().is_some());

        let mut cmp_bad = Vec::new();
        put_int(&mut cmp_bad, 3);
        put_text(&mut cmp_bad, "1.2");
        put_text(&mut cmp_bad, "bad");
        assert_eq!(update(Reader(&cmp_bad)), Some(0_i32.to_be_bytes().to_vec()));

        parse_ok.push(0);
        assert_eq!(update(Reader(&parse_ok)), None);
    }
}
