//! Public feed/search paths. Origins, private lists, session handling and
//! descriptor-defined sections stay in the site plugin.
use super::{HashSet, LazyLock, Reader, Regex};
use crate::{put_text, MAX_BYTES};

#[derive(Default)]
struct Request<'a> {
    query: &'a str,
    section: &'a str,
    category: &'a str,
    scope: &'a str,
    sort: &'a str,
    page: i32,
    min: i32,
    max: i32,
    year: i32,
    month: i32,
    tags: Vec<&'a str>,
    brand: &'a str,
    genre: &'a str,
}

fn encode(value: &str) -> String {
    form_urlencoded::byte_serialize(value.as_bytes()).collect()
}

fn segment(value: &str) -> String {
    match value {
        "." => "%2E".into(),
        ".." => "%2E%2E".into(),
        _ => encode(value).replace('+', "%20"),
    }
}

fn paged(mut path: String, page: i32) -> String {
    if page > 1 {
        let sep = if path.contains('?') { '&' } else { '?' };
        path.push_str(&format!("{sep}page={page}"));
    }
    path
}

fn numbers_only(s: &str) -> bool {
    !s.is_empty() && s.bytes().all(|b| b.is_ascii_digit())
}

fn hanime(r: &Request<'_>, genre: bool, section_sort: &str, default_sort: &str) -> String {
    let mut pairs: Vec<(&str, String)> = Vec::new();
    let mut tags = Vec::new();
    let mut has_brand = false;
    if !r.query.is_empty() {
        match r.scope {
            "TAG" => tags.push(r.query),
            "AUTHOR" => {
                pairs.push(("brands[]", r.query.to_string()));
                has_brand = true;
            }
            _ => pairs.push(("query", r.query.to_string())),
        }
    }
    let section = r.section.trim();
    let category = r.category.trim();
    let selected_genre = if !category.is_empty() {
        category
    } else if genre {
        section
    } else {
        ""
    };
    if !selected_genre.is_empty() {
        pairs.push(("genre", selected_genre.into()));
    } else if !section_sort.is_empty() {
        pairs.push(("sort", section_sort.into()));
    }
    if selected_genre.is_empty() && !r.genre.is_empty() {
        pairs.push(("genre", r.genre.into()))
    }
    if !has_brand && !r.brand.is_empty() {
        pairs.push(("brands[]", r.brand.into()))
    }
    if r.year > 0 {
        pairs.push(("year", format!("{} 年", r.year)))
    }
    if r.month > 0 {
        pairs.push(("month", format!("{} 月", r.month)))
    }
    let duration = match (r.min, r.max) {
        (a, b) if a > 0 && b >= a => Some(format!("{a} - {b} 分鐘")),
        (a, _) if a > 0 => Some(format!("{a} 分鐘 +")),
        (_, b) if b > 0 => Some(format!("0 - {b} 分鐘")),
        _ => None,
    };
    if let Some(duration) = duration {
        pairs.push(("duration", duration))
    }
    tags.extend(
        r.tags
            .iter()
            .copied()
            .map(str::trim)
            .filter(|s| !s.is_empty()),
    );
    let mut seen = HashSet::new();
    tags.retain(|s| seen.insert(*s));
    let mapped = match r.sort {
        "NEWEST" => "最新上傳",
        "VIEWS" => "觀看次數",
        "VIEWS_TODAY" | "POPULAR" | "RANDOM" | "TRENDING" => "本日排行",
        "VIEWS_WEEK" => "本週排行",
        "VIEWS_MONTH" => "本月排行",
        "LIKES" | "RATING" => "讚好比例",
        "DURATION" => "時長最長",
        _ => "",
    };
    if !mapped.is_empty() {
        if let Some(pair) = pairs.iter_mut().find(|(k, _)| *k == "sort") {
            if r.sort != default_sort || matches!(section, "" | "recent") {
                pair.1 = mapped.into()
            }
        } else {
            pairs.push(("sort", mapped.into()))
        }
    }
    if tags.is_empty()
        && !pairs
            .iter()
            .any(|(k, _)| matches!(*k, "genre" | "query" | "sort"))
    {
        pairs.push(("sort", "最新上市".into()))
    }
    if r.page > 1 {
        pairs.push(("page", r.page.to_string()))
    }
    pairs.extend(tags.into_iter().map(|tag| ("tags[]", tag.to_string())));
    let mut query = form_urlencoded::Serializer::new(String::new());
    query.extend_pairs(pairs);
    format!("/search?{}", query.finish())
}

