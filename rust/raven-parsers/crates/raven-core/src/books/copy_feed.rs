//! Shared public CopyManga and HotManga catalog routes. Origins and access
//! headers are chosen and checked by the site transport after planning.
use super::*;
use serde_json::Value;
use std::collections::HashSet;

/// Public configuration probes are isolated from accounts. These host names are
/// discovery candidates only. The caller retains the credential allowlist.
pub(super) fn configuration(input: &[u8]) -> Option<Vec<u8>> {
    // An unusable probe has an empty version and no hosts. A missing frame
    // would signal legacy execution to the host.
    let root: Value = serde_json::from_slice(input).unwrap_or_default();
    let mut out = Vec::new();
    // As with safeInt("code"), only an explicit integer status overrides 200.
    let status = catalog::primitive(&root["code"])
        .parse::<i32>()
        .unwrap_or(200);
    if status != 200 {
        put_text(&mut out, "");
        return Some(out);
    }
    let result = &root["results"];
    let android = catalog::primitive(&result["android"]["version"]);
    let generic = catalog::primitive(&result["version"]);
    put_text(
        &mut out,
        if android.is_empty() {
            &generic
        } else {
            &android
        },
    );
    let mut seen = HashSet::new();
    if let Some(routes) = result["api"].as_array() {
        for group in routes.iter().filter_map(Value::as_array) {
            for raw in group.iter().filter_map(Value::as_str) {
                let host = raw.trim().to_lowercase();
                if !host.is_empty() && seen.insert(host.clone()) {
                    put_text(&mut out, &host);
                }
            }
        }
    }
    Some(out)
}

