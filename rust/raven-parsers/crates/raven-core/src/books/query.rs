use super::*;
use std::collections::HashSet;

static TOKENS: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"-?(?:[^\s"]|"(?:[^"\\]|\\.)*")+"#).unwrap());
static SEP: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[_\s]+").unwrap());

fn tag(raw: &str, exclude: bool, nh: bool, namespaces: &[&str]) -> Option<String> {
    let raw = raw.trim();
    let raw = if exclude {
        raw.strip_prefix('-').unwrap_or(raw).trim()
    } else {
        raw
    };
    if raw.is_empty() {
        return None;
    }
    if !exclude && raw.contains('"') {
        return Some(raw.to_owned());
    }
    let mut namespace = String::new();
    let mut value = raw;
    if let Some((n, v)) = raw
        .split_once(':')
        .filter(|(n, v)| !n.is_empty() && !v.is_empty())
    {
        let name = n.trim().to_lowercase();
        if namespaces.contains(&name.as_str()) {
            namespace = name;
        }
        if nh || !namespace.is_empty() {
            value = v.trim();
        }
    }
    if nh && namespace.is_empty() {
        namespace.push_str("tag");
    }
    value = value
        .strip_prefix('"')
        .and_then(|s| s.strip_suffix('"'))
        .unwrap_or(value);
    let mut normalized = if nh {
        SEP.replace_all(value, " ").trim().to_owned()
    } else if exclude {
        SEP.replace_all(value.strip_suffix('$').unwrap_or(value).trim(), " ")
            .trim()
            .to_owned()
    } else {
        value.to_owned()
    };
    if normalized.is_empty() {
        return None;
    }
    if !nh && exclude {
        normalized.push('$');
    }
    let quote = normalized.contains(char::is_whitespace) || (!nh && normalized.contains(':'));
    let mut result = String::new();
    if exclude {
        result.push('-');
    }
    if !namespace.is_empty() {
        result.push_str(&namespace);
        result.push(':');
    }
    if quote {
        result.push('"');
    }
    result.push_str(&normalized);
    if quote {
        result.push('"');
    }
    Some(result)
}

// Descriptor namespaces and language selections are shared with the host.
struct Filters<'a> {
    namespaces: Vec<&'a str>,
    languages: Vec<&'a str>,
    include: Vec<&'a str>,
    exclude: Vec<&'a str>,
}

impl<'a> Filters<'a> {
    fn read(r: &mut Reader<'a>) -> Option<Self> {
        Some(Self {
            namespaces: r.strings()?,
            languages: r.strings()?,
            include: r.strings()?,
            exclude: r.strings()?,
        })
    }

    fn combined(self, base: &str, nh: bool, category: &str, min: i32, max: i32) -> String {
        let mut terms = Vec::new();
        let mut seen = HashSet::new();
        let mut push = |term: String| {
            if !term.is_empty() && seen.insert(term.clone()) {
                terms.push(term);
            }
        };
        if nh {
            push(base.to_owned());
            if !category.is_empty() {
                let term = match category {
                    "artist cg" | "artist-cg" | "artistcg" => "tag:artistcg".to_owned(),
                    "game cg" | "game-cg" | "gamecg" => "tag:gamecg".to_owned(),
                    "image set" | "image-set" | "imageset" => "tag:imageset".to_owned(),
                    "western" | "cosplay" => format!("tag:{category}"),
                    _ => format!("category:{category}"),
                };
                push(tag(&term, false, true, &self.namespaces).unwrap_or(term));
            }
        } else {
            for token in TOKENS.find_iter(base) {
                push(token.as_str().trim().to_owned());
            }
        }
        for term in self.languages {
            push(term.trim().to_owned());
        }
        for (raw_tags, neg) in [(self.include, false), (self.exclude, true)] {
            for raw in raw_tags {
                if let Some(value) = tag(raw, neg, nh, &self.namespaces) {
                    push(value);
                }
            }
        }
        if min > 0 {
            push(format!("pages:>={min}"));
        }
        if max > 0 {
            push(format!("pages:<={max}"));
        }
        terms.join(" ")
    }

