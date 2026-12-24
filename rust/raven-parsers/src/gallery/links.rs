//! Resolve public archive links. The host has already checked ownership and decoded
//! path/query values. Only recognized public parameters belong in this frame.
use crate::{put_int, put_text, wire::Reader};

fn unmatched() -> Vec<u8> {
    0i32.to_be_bytes().to_vec()
}

fn feed(section: &str, category: &str, query: &str, scope: &str, page: i32) -> Vec<u8> {
    let mut out = Vec::new();
    put_int(&mut out, 1);
    for field in [section, category, query, scope] {
        put_text(&mut out, field);
    }
    put_int(&mut out, page);
    put_int(
        &mut out,
        i32::from(section == "popular" && category.is_empty()),
    );
    out
}

fn directory(section: &str, suffix: &str) -> Vec<u8> {
    let mut out = Vec::new();
    put_int(&mut out, 2);
    put_text(&mut out, section);
    put_text(&mut out, suffix);
    out
}

fn epic(path: &str, name: &str) -> Option<Vec<u8>> {
    let stem = path.strip_suffix('/').unwrap_or(path);
    let parts = stem.strip_prefix('/')?.split('/').collect::<Vec<_>>();
    let numeric = |id: &str| !id.is_empty() && id.bytes().all(|b| b.is_ascii_digit());
    let positive = |s: &str| s.parse::<i32>().ok().filter(|&n| n > 0 && numeric(s));
    Some(match *parts.as_slice() {
        ["en"] => feed("latest", "", "", "ALL", 1),
        ["en", "cosers", page] => {
            directory(&format!("cosers:{}:{}", positive(page)?, name.trim()), "")
        }
        ["en", "coser", id, page] if numeric(id) => {
            feed("coser", id, id, "AUTHOR", positive(page)?)
        }
        ["en", "character", id] if numeric(id) => feed("character", id, id, "CHARACTER", 1),
        ["en", "parody", id] if numeric(id) => {
            directory(&format!("series:{id}"), &format!("/en/parody/{id}"))
        }
        ["en", "parodies"] => directory("parodies", "/en/parodies"),
        ["en", "characters"] => directory("characters", "/en/characters/1"),
        ["en", "characters", page] if numeric(page) => {
            let page = positive(page).unwrap_or(1);
            let section = if page == 1 {
                "characters".into()
            } else {
                format!("characters:{page}")
            };
            directory(&section, &format!("/en/characters/{page}"))
        }
        ["en", "cosplays", page] => feed("latest", "", "", "ALL", positive(page)?),
        _ => return None,
    })
}

fn matches_path(segments: &[&str], path: &str) -> bool {
    let mut parts = path.split('/').filter(|s| !s.is_empty());
    segments.iter().all(|segment| {
        parts
            .next()
            .is_some_and(|part| part.eq_ignore_ascii_case(segment))
    }) && parts.next().is_none()
}

fn wordpress(mut r: Reader<'_>, blocks: bool) -> Option<Vec<u8>> {
    let segments = r.strings()?;
    let search = r.text()?.trim();
    let paged = r.text()?;
    let search_enabled = r.int()? != 0;
    let tag_enabled = r.int()? != 0;
    let query_page = r.text()?;
    let category = r.text()?.trim();
    let popular = r.text()?;
    let sections = (0..r.count()?)
        .map(|_| Some((r.text()?, r.text()?)))
        .collect::<Option<Vec<_>>>()?;
    r.finish()?;
    let page_index = segments.iter().position(|s| s.eq_ignore_ascii_case("page"));
    let path_page = page_index
        .and_then(|i| segments.get(i + 1))
        .and_then(|v| v.parse::<i32>().ok());
    let page = [paged.parse().ok(), query_page.parse().ok(), path_page]
        .into_iter()
        .flatten()
        .max()
        .unwrap_or(1)
        .max(1);
    let search_feed = |enabled: bool, term: &str, scope: &str| {
        if enabled {
            feed("", "", term, scope, page)
        } else {
            unmatched()
        }
    };
    if !search.is_empty() {
        return Some(search_feed(search_enabled, search, "ALL"));
    }
    if let [kind, value, ..] = segments.as_slice() {
        if kind.eq_ignore_ascii_case("search") {
            return Some(search_feed(blocks || search_enabled, value, "ALL"));
        }
        if kind.eq_ignore_ascii_case("tag") {
            return Some(search_feed(blocks || tag_enabled, value, "TAG"));
        }
        if blocks && kind.eq_ignore_ascii_case("pages") {
            return Some(if value.eq_ignore_ascii_case("popular") {
                feed("popular", "", "", "ALL", page)
            } else {
                feed(value, value, "", "ALL", page)
            });
        }
        if !blocks && kind.eq_ignore_ascii_case("category") {
            return Some(feed("", value, "", "ALL", page));
        }
    }
    if !blocks {
        if !category.is_empty() {
            return Some(feed("", category, "", "ALL", page));
        }
        let base = match (page_index, path_page) {
            (Some(i), Some(_)) => &segments[..i],
            _ => &segments[..],
        };
        if !popular.is_empty() && matches_path(base, popular) {
            return Some(feed("popular", "", "", "ALL", page));
        }
        if !base.is_empty() {
            if let Some((section, _)) = sections.iter().find(|(_, path)| matches_path(base, path)) {
                return Some(feed(section, section, "", "ALL", page));
            }
        }
        if segments.len() == 2 && page_index == Some(0) && path_page.is_some() {
            return Some(feed("latest", "", "", "ALL", page));
        }
    }
    Some(if segments.is_empty() {
        feed("latest", "", "", "ALL", page)
    } else {
        unmatched()
    })
}

