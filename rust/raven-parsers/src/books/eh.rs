//! Only projected public text and numeric indices are accepted from the
//! existing access-checked DOM. Links, cookies, and archive tokens stay local.
use super::*;
use std::collections::HashSet;

static WIDTH: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?i)width\s*:\s*([0-9]+)px").unwrap());
static HEIGHT: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?i)height\s*:\s*([0-9]+)px").unwrap());
static PAGES: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)([\d,]+)\s+pages?").unwrap());
static NUMBER: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[0-9,]+").unwrap());
static RATING: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[0-9]+(?:\.[0-9]+)?").unwrap());

fn number(value: &str) -> Option<i64> {
    NUMBER.find(value)?.as_str().replace(',', "").parse().ok()
}

pub(super) fn comments(mut r: Reader<'_>) -> Option<Vec<u8>> {
    static TIME: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?i)Posted\s+on\s+(.+?)\s+by:").unwrap());
    static SCORE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[+-]?[0-9]+").unwrap());
    let mut out = Vec::new();
    for _ in 0..r.count()? {
        let position = r.int()?;
        let id = r.text()?;
        let raw = r.text()?;
        let username = r.text()?;
        let header = r.text()?;
        let score = r.text()?;
        let body = raw
            .replace("\\n", "\n")
            .split(['\n', '\r'])
            .map(catalog::clean)
            .filter(|s| !s.is_empty())
            .collect::<Vec<_>>()
            .join("\n");
        if body.is_empty() {
            continue;
        }
        let author = catalog::clean(if username.trim().is_empty() {
            header.split_once("by:").map_or("", |p| p.1)
        } else {
            username
        });
        let header = catalog::clean(header);
        let date = TIME
            .captures(&header)
            .and_then(|c| c.get(1))
            .map_or("", |m| m.as_str().trim());
        let id = id.strip_prefix("comment_").unwrap_or(id);
        let fallback = format!("c{position}");
        put_text(&mut out, if id.trim().is_empty() { &fallback } else { id });
        put_text(&mut out, if author.is_empty() { "匿名" } else { &author });
        put_text(&mut out, &body);
        put_text(&mut out, date);
        put_text(&mut out, SCORE.find(score).map_or("", |m| m.as_str()));
    }
    r.finish()?;
    Some(out)
}

#[test]
fn normalized_comments_keep_source_position_and_lines() {
    let mut data = Vec::new();
    put_int(&mut data, 1);
    put_int(&mut data, 3);
    for s in [
        "comment_",
        r"A \n B",
        "",
        "Posted on June 4 by: User",
        "score -9",
    ] {
        put_text(&mut data, s);
    }
    let bytes = comments(Reader(&data)).unwrap();
    let mut r = Reader(&bytes);
    for s in ["c3", "User", "A\nB", "June 4", "-9"] {
        assert_eq!(r.text(), Some(s));
    }
    assert_eq!(r.finish(), Some(()));
}

pub(super) fn detail(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let title = r.text()?;
    let alternate = r.text()?;
    let category = r.text()?;
    let rating_label = r.text()?;
    let rating_count = r.text()?;
    let fav_label = r.text()?;
    let last_preview = r.int()?;
    let mut info = std::collections::HashMap::new();
    for _ in 0..r.count()? {
        info.insert(r.text()?, r.text()?);
    }
    r.finish()?;
    let field = |name: &str| info.get(name).copied().unwrap_or_default();
    let favorites = if fav_label.trim().is_empty() {
        field("Favorited")
    } else {
        fav_label
    };
    if [favorites, rating_count, rating_label, field("Length")]
        .into_iter()
        .any(|v| v.chars().any(|c| !c.is_ascii() && c.is_numeric()))
    {
        return None;
    }
    let pages = number(field("Length"))
        .and_then(|v| i32::try_from(v).ok())
        .unwrap_or(last_preview);
    let rating = RATING.find(rating_label).map_or("", |v| v.as_str());
    let votes = number(rating_count)
        .and_then(|v| i32::try_from(v).ok())
        .unwrap_or(-1);
    let likes = number(favorites);
    let posted = field("Posted");
    let size = field("File Size");
    let mut parts: Vec<_> = [category, posted, size]
        .into_iter()
        .filter(|v| !v.is_empty())
        .collect();
    let likes_label;
    if let Some(n) = likes {
        likes_label = format!("{n} 次收藏");
        parts.push(&likes_label);
    }
    let mut lines = Vec::new();
    if !alternate.is_empty() && alternate != title {
        lines.push(alternate.to_owned());
    }
    if !parts.is_empty() {
        lines.push(parts.join(" · "));
    }
    let mut out = Vec::new();
    put_int(&mut out, pages);
    put_int(&mut out, votes);
    out.extend(likes.unwrap_or(-1).to_be_bytes());
    for text in [rating, field("Language"), posted, size, &lines.join("\n")] {
        put_text(&mut out, text);
    }
    Some(out)
}

