#[cfg(not(target_arch = "wasm32"))]
pub(crate) mod catalog_sync;
#[cfg(not(target_arch = "wasm32"))]
pub(crate) mod public_call;
#[cfg(not(target_arch = "wasm32"))]
pub(crate) mod public_route;

use crate::{
    put_int, put_text,
    wire::{indices, Reader},
};
use std::collections::{HashMap, HashSet};

#[cfg(not(target_arch = "wasm32"))]
pub(crate) fn startup(data: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(data);
    let preferred = r.text()?;
    let active = r.text()?;
    let private = crate::wire::flag(&mut r)?;
    let registered = r.strings()?;
    let hidden: HashSet<_> = r.strings()?.into_iter().collect();
    let incognito: HashSet<_> = r.strings()?.into_iter().collect();
    r.finish()?;
    let plan = raven_navigation::plan(
        registered,
        |id| hidden.contains(id),
        |id| private || incognito.contains(id),
        preferred,
        active,
        None,
    );
    let mut out = Vec::new();
    put_text(&mut out, plan.selected.unwrap_or_default());
    put_int(
        &mut out,
        i32::from(plan.selected.is_some_and(|id| id != active)),
    );
    put_text(&mut out, plan.warm.unwrap_or_default());
    Some(out)
}

fn featured(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let feeds = r.strings()?;
    let directories = r.strings()?;
    let preferred = r.strings()?;
    r.finish()?;
    let ids: Vec<_> = feeds.iter().chain(&directories).copied().collect();
    // On an ID collision the feed is the featured destination. The directory
    // can still appear as a separate (id, isDirectory) choice.
    let mut by_id = HashMap::new();
    for i in (feeds.len()..ids.len()).chain(0..feeds.len()) {
        by_id.insert(ids[i], i);
    }
    let mut seen = HashSet::new();
    Some(indices(
        preferred
            .iter()
            .filter_map(|id| by_id.get(id).copied())
            .chain((!feeds.is_empty()).then_some(0))
            .chain((!directories.is_empty()).then_some(feeds.len()))
            .chain(0..ids.len())
            .filter(|&i| seen.insert((ids[i], i >= feeds.len())))
            .take(5),
    ))
}

// Build once per active catalog. A host shared by two sites belongs to the first
// registration in each table. API-only hosts must never enter the page table.
fn hosts(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut pages = HashMap::new();
    let mut requests = HashMap::new();
    let mut media = HashMap::new();
    for i in 0..r.count()? {
        for host in r.strings()? {
            let bare = host.strip_prefix("www.").unwrap_or(host);
            for name in [bare.to_owned(), format!("www.{bare}")] {
                pages.entry(name.clone()).or_insert(i);
                requests.entry(name).or_insert(i);
            }
        }
        for api in r.strings()? {
            requests.entry(api.to_owned()).or_insert(i);
        }
        for suffix in r.strings()? {
            media.entry(suffix.to_owned()).or_insert(i);
        }
    }
    r.finish()?;
    let mut output = Vec::new();
    for table in [pages, requests, media] {
        put_int(&mut output, table.len() as i32);
        for (name, index) in table {
            put_text(&mut output, &name);
            put_int(&mut output, index as i32);
        }
    }
    Some(output)
}

fn page_query(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let url = r.text()?;
    let page = r.int()?;
    r.finish()?;
    let (main, fragment) = url.split_at(url.find('#').unwrap_or(url.len()));
    let (base, query) = main.split_once('?').unwrap_or((main, ""));
    let mut parts = Vec::new();
    let mut replaced = false;
    let param = format!("page={page}");
    for item in query.split('&').filter(|s| !s.is_empty()) {
        if item.split('=').next() == Some("page") {
            if !replaced && page > 1 {
                parts.push(param.as_str());
            }
            replaced = true;
        } else {
            parts.push(item);
        }
    }
    if !replaced && page > 1 {
        parts.push(&param);
    }
    let mut bytes = Vec::new();
    if !replaced && page <= 1 {
        put_text(&mut bytes, url);
    } else {
        let sep = if parts.is_empty() { "" } else { "?" };
        put_text(
            &mut bytes,
            &format!("{base}{sep}{}{fragment}", parts.join("&")),
        );
    }
    Some(bytes)
}