fn foam_page(path: &str) -> Option<i32> {
    if path.is_empty() || path == "/" {
        return Some(1);
    }
    let number = path
        .strip_suffix('/')
        .unwrap_or(path)
        .strip_prefix("/page/")?;
    if number.starts_with('0') || !number.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    number.parse().ok()
}

pub(super) fn foam_target(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let path = r.text()?;
    let has_query = r.int()? != 0;
    let kind = r.text()?;
    let query = r.text()?.trim();
    r.finish()?;
    if has_query && (query.is_empty() || kind != "post") {
        return Some(unmatched());
    }
    // The positive page number doubles as the match tag.
    let Some(page) = foam_page(path) else {
        return Some(unmatched());
    };
    let mut out = Vec::new();
    put_int(&mut out, page);
    put_text(&mut out, query);
    Some(out)
}

pub(super) fn resolve(mut r: Reader<'_>) -> Option<Vec<u8>> {
    match r.int()? {
        0 => wordpress(r, false),
        1 => wordpress(r, true),
        2 => {
            let result = epic(r.text()?, r.text()?);
            r.finish()?;
            Some(result.unwrap_or_else(unmatched))
        }
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn foam_only_accepts_post_queries_and_canonical_page_numbers() {
        let route = |path: &str, kind: &str| {
            let mut request = Vec::new();
            put_text(&mut request, path);
            put_int(&mut request, 1);
            put_text(&mut request, kind);
            put_text(&mut request, " name ");
            foam_target(Reader(&request))
        };
        let out = route("/page/2/", "post").unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(2));
        assert_eq!(r.text(), Some("name"));
        r.finish().unwrap();
        for (path, kind) in [
            ("/page/02", "post"),
            ("/page/2/", "other"),
            ("/page/2//", "post"),
            ("/page/2147483648", "post"),
            ("/category/sample", "post"),
        ] {
            assert_eq!(route(path, kind), Some(vec![0; 4]));
        }
        assert!(foam_target(Reader(&[])).is_none());
    }

    #[test]
    fn unmatched_archives_have_a_zero_tag_only_for_complete_requests() {
        for scheme in 0..=2 {
            let mut request = Vec::new();
            put_int(&mut request, scheme);
            if scheme == 2 {
                put_text(&mut request, "/en/cosplays/0");
                put_text(&mut request, "");
            } else {
                put_int(&mut request, 1);
                put_text(&mut request, "about");
                // Empty search, pager, flags, query page, category, popular path and section list.
                request.extend([0; 32]);
            }
            assert_eq!(resolve(Reader(&request)), Some(vec![0; 4]));
            request.push(0);
            assert!(resolve(Reader(&request)).is_none());
        }
    }

    #[test]
    fn preserves_raw_epic_ids_and_strict_path_shapes() {
        assert_eq!(
            epic("/en/coser/004/08/", "").unwrap(),
            feed("coser", "004", "004", "AUTHOR", 8)
        );
        assert_eq!(
            epic("/en/cosers/7", " a:b ").unwrap(),
            directory("cosers:7:a:b", "")
        );
        assert_eq!(
            epic("/en/characters/0", "").unwrap(),
            directory("characters", "/en/characters/1")
        );
        assert!(epic("/en/character/1/2", "").is_none());
        assert!(epic("/en/cosplays/+1", "").is_none());
        assert!(epic("/en/cosers/4294967296", "").is_none());
    }

    #[test]
    fn mapped_section_and_search_take_highest_page() {
        let input = |search: &str| {
            let mut request = Vec::new();
            put_int(&mut request, 0);
            put_int(&mut request, 3);
            for s in ["Japan-Gallery", "page", "2", search, "8"] {
                put_text(&mut request, s);
            }
            put_int(&mut request, 1);
            put_int(&mut request, 0);
            for s in ["", "", "/popular/"] {
                put_text(&mut request, s);
            }
            put_int(&mut request, 1);
            put_text(&mut request, "japan");
            put_text(&mut request, "/japan-gallery/");
            request
        };
        assert_eq!(
            resolve(Reader(&input(""))).unwrap(),
            feed("japan", "japan", "", "ALL", 8)
        );
        assert_eq!(
            resolve(Reader(&input(" name "))).unwrap(),
            feed("", "", "name", "ALL", 8)
        );
        let mut truncated = input("");
        truncated.pop();
        assert!(resolve(Reader(&truncated)).is_none());
    }
}