fn dimension(value: &str, style: &str, re: &Regex) -> i32 {
    value
        .parse::<i32>()
        .ok()
        .filter(|n| *n > 0)
        .or_else(|| re.captures(style)?[1].parse().ok())
        .unwrap_or_default()
}

pub(super) fn listing(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let filter = r.strings()?;
    let mut out = Vec::new();
    let mut ids = HashSet::new();
    for i in 0..r.count()? {
        let id = r.text()?;
        let (width, height, style) = (r.text()?, r.text()?, r.text()?);
        let caption = r.text()?;
        let category = r.text()?;
        let languages = r.strings()?;
        let labels = r.strings()?;
        if !ids.insert(id) {
            continue;
        }
        let languages: Vec<_> = languages
            .iter()
            .map(|s| s.split_once(':').map_or(*s, |p| p.1).trim().to_lowercase())
            .filter(|s| !s.is_empty() && s != "translated")
            .collect();
        if !filter.is_empty() && !languages.iter().any(|s| filter.contains(&s.as_str())) {
            continue;
        }
        if !width.is_ascii() || !height.is_ascii() {
            return None;
        }
        // Android and desktop JVM regexes differ on Unicode decimal digits.
        // Only the actual page count matters, never digits in the title.
        let pages = match PAGES.captures(caption) {
            Some(m) if !m[1].is_ascii() => return None,
            Some(m) => m[1].replace(',', "").parse::<i32>().unwrap_or(-1),
            None => -1,
        };
        put_int(&mut out, i as i32);
        put_int(&mut out, dimension(width, style, &WIDTH));
        put_int(&mut out, dimension(height, style, &HEIGHT));
        put_int(&mut out, pages);
        put_text(
            &mut out,
            languages.first().map(String::as_str).unwrap_or_default(),
        );
        let mut seen = HashSet::new();
        let mut tags = Vec::new();
        for raw in labels {
            let raw = raw.trim();
            let (namespace, label) = match raw.split_once(':') {
                Some((ns, label)) if !ns.is_empty() => (ns.trim().to_lowercase(), label.trim()),
                _ => (String::new(), raw),
            };
            if label.is_empty() {
                continue;
            }
            let slug = if namespace.is_empty() {
                label.to_owned()
            } else {
                format!("{namespace}:{label}")
            };
            if seen.insert(slug.to_lowercase()) {
                tags.push((namespace, label));
            }
        }
        put_int(&mut out, tags.len() as i32);
        for (ns, label) in tags {
            put_text(&mut out, &ns);
            put_text(&mut out, label);
        }
        put_int(
            &mut out,
            (!category.is_empty()
                && !seen.contains(&format!("category:{}", category.to_lowercase())))
            .into(),
        );
    }
    r.finish()?;
    Some(out)
}

pub(super) fn taxonomy(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let labels = r.strings()?;
    r.finish()?;
    let mut tags = HashSet::new();
    let mut authors = HashSet::new();
    let mut out = Vec::new();
    for (i, label) in labels.into_iter().enumerate() {
        if !tags.insert(label) {
            continue;
        }
        let (ns, name) = label.split_once(':').unwrap_or(("", label));
        put_int(&mut out, i as i32);
        let role = match ns {
            "artist" | "group" if authors.insert(name) => 1,
            "character" => 2,
            _ => 0,
        };
        put_int(&mut out, role);
        put_text(&mut out, ns);
        put_text(&mut out, name);
    }
    Some(out)
}

pub(super) fn previews(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut seen = HashSet::new();
    let mut rows = Vec::new();
    for i in 0..r.count()? {
        let page = r.int()?;
        if seen.insert(page) {
            rows.push((page, i));
        }
    }
    r.finish()?;
    rows.sort_unstable();
    Some(indices(rows.into_iter().map(|row| row.1)))
}

