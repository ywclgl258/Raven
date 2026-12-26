//! Resolve relative feed routes. The host, TLS and escaping remain the caller's responsibility.
use super::*;

pub(super) fn route(path: &[&str], query: &[(&str, &str)]) -> Vec<u8> {
    let mut out = Vec::new();
    put_int(&mut out, path.len() as i32);
    for segment in path {
        put_text(&mut out, segment);
    }
    for (key, value) in query {
        put_text(&mut out, key);
        put_text(&mut out, value);
    }
    out
}

pub fn jmcomic(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let number = r.int()?;
    let page = number.to_string();
    let query = r.text()?.trim();
    let scope = r.text()?;
    let sort = r.text()?;
    let mut args = Vec::new();
    let mut path = Vec::new();
    let category;
    if query.is_empty() {
        let requested = r.text()?;
        let section = r.text()?;
        let default = r.text()?;
        let slugs = r.strings()?;
        path.push("albums");
        category = [requested, section]
            .into_iter()
            .map(|s| s.trim().to_lowercase())
            .find(|s| slugs.contains(&s.as_str()));
        if let Some(slug) = &category {
            path.push(slug.as_str());
        }
        let order = if !sort.is_empty() {
            sort
        } else if !default.is_empty() {
            default
        } else {
            "mr"
        };
        args.push(("o", order));
    } else {
        path.extend(["search", "photos"]);
        args.push(("search_query", query));
        match scope {
            "AUTHOR" => args.push(("main_tag", "2")),
            "TAG" => args.push(("main_tag", "3")),
            "CHARACTER" => args.push(("main_tag", "0")),
            _ => {}
        }
        if !sort.is_empty() {
            args.push(("o", sort));
        }
    }
    r.finish()?;
    if number > 1 {
        args.push(("page", &page));
    }
    Some(route(&path, &args))
}

pub fn wnacg(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let page = r.int()?.to_string();
    let query = r.text()?.trim();
    let scope = r.text()?;
    let language = r.text()?;
    let category = r.text()?;
    r.finish()?;
    if !query.is_empty() && scope != "TAG" {
        return Some(route(
            &["search", "index.php"],
            &[("s", "create_time_DESC"), ("q", query), ("p", &page)],
        ));
    }
    let effective = match (language, category) {
        ("CHINESE", "" | "5") => "1",
        ("CHINESE", "6") => "9",
        ("CHINESE", "7") => "10",
        ("JAPANESE", "" | "5") => "12",
        ("JAPANESE", "6") => "13",
        ("JAPANESE", "7") => "14",
        (_, cat) => cat,
    };
    let suffix = if !query.is_empty() {
        format!("-tag-{query}")
    } else if matches!(effective, "19" | "20") {
        "-tag-韓漫".to_owned()
    } else if !effective.is_empty() {
        format!("-cate-{effective}")
    } else {
        String::new()
    };
    Some(route(
        &[&format!("albums-index-page-{page}{suffix}.html")],
        &[],
    ))
}

pub(super) fn guazi(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let page = r.int()?;
    let section = r.text()?;
    let category = r.text()?.trim().to_lowercase();
    let query = r.text()?;
    let sort = r.text()?;
    let rank = if r.int()? != 0 { Some(r.text()?) } else { None };
    r.finish()?;
    if let Some(param) = rank {
        if page != 1 || !query.is_empty() || !category.is_empty() {
            return None;
        }
        let args = param.split_once('=').into_iter().collect::<Vec<_>>();
        return Some(route(&["top.php"], &args));
    }
    let page = page.to_string();
    let sort = match sort {
        "NEWEST" => "update",
        "POPULAR" => "hits",
        "TRENDING" => "daily",
        "RATING" => "score",
        _ if !query.is_empty() || section == "popular" => "hits",
        _ => "update",
    };
    let dimension = |key: &str| match key {
        "tid" => Some("tid"),
        "cid" => Some("cid"),
        "city" => Some("city"),
        "aud" => Some("audience"),
        "end" => Some("is_end"),
        _ => None,
    };
    let mut args = Vec::new();
    if !query.is_empty() {
        args.push(("keyword", query));
    } else {
        let token = if dimension(section.split('_').next()?).is_some() {
            section
        } else {
            &category
        };
        let (key, value) = token.split_once('_').unwrap_or(("cid", token));
        if let Some(param) = dimension(key) {
            if !value.is_ascii() {
                // The host supports non-ASCII decimal digits.
                return None;
            }
            if !value.is_empty() && value.bytes().all(|b| b.is_ascii_digit()) {
                args.push((param, value));
            }
        }
    }
    args.push(("sort", sort));
    args.push(("page", &page));
    Some(route(&["category.php"], &args))
}