fn missav(r: &Request<'_>) -> Option<String> {
    let section = r.section.trim();
    let category = r.category.trim();
    let mut search = false;
    let mut path = if !r.query.is_empty() {
        let folder = match r.scope {
            "TAG" => "genres",
            "AUTHOR" => "actresses",
            _ => {
                search = true;
                "search"
            }
        };
        format!("/{folder}/{}", segment(r.query))
    } else if !category.is_empty() {
        format!(
            "/{}",
            category
                .trim_matches('/')
                .split('/')
                .map(segment)
                .collect::<Vec<_>>()
                .join("/")
        )
    } else {
        match section {
            "popular" => return Some(paged("/new?sort=monthly_views".into(), r.page)),
            "today-hot" | "weekly-hot" | "monthly-hot" => {
                return Some(paged(format!("/{section}"), r.page))
            }
            "" => "/new".into(),
            _ if section.contains(['?', '#']) => return None,
            _ => format!("/{}", section.trim_matches('/')),
        }
    };
    let sort = match r.sort {
        "NEWEST" if search => "released_at",
        "VIEWS" => "views",
        "VIEWS_TODAY" => "today_views",
        "VIEWS_WEEK" => "weekly_views",
        "VIEWS_MONTH" => "monthly_views",
        "LIKES" => "saved",
        "POPULAR" if search => "today_views",
        "POPULAR" => "monthly_views",
        _ => "",
    };
    if !sort.is_empty() {
        path.push_str(&format!("?sort={sort}"))
    }
    Some(paged(path, r.page))
}

fn tag_term(raw: &str) -> Option<String> {
    let cleaned = raw
        .trim()
        .strip_prefix('-')
        .unwrap_or(raw.trim())
        .trim()
        .replace('"', "");
    let bare = cleaned
        .split_once(':')
        .map_or(cleaned.as_str(), |(_, suffix)| suffix)
        .trim();
    let term = pattern!(r"[_\-\s]+").replace_all(bare, " ");
    let term = term.trim();
    if term.is_empty() {
        None
    } else if term.contains(' ') {
        Some(format!("\"{term}\""))
    } else {
        Some(term.to_owned())
    }
}