#[test]
fn config_misses_have_an_empty_frame_and_optional_codes_preserve_results() {
    for input in [
        "{not-json",
        "{}",
        r#"{"results":null}"#,
        r#"{"results":[]}"#,
    ] {
        assert_eq!(super::run(333, input.as_bytes()), Some(vec![0; 4]));
    }
    for code in ["null", r#""unknown""#, "200"] {
        let input = format!(r#"{{"code":{code},"results":{{"version":"3.3"}}}}"#);
        let bytes = super::run(333, input.as_bytes()).unwrap();
        let mut reader = Reader(&bytes);
        assert_eq!(reader.text(), Some("3.3"));
        reader.finish().unwrap();
    }
}

#[test]
fn config_prefers_android_and_deduplicates_nested_routes() {
    let input = br#"{"code":"200","results":{"android":{"version":"3.2"},"version":"3.0","api":[[" A.EXAMPLE ","b.example"],{},[null,"a.example"]]}}"#;
    let bytes = super::run(333, input).unwrap();
    let mut r = Reader(&bytes);
    for field in ["3.2", "a.example", "b.example"] {
        assert_eq!(r.text(), Some(field));
    }
    r.finish().unwrap();
    assert_eq!(
        configuration(br#"{"code":403,"results":{"version":"forbidden"}}"#),
        Some(vec![0; 4])
    );
}

/// Keep healthy mirrors ahead of cooling ones even after the first attempt.
/// No names, URLs, session identifiers or authorization data enter this operation.
pub(super) fn host_order(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let limit = usize::try_from(r.int()?).ok()?;
    let preferred = r.int()?;
    let count = r.count()?;
    if limit == 0 || count == 0 || !(-1..count as i32).contains(&preferred) {
        return None;
    }
    let mut hosts = Vec::with_capacity(count);
    for index in 0..count {
        let cooling = r.int()?;
        if !(0..=1).contains(&cooling) {
            return None;
        }
        hosts.push((cooling, index as i32 != preferred, index));
    }
    r.finish()?;
    hosts.sort_unstable();
    Some(indices(hosts.into_iter().take(limit).map(|(_, _, i)| i)))
}

#[test]
fn host_cooldown_applies_to_every_attempt() {
    let order = |data: &[i32]| {
        let bytes: Vec<_> = data.iter().flat_map(|n| n.to_be_bytes()).collect();
        super::run(397, &bytes)
    };
    assert_eq!(
        order(&[4, 5, 8, 1, 1, 1, 1, 0, 0, 0, 0]),
        Some(indices([5, 4, 6, 7]))
    );
    assert_eq!(order(&[2, 1, 3, 0, 1, 0]), Some(indices([0, 2])));
    assert_eq!(order(&[4, -1, 2, 0, 0]), Some(indices([0, 1])));
    assert!(order(&[4, 1, 1, 0]).is_none());
    assert!(order(&[4, 0, 1, 2]).is_none());
}

fn arg(out: &mut Vec<u8>, key: &str, value: &str) {
    put_text(out, key);
    put_text(out, value);
}

fn page_args(out: &mut Vec<u8>, limit: i32, offset: i64, platform: bool) {
    arg(out, "limit", &limit.to_string());
    arg(out, "offset", &offset.to_string());
    if platform {
        arg(out, "platform", "3");
    }
}

/// Use server rows consumed, including discarded cards. A stale response for a
/// different offset must not advance the current cursor or silently end the list.
pub(super) fn next_offset(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let page = r.int()?;
    let offset = r.long()?;
    let actual = r.long()?;
    let rows = r.int()?;
    let visible = r.int()?;
    let total = r.int()?;
    r.finish()?;
    if page < 1 || offset < 0 || visible < 0 {
        return None;
    }
    let next = if visible == 0 {
        0
    } else if actual != offset || rows < visible {
        -1
    } else {
        let consumed = offset.checked_add(i64::from(rows))?;
        if page < i32::MAX && consumed < i64::from(total) {
            consumed
        } else {
            0
        }
    };
    Some(next.to_be_bytes().to_vec())
}

#[test]
fn cursor_skips_filtered_rows_and_rejects_stale_offsets() {
    let cursor = |actual: i64, rows: i32, visible: i32, total: i32| {
        let mut buf = Vec::new();
        put_int(&mut buf, 2);
        buf.extend(3_i64.to_be_bytes());
        buf.extend(actual.to_be_bytes());
        for v in [rows, visible, total] {
            put_int(&mut buf, v);
        }
        i64::from_be_bytes(next_offset(Reader(&buf)).unwrap().try_into().unwrap())
    };
    assert_eq!(cursor(3, 2, 1, 6), 5);
    assert_eq!(cursor(3, 2, 1, 5), 0);
    assert_eq!(cursor(3, 0, 0, 6), 0);
    assert_eq!(cursor(3, 0, 1, 6), -1);
    assert_eq!(cursor(0, 2, 1, 6), -1);
}

pub(super) fn browse(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let hot = r.int()? != 0;
    let section = r.text()?;
    let popular = r.int()? != 0 || section == "popular";
    let limit = r.int()?;
    let offset = r.long()?;
    let theme = match r.int()? {
        0 => None,
        1 => Some(r.text()?),
        _ => return None,
    };
    let theme_name = r.text()?;
    let rank_name = r.text()?;
    let theme_search = r.int()? != 0;
    r.finish()?;
    if limit <= 0 || offset < 0 || section == "chapters" {
        return None;
    }
    let mut out = Vec::new();
    if !hot && section == "latest" && !popular && theme.is_none() {
        arg(&mut out, "update/newest", "最近更新");
        arg(&mut out, "date", "");
        page_args(&mut out, limit, offset, true);
    } else if section == "recs" {
        arg(&mut out, "recs", if hot { "推荐" } else { "推荐漫画" });
        arg(&mut out, "pos", if hot { "2201202" } else { "3200102" });
        if hot {
            arg(&mut out, "free_type", "1");
        }
        page_args(&mut out, limit, offset, !hot);
    } else if !rank_name.is_empty() {
        let period = section.strip_prefix("rank_")?;
        arg(&mut out, "ranks", rank_name);
        arg(&mut out, "type", "1");
        arg(&mut out, "date_type", period);
        arg(&mut out, "audience_type", "male");
        page_args(&mut out, limit, offset, true);
    } else {
        let title = if section == "finish" {
            "已完结"
        } else if theme.is_some() {
            theme_name
        } else if popular {
            "人气"
        } else {
            "最近更新"
        };
        arg(&mut out, "comics", title);
        arg(&mut out, "free_type", "1");
        let order = if popular {
            "-popular"
        } else {
            "-datetime_updated"
        };
        if !hot {
            page_args(&mut out, limit, offset, false);
            arg(&mut out, "ordering", order);
            arg(&mut out, "platform", "3");
            if let Some(slug) = theme.filter(|s| !s.trim().is_empty()) {
                arg(&mut out, "theme", slug);
            }
            if section == "finish" {
                arg(&mut out, "top", "finish");
            }
            return Some(out);
        }
        arg(&mut out, "ordering", order);
        // The HotManga search endpoint includes platform, its browse endpoint omits it.
        if theme_search {
            arg(&mut out, "theme", theme?);
            page_args(&mut out, limit, offset, true);
        } else {
            page_args(&mut out, limit, offset, false);
            if let Some(slug) = theme {
                arg(&mut out, "theme", slug);
            }
            if section == "finish" {
                arg(&mut out, "top", "finish");
            }
        }
    }
    Some(out)
}

pub(super) fn search(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let key = r.text()?;
    let value = r.text()?;
    let ordering = r.text()?;
    let limit = r.int()?;
    let offset = r.long()?;
    r.finish()?;
    if limit <= 0 || offset < 0 {
        return None;
    }
    let mut out = Vec::new();
    match key {
        "author" | "theme" => {
            arg(&mut out, "free_type", "1");
            arg(&mut out, "ordering", ordering);
            arg(&mut out, key, value);
            page_args(&mut out, limit, offset, true);
        }
        "q" | "q_author" => {
            arg(&mut out, "platform", "3");
            arg(&mut out, "q", value);
            arg(
                &mut out,
                "q_type",
                if key == "q_author" { "author" } else { "" },
            );
            arg(&mut out, "free_type", "1");
            page_args(&mut out, limit, offset, false);
        }
        _ => return None,
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn request(hot: bool, section: &str, search: bool) -> Vec<String> {
        let mut data = Vec::new();
        put_int(&mut data, hot.into());
        put_text(&mut data, section);
        put_int(&mut data, 0);
        put_int(&mut data, 30);
        data.extend(60i64.to_be_bytes());
        put_int(&mut data, 1);
        for v in ["kehuan", "科幻", ""] {
            put_text(&mut data, v);
        }
        put_int(&mut data, search.into());
        let page = browse(Reader(&data)).unwrap();
        let mut r = Reader(&page);
        let mut fields = Vec::new();
        while let Some(field) = r.text() {
            fields.push(field.to_owned());
        }
        assert!(r.finish().is_some());
        fields
    }

    #[test]
    fn copy_updates_resume_a_short_home_preview_but_hot_keeps_its_own_list() {
        let route = |hot: bool, section: &str, popular: bool| {
            let mut data = Vec::new();
            put_int(&mut data, hot.into());
            put_text(&mut data, section);
            put_int(&mut data, popular.into());
            put_int(&mut data, 21);
            data.extend(2i64.to_be_bytes());
            put_int(&mut data, 0);
            put_text(&mut data, "");
            put_text(&mut data, "");
            put_int(&mut data, 0);
            let bytes = super::super::run(380, &data).unwrap();
            let mut r = Reader(&bytes);
            let mut fields = Vec::new();
            while let Some(field) = r.text() {
                fields.push(field.to_owned());
            }
            r.finish().unwrap();
            fields
        };
        assert_eq!(
            route(false, "latest", false),
            [
                "update/newest",
                "最近更新",
                "date",
                "",
                "limit",
                "21",
                "offset",
                "2",
                "platform",
                "3"
            ]
        );
        assert_eq!(
            route(false, "", true),
            [
                "comics",
                "人气",
                "free_type",
                "1",
                "limit",
                "21",
                "offset",
                "2",
                "ordering",
                "-popular",
                "platform",
                "3"
            ]
        );
        assert_eq!(route(true, "latest", false)[0], "comics");
        assert_eq!(route(false, "latest", true)[0], "comics");
    }

    #[test]
    fn catalog_requests_remain_distinct_from_search() {
        assert_eq!(
            request(true, "recs", false),
            [
                "recs",
                "推荐",
                "pos",
                "2201202",
                "free_type",
                "1",
                "limit",
                "30",
                "offset",
                "60",
            ]
        );
        assert_eq!(
            request(false, "recs", false),
            [
                "recs",
                "推荐漫画",
                "pos",
                "3200102",
                "limit",
                "30",
                "offset",
                "60",
                "platform",
                "3",
            ]
        );
        assert_eq!(
            request(true, "finish", false),
            [
                "comics",
                "已完结",
                "free_type",
                "1",
                "ordering",
                "-datetime_updated",
                "limit",
                "30",
                "offset",
                "60",
                "theme",
                "kehuan",
                "top",
                "finish",
            ]
        );
        assert_eq!(
            request(true, "", true),
            [
                "comics",
                "科幻",
                "free_type",
                "1",
                "ordering",
                "-datetime_updated",
                "theme",
                "kehuan",
                "limit",
                "30",
                "offset",
                "60",
                "platform",
                "3",
            ]
        );
    }
}