pub(super) fn hipmh(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let page = r.int()?.to_string();
    let size = r.int()?.to_string();
    let section = r.text()?;
    let query = r.text()?;
    let sort = r.text()?;
    let genre = r.int()?;
    let archive = r.int()?;
    let search = r.int()? != 0;
    r.finish()?;
    if search {
        return Some(route(
            &["v1", "search"],
            &[("q", query), ("page", &page), ("page_size", &size)],
        ));
    }
    let genre_id = genre.to_string();
    let archive_id = archive.to_string();
    let mut args = Vec::new();
    match section {
        "author" | "genre" | "tag" if archive > 0 => args.push((section, archive_id.as_str())),
        _ if archive > 0 => return None,
        _ if !query.is_empty() => args.push(("keyword", query)),
        "popular" | "weekly" => args.push(("sort", "popular")),
        "new" => args.push(("sort", "latest")),
        "ongoing" | "completed" => args.extend([("status", section), ("sort", "updated")]),
        "cat_cn" => args.push(("category", "2")),
        "cat_ko" => args.push(("category", "1")),
        _ if genre > 0 => args.push(("genre", &genre_id)),
        _ => args.push((
            "sort",
            if sort == "POPULAR" {
                "popular"
            } else {
                "updated"
            },
        )),
    }
    args.extend([("page", page.as_str()), ("per_page", size.as_str())]);
    Some(route(&["v1", "mangas"], &args))
}

#[cfg(test)]
mod tests {
    use super::*;
    fn packet(page: i32, fields: &[&str]) -> Vec<u8> {
        let mut out = Vec::new();
        put_int(&mut out, page);
        for value in fields {
            put_text(&mut out, value);
        }
        out
    }
    #[test]
    fn guazi_category_and_rank_honor_constraints() {
        let mut req = packet(2, &["aud_8", "22", "", "RATING"]);
        put_int(&mut req, 0);
        assert_eq!(
            guazi(Reader(&req)),
            Some(route(
                &["category.php"],
                &[("audience", "8"), ("sort", "score"), ("page", "2")]
            ))
        );
        let mut req = packet(1, &["rank_week", "", "", "DEFAULT"]);
        put_int(&mut req, 1);
        put_text(&mut req, "period=week");
        assert_eq!(
            guazi(Reader(&req)),
            Some(route(&["top.php"], &[("period", "week")]))
        );
        req[3] = 2;
        assert!(guazi(Reader(&req)).is_none());
    }

    #[test]
    fn hipmh_fixed_order_and_search_routes() {
        let mut req = packet(3, &[]);
        req.extend(packet(20, &["ongoing", "", "POPULAR"]));
        req.extend([0u8; 12]);
        assert_eq!(
            hipmh(Reader(&req)),
            Some(route(
                &["v1", "mangas"],
                &[
                    ("status", "ongoing"),
                    ("sort", "updated"),
                    ("page", "3"),
                    ("per_page", "20")
                ]
            ))
        );
        let mut req = packet(1, &[]);
        req.extend(packet(12, &["", "A&B", ""]));
        req.extend([0u8; 8]);
        put_int(&mut req, 1);
        assert_eq!(
            hipmh(Reader(&req)),
            Some(route(
                &["v1", "search"],
                &[("q", "A&B"), ("page", "1"), ("page_size", "12")]
            ))
        );
    }

    #[test]
    fn jm_routes_scope_and_sort() {
        let search = packet(2, &[" 名 前 ", "AUTHOR", "tr"]);
        assert_eq!(
            jmcomic(Reader(&search)),
            Some(route(
                &["search", "photos"],
                &[
                    ("search_query", "名 前"),
                    ("main_tag", "2"),
                    ("o", "tr"),
                    ("page", "2")
                ]
            ))
        );
        let mut browse = packet(1, &["", "ALL", "", "unknown", "SHORT", ""]);
        browse.extend(packet(1, &["short"]));
        assert_eq!(
            jmcomic(Reader(&browse)),
            Some(route(&["albums", "short"], &[("o", "mr")]))
        );
    }
    #[test]
    fn wn_tag_is_one_segment() {
        assert_eq!(
            wnacg(Reader(&packet(2, &["a/b", "TAG", "ALL", ""]))),
            Some(route(&["albums-index-page-2-tag-a/b.html"], &[]))
        );
        assert_eq!(
            wnacg(Reader(&packet(3, &["", "ALL", "JAPANESE", "6"]))),
            Some(route(&["albums-index-page-3-cate-13.html"], &[]))
        );
        for category in ["19", "20"] {
            assert_eq!(
                wnacg(Reader(&packet(2, &["", "ALL", "CHINESE", category]))),
                Some(route(&["albums-index-page-2-tag-韓漫.html"], &[]))
            );
        }
    }
}