    fn primary(&self, scope: &str, query: &str) -> Option<String> {
        let query = query.trim();
        if query.is_empty() {
            return Some(String::new());
        }
        let formatted =
            || tag(query, false, false, &self.namespaces).unwrap_or_else(|| query.to_owned());
        Some(match scope {
            "ALL" => query.to_owned(),
            "TAG" => formatted(),
            "AUTHOR" => {
                let lower = query.to_lowercase();
                if ["artist:", "group:", "uploader:"]
                    .iter()
                    .any(|ns| lower.starts_with(ns))
                {
                    formatted()
                } else {
                    format!("artist:\"{}\"", query.replace('"', "\\\""))
                }
            }
            "CHARACTER" => {
                let ns = query
                    .split_once(':')
                    .map(|p| p.0.trim().to_lowercase())
                    .unwrap_or_default();
                if self.namespaces.contains(&ns.as_str()) {
                    formatted()
                } else {
                    format!("character:{}", formatted())
                }
            }
            _ => return None,
        })
    }

    fn nhentai_primary(&self, scope: &str, query: &str) -> Option<String> {
        let raw = query.trim();
        if raw.is_empty() || scope == "ALL" {
            return Some(raw.to_owned());
        }
        let default = match scope {
            "AUTHOR" => "artist",
            "CHARACTER" => "character",
            "TAG" => "tag",
            _ => return None,
        };
        let normalize = |namespace: &str, value: &str| {
            if namespace == "tag" {
                SEP.replace_all(value, " ").trim().to_owned()
            } else {
                value.to_owned()
            }
        };
        let cleaned = raw.replace('"', "");
        let cleaned = cleaned.trim();
        if let Some((ns, value)) = cleaned
            .split_once(':')
            .filter(|(ns, value)| !ns.is_empty() && !value.is_empty())
        {
            let ns = ns.trim().to_lowercase();
            let value = normalize(&ns, value.trim());
            if self.namespaces.contains(&ns.as_str()) {
                return Some(if value.contains(char::is_whitespace) {
                    format!("{ns}:\"{value}\"")
                } else {
                    format!("{ns}:{value}")
                });
            }
            if matches!(ns.as_str(), "female" | "male") {
                return Some(format!("tag:\"{value}\""));
            }
        }
        Some(format!("{default}:\"{}\"", normalize(default, cleaned)))
    }
}

pub(super) fn nhentai_route(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let page = r.int()?.to_string();
    let query = r.text()?;
    let scope = r.text()?;
    let section = r.text()?;
    let category = r.text()?;
    let sort = r.text()?;
    let exclude_chinese = r.int()? != 0;
    let min = r.int()?;
    let max = r.int()?;
    let filters = Filters::read(&mut r)?;
    r.finish()?;
    if min < 0 || max < 0 || (max > 0 && min > max) {
        return None;
    }
    let popular = section.eq_ignore_ascii_case("popular");
    let week = section.eq_ignore_ascii_case("popular_week");
    let primary = filters.nhentai_primary(scope, query)?;
    let terms = filters.combined(&primary, true, category, min, max);
    if popular && terms.is_empty() {
        return Some(feeds::route(&["galleries", "popular"], &[]));
    }
    if terms.is_empty() && !week && !matches!(sort, "POPULAR" | "TRENDING") {
        return Some(feeds::route(&["galleries"], &[("page", &page)]));
    }
    let order = match sort {
        _ if week => "popular-week",
        _ if popular || sort == "TRENDING" => "popular-today",
        "POPULAR" => "popular",
        _ => "date",
    };
    let terms = if terms.is_empty() { "pages:>0" } else { &terms };
    // The second language stream replaces its query, so preserve its exact cache key.
    let route = if exclude_chinese {
        let filtered = format!("{terms} -language:chinese");
        feeds::route(
            &["search"],
            &[("sort", order), ("page", &page), ("query", &filtered)],
        )
    } else {
        feeds::route(
            &["search"],
            &[("query", terms), ("sort", order), ("page", &page)],
        )
    };
    Some(route)
}

pub fn combine(nh: bool, mut r: Reader<'_>) -> Option<Vec<u8>> {
    let base = r.text()?;
    let filters = Filters::read(&mut r)?;
    let (category, min, max) = if nh {
        (r.text()?, r.int()?, r.int()?)
    } else {
        ("", 0, 0)
    };
    r.finish()?;
    let mut out = Vec::new();
    put_text(&mut out, &filters.combined(base, nh, category, min, max));
    Some(out)
}

