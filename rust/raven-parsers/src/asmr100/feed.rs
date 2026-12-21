use crate::{put_int, put_text, wire::Reader};
use serde_json::json;
use std::collections::HashSet;

fn clean(raw: &str) -> Option<String> {
    let value = super::clean(raw).replace('$', "");
    let value = value.trim();
    (!value.is_empty()).then(|| value.to_owned())
}

fn scope(query: &str, scope: &str) -> Option<(String, Option<String>)> {
    if query.is_empty() {
        return Some((String::new(), None));
    }
    let lower = query.to_ascii_lowercase();
    let inner = |prefix: &str| {
        lower
            .starts_with(prefix)
            .then(|| query.get(prefix.len()..)?.strip_suffix('$'))
            .flatten()
    };
    let mut fallback = None;
    let primary = match scope {
        "TAG" => {
            let text = inner("$tag:")
                .filter(|value| !value.contains('$'))
                .unwrap_or(query);
            format!("$tag:{}$", clean(text)?)
        }
        "AUTHOR" if inner("$va:").is_some() || inner("$circle:").is_some() => query.to_owned(),
        "AUTHOR" if lower.starts_with("va:") => format!("$va:{}$", clean(&query[3..])?),
        "AUTHOR" if lower.starts_with("circle:") => format!("$circle:{}$", clean(&query[7..])?),
        "AUTHOR" => {
            let value = clean(query)?;
            fallback = Some(format!("$circle:{value}$"));
            format!("$va:{value}$")
        }
        _ => {
            clean(query)?;
            if scope == "ALL"
                && ["$tag:", "$va:", "$circle:"]
                    .into_iter()
                    .filter_map(inner)
                    .any(|x| !x.contains('$') && clean(x).is_none())
            {
                return None;
            }
            query.to_owned()
        }
    };
    Some((primary, fallback))
}

fn order(sort: &str, section: &str) -> (&'static str, &'static str) {
    let effective = if sort != "DEFAULT" {
        sort
    } else {
        match section {
            "popular" | "all-ages" | "r15" | "binaural" | "ear-cleaning" | "whisper" => "POPULAR",
            "top-rated" => "RATING",
            "random" => "RANDOM",
            "recommender" | "recommend" => "TRENDING",
            _ => sort,
        }
    };
    let key = match effective {
        "POPULAR" | "VIEWS" | "VIEWS_TODAY" | "VIEWS_WEEK" | "VIEWS_MONTH" => "dl_count",
        "RATING" => "rate_average_2dp",
        "TRENDING" => "rate_count",
        "LIKES" => "review_count",
        "DURATION" => "duration",
        "OLDEST" => return ("release", "asc"),
        "RANDOM" => "betterRandom",
        _ if section == "recent" => "create_date",
        _ => "release",
    };
    (key, "desc")
}

fn filters(r: &mut Reader<'_>, category: &str, recommend: bool) -> Option<Vec<String>> {
    let language = r.text()?;
    let mut values = Vec::new();
    let initial = match category {
        "chinese" if language == "ALL" => Some("$lang:CHI$"),
        "all-ages" => Some("$age:general$"),
        "r15" => Some("$age:r15$"),
        "r18" => Some("$age:adult$"),
        "binaural" => Some("$tag:バイノーラル/ダミヘ$"),
        "ear-cleaning" => Some("$tag:耳かき$"),
        "whisper" => Some("$tag:ささやき$"),
        _ => None,
    };
    if let Some(token) = initial {
        values.push(token.to_owned());
    }
    match language {
        "CHINESE" => values.push("$lang:CHI$".into()),
        "JAPANESE" => values.push("$lang:JPN$".into()),
        "CHINESE_AND_JAPANESE" => values.push("$-lang:ENG$".into()),
        "ALL" => {}
        _ => return None,
    }
    for s in r.strings()?.into_iter().filter_map(clean) {
        values.push(format!("$tag:{s}$"));
    }
    let exclude = r.strings()?;
    if !recommend {
        for tag in exclude {
            let tag = tag.trim();
            if let Some(s) = clean(tag.strip_prefix('-').unwrap_or(tag)) {
                values.push(format!("$-tag:{s}$"));
            }
        }
    }
    if let Some(brand) = clean(r.text()?) {
        values.push(format!("$circle:{brand}$"));
    }
    for key in ["duration", "-duration"] {
        let minutes = r.int()?;
        if minutes > 0 {
            values.push(format!("${key}:{minutes}m$"));
        }
    }
    let rating = r.int()?;
    if (1..=5).contains(&rating) {
        values.push(format!("$rate:{rating}$"));
    }
    let mut seen = HashSet::new();
    values.retain(|s| seen.insert(s.clone()));
    Some(values)
}

// Return only relative catalogue paths. The verified origin and user ID stay with the host.
pub fn plan(input: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(input);
    let section = r.text()?;
    let category = r.text()?;
    let sort = r.text()?;
    let page = r.int()?.max(1);
    let size = r.int()?.clamp(1, 100);
    let seed = r.int()?.clamp(1, 999_999);
    let raw = r.text()?.trim();
    let search_scope = r.text()?;
    let subtitle = section == "subtitled" || category == "subtitled";
    let recommend = matches!(section, "recommender" | "recommend");
    let tokens = filters(&mut r, category, recommend)?;
    r.finish()?;
    let Some((query, fallback)) = scope(raw, search_scope) else {
        return Some(0i32.to_be_bytes().to_vec());
    };
    let (order, direction) = order(sort, section);
    let keyword = |first: &str| {
        let s = std::iter::once(first)
            .filter(|s| !s.is_empty())
            .chain(tokens.iter().map(String::as_str))
            .collect::<Vec<_>>()
            .join(" ");
        if s.is_empty() {
            " ".to_owned()
        } else {
            s
        }
    };
    let mut out = Vec::new();
    if recommend {
        put_int(&mut out, if section == "recommender" { 2 } else { 3 });
        let body = json!({"keyword":keyword(&query),"page":page,"pageSize":size,"subtitle":i32::from(subtitle),
            "localSubtitledWorks":[],"withPlaylistStatus":[]});
        put_text(&mut out, &body.to_string());
    } else if raw.is_empty() && tokens.is_empty() {
        put_int(&mut out, 1);
        let mut url =
            format!("/api/works?order={order}&sort={direction}&page={page}&pageSize={size}");
        if subtitle {
            url.push_str("&subtitle=1");
        }
        if order == "betterRandom" {
            url.push_str(&format!("&seed={seed}"));
        }
        put_text(&mut out, &url);
    } else {
        put_int(&mut out, 4);
        for token in std::iter::once(query).chain(fallback) {
            let mut body = json!({"keyword":keyword(&token),"order":order,"sort":direction,"page":page,"pageSize":size,
                "subtitle":subtitle.then_some(1),"localSubtitledWorks":[],"includeTranslationWorks":true,"withPlaylistStatus":false});
            if order == "betterRandom" {
                body["seed"] = seed.into();
            }
            put_text(&mut out, &body.to_string());
        }
    }
    Some(out)
}

#[test]
fn scoped_queries_preserve_dsl() {
    assert!(scope("$tag:$", "ALL").is_none());
    assert_eq!(
        scope(" CV  A ", "AUTHOR"),
        Some(("$va:CV A$".into(), Some("$circle:CV A$".into())))
    );
    assert_eq!(scope("$TAG:声 优$", "TAG").unwrap().0, "$tag:声 优$");
    assert_eq!(order("DEFAULT", "ear-cleaning"), ("dl_count", "desc"));
    assert_eq!(order("OLDEST", "recent"), ("release", "asc"));
}