#[cfg(test)]
mod tests {
    use super::*;
    fn strings(out: &mut Vec<u8>, values: &[&str]) {
        put_int(out, values.len() as i32);
        for value in values {
            put_text(out, value);
        }
    }
    #[test]
    fn detail_resolves_last_info_row_and_falls_back_to_preview_index() {
        let mut input = Vec::new();
        for text in [
            "Title",
            "Alternative",
            "Manga",
            "Score 4.75",
            "9,001 votes",
            "",
        ] {
            put_text(&mut input, text);
        }
        put_int(&mut input, 42);
        put_int(&mut input, 5);
        for text in [
            "File Size",
            "1 GiB",
            "Posted",
            "old",
            "Posted",
            "new",
            "Language",
            "EN",
            "Favorited",
            "3,000 times",
        ] {
            put_text(&mut input, text);
        }
        let bytes = detail(Reader(&input)).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(42));
        assert_eq!(r.int(), Some(9001));
        assert_eq!(r.long(), Some(3000));
        for text in [
            "4.75",
            "EN",
            "new",
            "1 GiB",
            "Alternative\nManga · new · 1 GiB · 3000 次收藏",
        ] {
            assert_eq!(r.text(), Some(text));
        }
        assert!(r.finish().is_some());
    }
    #[test]
    fn unicode_in_titles_does_not_discard_valid_listing_batches() {
        let list = |caption: &str| {
            let mut input = Vec::new();
            strings(&mut input, &[]);
            put_int(&mut input, 1);
            for field in ["7", "100", "200", "", caption, "Manga"] {
                put_text(&mut input, field);
            }
            strings(&mut input, &[]);
            strings(&mut input, &[]);
            listing(Reader(&input))
        };
        for (caption, count) in [
            ("卷① 第２章 Ⅲ 1,024 pages", 1024),
            ("第１２卷 1 PAGE", 1),
            ("Part ①", -1),
            ("② pages", -1),
            ("Part ４ 99999999999 pages", -1),
        ] {
            let bytes = list(caption).unwrap();
            let mut row = Reader(&bytes);
            for expected in [0, 100, 200, count] {
                assert_eq!(row.int(), Some(expected));
            }
        }
        // Never misread a mixed digit count as just its ASCII suffix.
        assert!(list("Part I １23 pages").is_none());
        assert!(list("Part I １２ pages").is_none());
    }

    #[test]
    fn filtering_keeps_first_row_before_language_selection() {
        let mut input = Vec::new();
        strings(&mut input, &["english"]);
        put_int(&mut input, 3);
        for (id, lang) in [("8", "Japanese"), ("8", "English"), ("10", "English")] {
            for field in [
                id,
                "100",
                "",
                "width:80px; height: 120px",
                "Book ③ 第１２卷 1,024 pages",
                "Manga",
            ] {
                put_text(&mut input, field);
            }
            strings(
                &mut input,
                &["language:translated", &format!("language:{lang}")],
            );
            strings(&mut input, &[" Artist : Alice ", "artist:ALICE", "Tag"]);
        }
        let bytes = listing(Reader(&input)).unwrap();
        let mut r = Reader(&bytes);
        for n in [2, 100, 120, 1024] {
            assert_eq!(r.int(), Some(n));
        }
        assert_eq!(r.text(), Some("english"));
        assert_eq!(r.int(), Some(2));
        for value in ["artist", "Alice", "", "Tag"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(1));
        assert!(r.finish().is_some());
    }
    #[test]
    fn detail_preserves_first_preview_and_one_author_per_name() {
        let mut input = Vec::new();
        strings(
            &mut input,
            &["artist:A", "group:A", "artist:A", "character:B"],
        );
        let bytes = taxonomy(Reader(&input)).unwrap();
        let mut r = Reader(&bytes);
        for (i, kind, ns, name) in [
            (0, 1, "artist", "A"),
            (1, 0, "group", "A"),
            (3, 2, "character", "B"),
        ] {
            assert_eq!(r.int(), Some(i));
            assert_eq!(r.int(), Some(kind));
            assert_eq!(r.text(), Some(ns));
            assert_eq!(r.text(), Some(name));
        }
        assert!(r.finish().is_some());
        input.clear();
        for n in [4, 5, 2, 5, 4] {
            put_int(&mut input, n);
        }
        assert_eq!(previews(Reader(&input)), Some(indices([1, 3, 0])));
    }
}