/// The host validates the original cursor and keeps it opaque. Only its search
/// term and whether it belongs to the default feed are needed to merge filters.
pub(super) fn gallery_route(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let section = r.text()?;
    let popular = r.int()? == 1;
    let cursor = r.int()? == 1;
    let root = r.int()? == 1;
    let prior = if r.int()? == 1 { Some(r.text()?) } else { None };
    let group = r.text()?;
    let category = r.int()?;
    let advanced = r.int()?;
    let query = r.text()?;
    let scope = r.text()?;
    let allow_exclusions = r.int()? == 1;
    let other_filters = r.int()? == 1;
    let min = r.int()?;
    let max = r.int()?;
    let rating = r.int()?;
    let mut filters = Filters::read(&mut r)?;
    r.finish()?;
    // Use the original typed errors for invalid filters.
    if min < 0
        || max < 0
        || (max > 0 && min > max)
        || !(0..=5).contains(&rating)
        || !(0..=1023).contains(&category)
        || (category == 0 && !(0..=1023).contains(&advanced))
    {
        return None;
    }

    let path = match section {
        _ if cursor => "",
        "toplist" => "toplist.php",
        "watched" => "watched",
        "favorites" => "favorites.php",
        _ if popular => "popular",
        _ => "",
    };
    let mut out = Vec::new();
    put_text(&mut out, path);
    let mut set = |name: &str, value: &str| {
        put_text(&mut out, name);
        put_text(&mut out, value);
    };
    if !cursor {
        if section == "toplist" {
            set("tl", "13");
        }
        if section == "favorites" && !group.is_empty() {
            set("favcat", group);
        }
        if category > 0 {
            set("f_cats", &(1023 ^ category).to_string());
        }
    }
    if !allow_exclusions || !path.is_empty() || !root {
        filters.exclude.clear();
    }
    let has_filters = other_filters || !filters.exclude.is_empty();
    let language = !filters.languages.is_empty();
    let primary = filters.primary(scope, query)?;
    let base = if primary.is_empty() {
        prior.unwrap_or_default()
    } else {
        &primary
    };
    let combined = filters.combined(base, false, "", 0, 0);
    if !combined.is_empty() || prior.is_some() || (!cursor && !primary.is_empty()) {
        set("f_search", &combined);
    }
    if language {
        set("f_sfl", "on");
    }
    if min > 0 {
        set("f_spf", &min.to_string());
    }
    if max > 0 {
        set("f_spt", &max.to_string());
    }
    if rating > 0 {
        set("f_sr", "on");
        set("f_srdd", &rating.to_string());
    }
    if category == 0 && advanced > 0 {
        set("f_cats", &(1023 ^ advanced).to_string());
    }
    if has_filters {
        set("advsearch", "1");
    }
    set("inline_set", "dm_l");
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn nhentai_scoped_terms_preserve_stream_cache_key_order() {
        let mut req = Vec::new();
        put_int(&mut req, 4);
        for value in [" blue_sky ", "TAG", "popular_week", "game cg", "NEWEST"] {
            put_text(&mut req, value);
        }
        for n in [1, 10, 0] {
            put_int(&mut req, n);
        }
        for group in [
            vec!["tag", "category", "artist"],
            vec!["language:japanese"],
            vec!["artist:a_b"],
            vec!["sun"],
        ] {
            put_int(&mut req, group.len() as i32);
            for value in group {
                put_text(&mut req, value);
            }
        }
        let terms = r#"tag:"blue sky" tag:gamecg language:japanese artist:"a b" -tag:sun pages:>=10 -language:chinese"#;
        assert_eq!(
            nhentai_route(Reader(&req)),
            Some(feeds::route(
                &["search"],
                &[("sort", "popular-week"), ("page", "4"), ("query", terms)]
            ))
        );
    }

    #[test]
    fn site_specific_search_terms() {
        assert_eq!(
            tag("artist:a$$", true, false, &["artist"]).as_deref(),
            Some("-artist:a$$")
        );
        for nh in [false, true] {
            let mut req = Vec::new();
            put_text(&mut req, r#"a "b c" a"#);
            for group in [
                vec!["artist", "category"],
                vec!["language:chinese"],
                vec!["artist:name_a", "a", "foo:b"],
                vec!["-artist:a_b", "-artist:a_b"],
            ] {
                put_int(&mut req, group.len() as i32);
                for value in group {
                    put_text(&mut req, value);
                }
            }
            if nh {
                put_text(&mut req, "comic");
                put_int(&mut req, 2);
                put_int(&mut req, 20);
            }
            let bytes = combine(nh, Reader(&req)).unwrap();
            let expected = if nh {
                r#"a "b c" a category:comic language:chinese artist:"name a" tag:a tag:b -artist:"a b" pages:>=2 pages:<=20"#
            } else {
                r#"a "b c" language:chinese artist:name_a "foo:b" -artist:"a b$""#
            };
            assert_eq!(Reader(&bytes).text(), Some(expected));
        }
    }
}