fn directory(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let term = crate::search::fold(r.text()?);
    let include_id = match r.int()? {
        0 => false,
        1 => true,
        _ => return None,
    };
    let mut hits = Vec::new();
    for i in 0..r.count()? {
        let title = r.text()?;
        let id = if include_id { r.text()? } else { "" };
        if crate::search::fold(title).contains(&term)
            || (include_id && crate::search::fold(id).contains(&term))
        {
            hits.push(i);
        }
    }
    r.finish()?;
    Some(indices(hits))
}

pub(crate) fn clean_text(text: &str) -> String {
    text.replace(['\u{200b}', '\u{feff}'], "")
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

// Keep first occurrences before applying the offset. The host keeps the
// whole comments, including image URLs, and checks site-specific action IDs.
fn discussion(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let offset = usize::try_from(r.int()?).ok()?;
    let limit = usize::try_from(r.int()?).ok()?;
    let mut seen = HashSet::new();
    let mut page = Vec::new();
    for index in 0..r.count()? {
        if seen.insert(r.text()?) && seen.len() > offset && page.len() < limit {
            page.push(index);
        }
    }
    r.finish()?;
    let mut out = Vec::new();
    put_int(&mut out, seen.len() as i32);
    let next = offset.checked_add(page.len())?;
    put_int(&mut out, if next < seen.len() { next as i32 } else { -1 });
    out.extend(indices(page));
    Some(out)
}

// Offsets count all server rows, even hidden or missing comments. Return
// the raw row index so avatar URLs and timestamp fields stay on the host.
fn copy_comments(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let start = r.int()?;
    let total = r.int()?;
    let count = r.count()?;
    let next = start.checked_add(i32::try_from(count).ok()?)?;
    if start < 0 {
        return None;
    }
    let total = (total >= next).then_some(total);
    let more = count > 0 && total.map_or(count >= 20, |n| next < n);
    let mut out = Vec::new();
    put_int(&mut out, if more { next } else { -1 });
    put_int(&mut out, total.unwrap_or(-1));
    for i in 0..count {
        match r.int()? {
            0 => continue,
            1 => (),
            _ => return None,
        }
        let nonblank = |value: &&str| !value.is_empty();
        let body = [r.text()?, r.text()?]
            .into_iter()
            .find(nonblank)
            .unwrap_or("");
        let parent = r.text()?;
        let author = [r.text()?, r.text()?, r.text()?]
            .into_iter()
            .find(nonblank)
            .unwrap_or("");
        let id = [r.text()?, r.text()?].into_iter().find(nonblank);
        let replies = r.int()?.max(0);
        let body = clean_text(body);
        if body.is_empty() {
            continue;
        }
        let parent = clean_text(parent);
        let author = clean_text(author);
        put_int(&mut out, i as i32);
        if let Some(id) = id {
            put_text(&mut out, id);
        } else {
            put_text(&mut out, &format!("row:{}", start + i as i32 + 1));
        }
        put_text(&mut out, if author.is_empty() { "匿名" } else { &author });
        if parent.is_empty() {
            put_text(&mut out, &body);
        } else {
            put_text(&mut out, &format!("回复 @{parent}　{body}"));
        }
        put_int(&mut out, replies);
    }
    r.finish()?;
    Some(out)
}

pub fn run(kind: i32, input: &[u8]) -> Option<Vec<u8>> {
    match kind {
        13 => hosts(Reader(input)),
        14 => featured(Reader(input)),
        15 => page_query(Reader(input)),
        47 => directory(Reader(input)),
        48 => discussion(Reader(input)),
        49 => copy_comments(Reader(input)),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn strings(out: &mut Vec<u8>, values: &[&str]) {
        put_int(out, values.len() as i32);
        for name in values {
            put_text(out, name);
        }
    }

    #[test]
    fn directory_matches_partial_names_and_optional_ids_without_reordering() {
        for include_id in [false, true] {
            let mut input = Vec::new();
            put_text(&mut input, "AΣ");
            put_int(&mut input, include_id.into());
            put_int(&mut input, 4);
            for (name, id) in [
                ("aςx", "one"),
                ("skip", "xAσy"),
                ("skip", "two"),
                ("aςx", "one"),
            ] {
                put_text(&mut input, name);
                if include_id {
                    put_text(&mut input, id);
                }
            }
            let expected = if include_id {
                indices([0, 1, 3])
            } else {
                indices([0, 3])
            };
            assert_eq!(run(47, &input), Some(expected));
            input.pop();
            assert_eq!(run(47, &input), None);
        }
    }

    #[test]
    fn discussion_paginates_distinct_ids_before_host_action_validation() {
        let mut packet = Vec::new();
        put_int(&mut packet, 1);
        put_int(&mut packet, 2);
        strings(&mut packet, &["one", "one", "two", "three", "two", "four"]);
        let mut expected = Vec::new();
        put_int(&mut expected, 4);
        put_int(&mut expected, 3);
        expected.extend(indices([2, 3]));
        assert_eq!(run(48, &packet), Some(expected));
        packet.pop();
        assert!(run(48, &packet).is_none());
    }

    #[test]
    fn reply_counts_and_positions_survive_removed_rows() {
        let mut packet = Vec::new();
        for i in [20, 25, 3, 0, 1] {
            put_int(&mut packet, i);
        }
        for value in ["", "ok  now", "甲", "", "", "乙", "", ""] {
            put_text(&mut packet, value);
        }
        put_int(&mut packet, -1);
        put_int(&mut packet, 0);
        let bytes = run(49, &packet).unwrap();
        let mut r = Reader(&bytes);
        for i in [23, 25, 1] {
            assert_eq!(r.int(), Some(i));
        }
        for text in ["row:22", "乙", "回复 @甲　ok now"] {
            assert_eq!(r.text(), Some(text));
        }
        assert_eq!(r.int(), Some(0));
        assert!(r.finish().is_some());
        packet.pop();
        assert!(run(49, &packet).is_none());
    }

    #[test]
    fn host_tables_preserve_priority_and_roles() {
        let mut input = Vec::new();
        put_int(&mut input, 2);
        for names in [
            &["www.a.test"][..],
            &["api.test"],
            &["cdn.test"],
            &["a.test", "api.test"],
            &[],
            &["cdn.test"],
        ] {
            strings(&mut input, names);
        }
        let bytes = run(13, &input).unwrap();
        let mut r = Reader(&bytes);
        for (name, expected) in [("api.test", 1), ("api.test", 0), ("cdn.test", 0)] {
            let map: HashMap<_, _> = (0..r.count().unwrap())
                .map(|_| (r.text().unwrap(), r.int().unwrap()))
                .collect();
            assert_eq!(map.get(name), Some(&expected));
        }
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn channels_and_page_queries_preserve_order() {
        let mut data = Vec::new();
        for ids in [
            &["a", "b", "c"][..],
            &["a", "x", "y"],
            &["x", "x", "missing", "a"],
        ] {
            strings(&mut data, ids);
        }
        assert_eq!(run(14, &data), Some(indices([4, 0, 3, 1, 2])));
        data.clear();
        put_text(&mut data, "/list?q=a&page=3&x=2&page=8#page=3");
        put_int(&mut data, 4);
        let result = run(15, &data).unwrap();
        assert_eq!(Reader(&result).text(), Some("/list?q=a&page=4&x=2#page=3"));
    }
}