fn r34v(r: &Request<'_>) -> String {
    let section = r.section.trim();
    let mut seen = HashSet::new();
    let tags: Vec<_> = r
        .tags
        .iter()
        .filter_map(|tag| tag_term(tag))
        .filter(|s| s.is_ascii() && seen.insert(s.to_ascii_lowercase()))
        .collect();
    let mut sort = r.sort;
    let mut search = false;
    let mut single = false;
    let mut path = if !r.query.is_empty() {
        if r.scope == "AUTHOR" || (matches!(r.scope, "TAG" | "CHARACTER") && tags.is_empty()) {
            let folder = if r.scope == "AUTHOR" {
                "models"
            } else {
                "tags"
            };
            let lower = r.query.to_lowercase();
            let slug = pattern!(r"\s+").replace_all(&lower, "-");
            format!("/{folder}/{}/", segment(&slug))
        } else {
            search = true;
            let mut term = if r.scope == "ALL" {
                r.query.to_owned()
            } else {
                tag_term(r.query).unwrap_or_else(|| r.query.into())
            };
            if !tags.is_empty() {
                let existing: HashSet<_> = pattern!(r#"(?:[^\s"]|"[^"]*")+"#)
                    .find_iter(&term)
                    .map(|m| m.as_str().to_ascii_lowercase())
                    .collect();
                for tag in &tags {
                    if !existing.contains(&tag.to_ascii_lowercase()) {
                        term.push(' ');
                        term.push_str(tag);
                    }
                }
            }
            format!("/search/{}/", segment(&term))
        }
    } else if !r.category.trim().is_empty() {
        format!("/categories/{}/", segment(r.category.trim()))
    } else if let Some(channel) = section.strip_prefix("channel:") {
        format!("/channels/{}/", segment(channel.trim()))
    } else if matches!(section, "foryou" | "for-you") {
        single = true;
        "/for-you/".into()
    } else if !tags.is_empty() {
        search = true;
        if matches!(sort, "DEFAULT" | "RELEVANCE") {
            sort = match section {
                "popular" | "most-popular" => "VIEWS",
                "rated" | "top-rated" => "RATING",
                _ => "NEWEST",
            }
        }
        format!("/search/{}/", segment(&tags.join(" ")))
    } else {
        match section {
            "popular" | "most-popular" => "/most-popular/",
            "rated" | "top-rated" => "/top-rated/",
            _ => "/latest-updates/",
        }
        .into()
    };
    if !single && r.page > 1 {
        path.push_str(&format!("{}/", r.page))
    }
    let order = match sort {
        "NEWEST" if search => "post_date",
        "VIEWS" => "video_viewed",
        "VIEWS_TODAY" => "video_viewed_today",
        "VIEWS_WEEK" | "POPULAR" => "video_viewed_week",
        "VIEWS_MONTH" => "video_viewed_month",
        "LIKES" => "most_favourited",
        "RATING" => "rating",
        "DURATION" => "duration",
        "RANDOM" => "pseudo_rand",
        _ => "",
    };
    if !order.is_empty() {
        path.push_str(&format!("?sort_by={order}"))
    }
    path
}

fn authors(r: &Request<'_>) -> Vec<String> {
    let lower = r.query.to_lowercase();
    let slug = pattern!(r"[^a-z0-9_-]+").replace_all(&lower, "-");
    let slug = slug.trim_matches('-');
    if slug.is_empty() {
        return Vec::new();
    }
    let mut variants = vec![slug.to_owned()];
    if slug.contains('_') {
        variants.push(slug.replace('_', "-"))
    }
    let types: &[&str] = match r.section.trim().to_ascii_lowercase().as_str() {
        "model" => &["model", "pornstar"],
        "pornstar" => &["pornstar", "model"],
        "channels" => &["channels"],
        "users" => &["users"],
        _ => &["model", "pornstar", "channels", "users"],
    };
    let mut paths = Vec::new();
    for variant in variants {
        for suffix in ["/videos", ""] {
            for kind in types {
                paths.push(paged(format!("/{kind}/{variant}{suffix}"), r.page));
            }
        }
    }
    paths
}

fn pornhub(r: &Request<'_>) -> Option<String> {
    let category = r.category.trim();
    let code = match r.sort {
        "TRENDING" => "ht",
        "VIEWS" | "POPULAR" => "mv",
        "RATING" | "LIKES" => "tr",
        "DURATION" => "lg",
        _ => "",
    };
    let path = if !r.query.is_empty() {
        if r.scope == "AUTHOR" {
            if let Some(first) = authors(r).into_iter().next() {
                return Some(first);
            }
        }
        let mut url = format!("/video/search?search={}", encode(r.query));
        let order = match r.sort {
            "NEWEST" => "mr",
            "TRENDING" => "",
            _ => code,
        };
        if !order.is_empty() {
            url.push_str(&format!("&o={order}"))
        }
        let min = match r.min {
            30.. => 30,
            20.. => 20,
            10.. => 10,
            _ => 0,
        };
        let max = match r.max {
            1..=10 => 10,
            11..=20 => 20,
            21..=30 => 30,
            _ => 0,
        };
        if min > 0 {
            url.push_str(&format!("&min_duration={min}"))
        }
        if max > 0 && max >= min {
            url.push_str(&format!("&max_duration={max}"))
        }
        url
    } else if r.section == "playlist" && numbers_only(category) {
        format!("/playlist/{category}")
    } else if r.section == "special"
        && matches!(
            category,
            "described-video"
                | "hd"
                | "interactive"
                | "popularwithwomen"
                | "sfw"
                | "transgender"
                | "vr"
        )
    {
        format!("/{category}")
    } else if !category.is_empty() {
        if !category.is_ascii() && category.chars().all(char::is_numeric) {
            return None;
        }
        let (mut path, sep) = if numbers_only(category) {
            (format!("/video?c={category}"), '&')
        } else {
            (format!("/categories/{}", segment(category)), '?')
        };
        if !code.is_empty() {
            path.push_str(&format!("{sep}o={code}"))
        }
        path
    } else {
        let order = match r.section.trim() {
            "featured" => "ht",
            "mostviewed" => "mv",
            "toprated" => "tr",
            "longest" => "lg",
            _ if code.is_empty() => "cm",
            _ => code,
        };
        format!("/video?o={order}")
    };
    Some(paged(path, r.page))
}

fn rouvideo(r: &Request<'_>) -> Option<String> {
    let term = r.query;
    let path = if !term.is_empty() {
        if r.scope == "TAG" {
            if (16..=40).contains(&term.len()) && term.bytes().all(|b| b.is_ascii_alphanumeric()) {
                format!("/s/{term}")
            } else {
                format!("/v?tag={}", encode(term))
            }
        } else {
            format!("/search?q={}", encode(term))
        }
    } else if !r.category.trim().is_empty() {
        if r.section.trim() == "t" {
            format!("/t/{}", segment(r.category.trim()))
        } else {
            format!("/v?tag={}", encode(r.category.trim()))
        }
    } else {
        match r.section.trim() {
            "" => "/home".into(),
            s if s.contains(['?', '#']) => return None,
            s => format!("/{}", s.trim_matches('/')),
        }
    };
    Some(paged(path, r.page))
}

fn iwara(r: &Request<'_>, gallery: bool, limit: i32) -> String {
    let search = r.scope == "ALL" && !r.query.is_empty();
    let media = if gallery { "images" } else { "videos" };
    let endpoint = if search { "search" } else { media };
    let mut query = form_urlencoded::Serializer::new(String::new());
    query
        .append_pair("page", &(r.page - 1).to_string())
        .append_pair("limit", &limit.to_string());
    if search {
        query
            .append_pair("type", media)
            .append_pair("query", r.query);
    }
    let mut tags = Vec::new();
    if matches!(r.scope, "TAG" | "CHARACTER") && !r.query.is_empty() {
        tags.push(r.query)
    }
    tags.extend(
        r.tags
            .iter()
            .copied()
            .map(str::trim)
            .filter(|s| !s.is_empty()),
    );
    let mut seen = HashSet::new();
    tags.retain(|s| seen.insert(*s));
    if !tags.is_empty() {
        query.append_pair("tags", &tags.join(","));
    }
    if r.scope == "AUTHOR" && !r.query.is_empty() {
        query.append_pair("user", r.query);
    }
    if (1900..=2200).contains(&r.year) {
        let date = if (1..=12).contains(&r.month) {
            format!("{}-{:02}", r.year, r.month)
        } else {
            r.year.to_string()
        };
        query.append_pair("date", &date);
    }
    let sort = match r.section {
        "trending" => "TRENDING",
        "popular" => "POPULAR",
        "views" => "VIEWS",
        "liked" | "image-likes" => "LIKES",
        _ => r.sort,
    };
    if !search || !matches!(sort, "RELEVANCE" | "DEFAULT") {
        let sort = match sort {
            "TRENDING" => "trending",
            "POPULAR" => "popularity",
            "VIEWS" => "views",
            "LIKES" | "RATING" => "likes",
            _ => "date",
        };
        query.append_pair("sort", sort);
    }
    format!("/{endpoint}?{}", query.finish())
}

fn hohoj(r: &Request<'_>, category: &str, name: &str) -> Option<String> {
    let mut path = if r.query.is_empty() && !category.is_empty() {
        if !numbers_only(category) {
            return None;
        }
        let path = if r.section == "model" {
            "model"
        } else {
            "main_ctg"
        };
        format!("/{path}?id={category}&name={}", encode(name))
    } else {
        let mut pairs = Vec::new();
        if matches!(r.section, "uncensored" | "chinese" | "censored" | "europe") {
            pairs.push(format!("type={}", r.section))
        }
        if !r.query.is_empty() {
            pairs.push(format!("text={}", encode(r.query)))
        }
        if r.section == "latest" || (category.is_empty() && r.sort == "NEWEST") {
            pairs.push("order=latest".into())
        }
        if pairs.is_empty() {
            "/".into()
        } else {
            format!("/search?{}", pairs.join("&"))
        }
    };
    if r.page > 1 {
        let sep = if path.contains('?') { '&' } else { '?' };
        path.push_str(&format!("{sep}p={}", r.page));
    }
    Some(path)
}

fn section_path(kind: i32, r: &Request<'_>, section: &str) -> Option<String> {
    let page = if r.page > 1 {
        r.page.to_string()
    } else {
        String::new()
    };
    let has_query = !r.query.is_empty();
    Some(match kind {
        165 if has_query => format!("/search?q={}", encode(r.query)),
        165 if section == "latest" => "/catalog".into(),
        165 if numbers_only(section) => format!("/catalog/{section}"),
        166 if has_query => format!(
            "/search/{}----------{page}---.html",
            segment(r.query).replace('-', "%2D")
        ),
        166 if numbers_only(section) => {
            let suffix = if page.is_empty() {
                String::new()
            } else {
                format!("-{page}")
            };
            format!("/type/{section}{suffix}.html")
        }
        167 => {
            let mut path = if page.is_empty() {
                "/".into()
            } else {
                format!("/page/{page}/")
            };
            if has_query {
                path.push_str(&format!("?s={}", encode(r.query)))
            }
            path
        }
        168 => {
            if matches!(r.query, "." | "..") {
                return None;
            }
            let folder = if has_query {
                format!("search/{}", segment(r.query))
            } else if !section.is_empty() {
                section.into()
            } else {
                return None;
            };
            if page.is_empty() {
                format!("/{folder}/")
            } else {
                format!("/{folder}/{page}/")
            }
        }
        _ => return None,
    })
}

pub(super) fn resolve(kind: i32, mut reader: Reader<'_>) -> Option<Vec<u8>> {
    let mut r = Request {
        query: reader.text()?.trim(),
        section: reader.text()?,
        category: reader.text()?,
        scope: reader.text()?,
        sort: reader.text()?,
        page: reader.int()?.max(1),
        ..Request::default()
    };
    if matches!(kind, 154 | 157) {
        r.min = reader.int()?;
        r.max = reader.int()?;
    }
    if matches!(kind, 154 | 160) {
        r.year = reader.int()?;
        r.month = reader.int()?;
    }
    if matches!(kind, 154 | 156 | 160) {
        r.tags = reader.strings()?;
    }
    let path = match kind {
        154 => {
            r.brand = reader.text()?.trim();
            r.genre = reader.text()?.trim();
            hanime(&r, reader.int()? == 1, reader.text()?, reader.text()?)
        }
        155 => missav(&r)?,
        156 => r34v(&r),
        157 => pornhub(&r)?,
        158 => {
            reader.finish()?;
            let mut out = Vec::new();
            for path in authors(&r) {
                if out.len() + 4 + path.len() > MAX_BYTES {
                    return None;
                }
                put_text(&mut out, &path)
            }
            return Some(out);
        }
        159 => rouvideo(&r)?,
        160 => iwara(&r, reader.int()? == 1, reader.int()?),
        161 => paged(
            if r.query.is_empty() {
                "/".into()
            } else {
                format!("/?q={}", encode(r.query))
            },
            r.page,
        ),
        162 => hohoj(&r, reader.text()?, reader.text()?)?,
        163 => {
            let prefix = reader.text()?;
            let fallback = reader.text()?;
            let path = if !r.query.is_empty() {
                format!("/search?wd={}", encode(r.query))
            } else if !prefix.is_empty() && pattern!(r"^[A-Za-z0-9_-]{1,80}$").is_match(r.category)
            {
                format!("{prefix}{}", r.category)
            } else if !prefix.is_empty() || fallback.is_empty() {
                return None;
            } else {
                fallback.into()
            };
            paged(path, r.page)
        }
        164 => match (r.scope, r.query) {
            ("ALL", "") => "/".into(),
            ("ALL", term) => format!("/search/{}", segment(term)),
            ("TAG", term) if !term.is_empty() => {
                format!("/tag/{}", segment(&pattern!(r"\s+").replace_all(term, "-")))
            }
            _ => return None,
        },
        165 | 166 | 168 => section_path(kind, &r, reader.text()?)?,
        167 => section_path(kind, &r, "")?,
        _ => return None,
    };
    reader.finish()?;
    if !path.starts_with('/') || path.starts_with("//") || path.contains(['\\', '\n', '\r']) {
        return None;
    }
    let mut out = Vec::new();
    put_text(&mut out, &path);
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_int;

    #[test]
    fn public_search_routes_keep_query_and_path_encoding_distinct() {
        for (op, expected) in [
            (154, "/search?query=a+b%2Fc&page=2"),
            (155, "/search/a%20b%2Fc?page=2"),
            (156, "/search/a%20b%2Fc/2/"),
            (157, "/video/search?search=a+b%2Fc&page=2"),
            (158, "/model/a-b-c/videos?page=2"),
            (159, "/search?q=a+b%2Fc&page=2"),
            (160, "/search?page=1&limit=20&type=videos&query=a+b%2Fc"),
            (161, "/?q=a+b%2Fc&page=2"),
            (162, "/search?text=a+b%2Fc&p=2"),
            (163, "/search?wd=a+b%2Fc&page=2"),
            (164, "/search/a%20b%2Fc"),
            (165, "/search?q=a+b%2Fc"),
            (166, "/search/a%20b%2Fc----------2---.html"),
            (167, "/page/2/?s=a+b%2Fc"),
            (168, "/search/a%20b%2Fc/2/"),
        ] {
            let mut input = Vec::new();
            for s in ["a b/c", "", "", "ALL", "DEFAULT"] {
                put_text(&mut input, s)
            }
            put_int(&mut input, 2);
            if matches!(op, 154 | 157) {
                input.extend_from_slice(&[0; 8])
            }
            if matches!(op, 154 | 160) {
                input.extend_from_slice(&[0; 8])
            }
            if matches!(op, 154 | 156 | 160) {
                put_int(&mut input, 0)
            }
            match op {
                154 => input.extend_from_slice(&[0; 20]),
                160 => {
                    put_int(&mut input, 0);
                    put_int(&mut input, 20)
                }
                162 | 163 => input.extend_from_slice(&[0; 8]),
                165 | 166 | 168 => put_text(&mut input, ""),
                _ => (),
            }
            let output = resolve(op, Reader(&input)).unwrap();
            let mut reader = Reader(&output);
            assert_eq!(reader.text(), Some(expected), "operation {op}");
            if op != 158 {
                assert!(reader.finish().is_some());
            }
            input.pop();
            assert!(resolve(op, Reader(&input)).is_none());
        }
    }

    #[test]
    fn site_specific_search_grammar_and_filter_priority() {
        let mut r = Request {
            query: "a_b",
            section: "",
            scope: "TAG",
            sort: "VIEWS_WEEK",
            page: 1,
            tags: vec!["tag:A_B", "series:another-tag", "another_tag", "空"],
            ..Request::default()
        };
        assert_eq!(
            r34v(&r),
            "/search/%22a%20b%22%20%22another%20tag%22/?sort_by=video_viewed_week"
        );
        r.tags.clear();
        assert_eq!(r34v(&r), "/tags/a_b/?sort_by=video_viewed_week");
        r.scope = "ALL";
        r.min = 24;
        r.max = 25;
        assert_eq!(
            pornhub(&r).as_deref(),
            Some("/video/search?search=a_b&min_duration=20&max_duration=30")
        );
        r.query = "..";
        assert_eq!(
            missav(&r).as_deref(),
            Some("/search/%2E%2E?sort=weekly_views")
        );
        assert!(section_path(168, &r, "latest").is_none());
        r.query = "tag";
        r.scope = "TAG";
        r.tags = vec![" tag ", "other"];
        r.year = 2025;
        r.month = 5;
        assert_eq!(
            iwara(&r, true, 20),
            "/images?page=0&limit=20&tags=tag%2Cother&date=2025-05&sort=date"
        );
        r.year = 0;
        r.month = 0;
        r.min = 0;
        r.max = 0;
        r.sort = "DEFAULT";
        r.page = 3;
        assert_eq!(
            hanime(&r, false, "", ""),
            "/search?page=3&tags%5B%5D=tag&tags%5B%5D=other"
        );
    }
}
