use crate::{
    put_int, put_text,
    wire::{indices, Reader},
};
use regex::Regex;
use std::collections::{HashMap, HashSet};
use std::sync::LazyLock;

fn token(raw: &str) -> String {
    static NON_WORD: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[^\p{L}\p{N}]+").unwrap());
    NON_WORD
        .replace_all(&raw.trim().to_lowercase(), "")
        .into_owned()
}

fn limit(r: &mut Reader<'_>) -> Option<usize> {
    usize::try_from(r.int()?).ok()
}
fn double(r: &mut Reader<'_>) -> Option<f64> {
    let v = f64::from_bits(r.long()? as u64);
    v.is_finite().then_some(v)
}
fn len(s: &str) -> usize {
    s.encode_utf16().count()
}

fn weights<'a>(r: &mut Reader<'a>) -> Option<HashMap<&'a str, (f64, &'a str)>> {
    (0..r.count()?)
        .map(|_| Some((r.text()?, (double(r)?, r.text()?))))
        .collect()
}

fn smart(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let limit = limit(&mut r)?;
    let mut authors = HashMap::new();
    let mut seen = HashSet::new();
    for _ in 0..r.count()? {
        seen.insert(r.text()?);
        let name = token(r.text()?);
        if len(&name) >= 2 {
            *authors.entry(name).or_insert(0usize) += 1;
        }
    }
    let weights = weights(&mut r)?;
    let mut ranked = Vec::new();
    for index in 0..r.count()? {
        let id = r.text()?;
        let raw_author = r.text()?;
        let tags = r.strings()?;
        if !seen.insert(id) {
            continue;
        }
        let mut unique = HashSet::new();
        let mut labels = Vec::new();
        let mut score = 0.;
        for key in tags {
            if !unique.insert(key) {
                continue;
            }
            if let Some(&(weight, label)) = weights.get(key) {
                score += 2.0 * weight;
                labels.push((weight, label));
            }
        }
        let hits = authors.get(&token(raw_author)).copied().unwrap_or(0);
        score += 3.2 * hits as f64;
        if score <= 0. {
            continue;
        }
        labels.sort_by(|a, b| b.0.total_cmp(&a.0));
        let mut used = HashSet::new();
        let matched: Vec<_> = labels
            .into_iter()
            .map(|(_, label)| label)
            .filter(|label| used.insert(*label))
            .take(3)
            .collect();
        ranked.push((index, score, hits > 0, matched));
    }
    r.finish()?;
    ranked.sort_by(|a, b| b.1.total_cmp(&a.1));
    let mut out = Vec::new();
    for (index, score, author, matched) in ranked.into_iter().take(limit) {
        put_int(&mut out, index as i32);
        out.extend(score.to_be_bytes());
        put_int(&mut out, i32::from(author));
        put_int(&mut out, matched.len() as i32);
        for label in matched {
            if label.len() > crate::MAX_BYTES - out.len().min(crate::MAX_BYTES) {
                return None;
            }
            put_text(&mut out, label);
        }
    }
    Some(out)
}

struct Title {
    compact: String,
    tokens: HashSet<String>,
    length: usize,
}

impl Title {
    fn query(raw: &str) -> String {
        static NOISE: LazyLock<[Regex; 4]> = LazyLock::new(|| {
            [
            r"\[[^\]]*\]|\([^)]*\)|【[^】]*】|（[^）]*）",
            r"(?i)(?:第\s*\d+\s*[话話章卷集回部期]|(?:ch|chapter|ep|episode|vol|volume|part)\.?\s*\d+|\b\d+\s*[p页頁]\b)",
            r"[|｜/／\-—–_:：]+",
            r"\s+",
        ].map(|p| Regex::new(p).unwrap())
        });
        let mut stripped = raw.to_owned();
        for pattern in NOISE.iter() {
            if let std::borrow::Cow::Owned(result) = pattern.replace_all(&stripped, " ") {
                stripped = result;
            }
        }
        let core = if len(stripped.trim()) < 2 {
            raw.trim()
        } else {
            stripped.trim()
        };
        let mut units = 0;
        core.chars()
            .take_while(|c| {
                units += c.len_utf16();
                units <= 32
            })
            .collect::<String>()
            .trim_end()
            .to_owned()
    }

    fn new(raw: &str) -> Self {
        static OTHER: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[^\p{L}\p{N}]+").unwrap());
        let lowered = Self::query(raw).to_lowercase();
        let text = OTHER.replace_all(&lowered, " ");
        let text = text.trim();
        let compact = text.replace(' ', "");
        let mut tokens: HashSet<_> = text
            .split(' ')
            .filter(|s| len(s) >= 2)
            .map(str::to_owned)
            .collect();
        for (a, b) in compact.chars().zip(compact.chars().skip(1)) {
            if !a.is_ascii_alphanumeric() || !b.is_ascii() {
                tokens.insert(format!("{a}{b}"));
            }
        }
        Self {
            compact,
            tokens,
            length: len(text),
        }
    }

    fn similarity(&self, other: &Title) -> f64 {
        if self.length < 2 || other.length < 2 {
            return 0.;
        }
        if self.compact == other.compact {
            return 1.;
        }
        if len(&self.compact) >= 3 && other.compact.contains(&self.compact) {
            return 0.85;
        }
        if len(&other.compact) >= 3 && self.compact.contains(&other.compact) {
            return 0.8;
        }
        let shared = self.tokens.intersection(&other.tokens).count();
        if shared == 0 {
            return 0.;
        }
        shared as f64 / (self.tokens.len() + other.tokens.len() - shared) as f64
    }
}

fn similar(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let limit = limit(&mut r)?;
    let source = r.text()?;
    let site = source.split_once(':').map_or("", |(s, _)| s);
    let media_id = r.text()?;
    let title = Title::new(r.text()?);
    let authors: HashSet<_> = r
        .strings()?
        .into_iter()
        .map(token)
        .filter(|s| len(s) >= 2)
        .collect();
    let tags: HashSet<_> = r.strings()?.into_iter().collect();
    let low: HashSet<_> = r.strings()?.into_iter().collect();
    let weights = weights(&mut r)?;
    let mut seen = HashSet::new();
    let mut ranked = Vec::new();
    for i in 0..r.count()? {
        let key = r.text()?;
        let raw_title = r.text()?;
        let author = token(r.text()?);
        let keys = r.strings()?;
        let author_hint = r.int()? != 0;
        let title_hint = r.int()? != 0;
        let (candidate_site, id) = key.split_once(':')?;
        if key == source
            || id == media_id && (site.is_empty() || candidate_site == site)
            || !seen.insert(key)
        {
            continue;
        }
        let lower = raw_title.to_lowercase();
        let same_author = author_hint
            || authors.contains(&author)
            || authors.iter().any(|a| len(a) >= 3 && lower.contains(a));
        let similarity = title.similarity(&Title::new(raw_title));
        let same_title = similarity >= if title_hint { 0.35 } else { 0.55 };
        let mut used = HashSet::new();
        let mut tag_score = 0.;
        for tag in keys {
            if !used.insert(tag) {
                continue;
            }
            let liked = weights.get(tag).map_or(0., |(w, _)| w * 1.8);
            let shared = if tags.contains(tag) { 2.2 } else { 0. };
            tag_score += (liked + shared) * if low.contains(tag) { 0.25 } else { 1. };
        }
        let tier = if same_author {
            3
        } else if same_title {
            2
        } else {
            i32::from(tag_score > 0.)
        };
        let score = tag_score + similarity * 4.0 + if same_author { 10. } else { 0. };
        ranked.push((tier, score, i));
    }
    r.finish()?;
    ranked.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| b.1.total_cmp(&a.1)));
    Some(indices(ranked.into_iter().take(limit).map(|(_, _, i)| i)))
}

struct Tag {
    key: String,
    signal: f64,
    label_len: usize,
}

pub(crate) fn bare_tag(raw: &str) -> String {
    static SPACES: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[ \t\n\r\x0B\x0C_]+").unwrap());
    SPACES.replace_all(&raw.to_lowercase(), " ").into_owned()
}

fn tag(r: &mut Reader<'_>, low: &HashSet<&str>) -> Option<Tag> {
    let ns = r.text()?.trim().to_lowercase();
    let slug = r.text()?.trim();
    let label = r.text()?;
    let raw = if slug.is_empty() { label.trim() } else { slug };
    let bare = bare_tag(raw);
    let (bucket, weight) = match ns.as_str() {
        "language" | "lang" => ("language", 0.22),
        "category" | "reclass" | "rows" => ("meta", 0.22),
        "artist" | "author" | "group" | "circle" => ("creator", 1.35),
        "character" => ("character", 1.25),
        "parody" | "series" => ("series", 1.25),
        "female" | "male" | "tag" | "" => ("tag", 1.0),
        "mixed" | "other" => ("tag", 0.85),
        name => (name, 0.85),
    };
    Some(Tag {
        key: if bare.is_empty() {
            String::new()
        } else {
            format!("{bucket}:{bare}")
        },
        signal: if low.contains(bare.as_str()) {
            0.22
        } else {
            weight
        },
        label_len: len(label),
    })
}

#[derive(Default)]
struct Weight {
    source: (usize, usize),
    label_len: usize,
    score: f64,
    count: i32,
    latest: i64,
}

fn profile(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let limit = limit(&mut r)?;
    let now = r.long()?;
    let low: HashSet<_> = r.strings()?.into_iter().collect();
    let mut keys = HashMap::new();
    let mut rows = Vec::new();
    for work in 0..r.count()? {
        let liked = r.long()?;
        let days = now.wrapping_sub(liked).max(0) as f64 / 86_400_000.;
        let decay = (-std::f64::consts::LN_2 * days / 45.).exp().max(0.1);
        let mut used = HashSet::new();
        for index in 0..r.count()? {
            let tag = tag(&mut r, &low)?;
            if tag.key.is_empty() {
                continue;
            }
            let slot = *keys.entry(tag.key).or_insert_with(|| {
                rows.push(Weight::default());
                rows.len() - 1
            });
            if !used.insert(slot) {
                continue;
            }
            let row = &mut rows[slot];
            if row.count == 0
                || liked > row.latest
                || (liked == row.latest && tag.label_len > row.label_len)
            {
                row.source = (work, index);
                row.label_len = tag.label_len;
            }
            row.latest = row.latest.max(liked);
            row.score += tag.signal * decay;
            row.count += 1;
        }
    }
    r.finish()?;
    rows.sort_by(|a, b| {
        b.score
            .total_cmp(&a.score)
            .then(b.count.cmp(&a.count))
            .then(b.latest.cmp(&a.latest))
    });
    let max = rows.first().map_or(1., |row| row.score);
    let mut out = Vec::new();
    for row in rows.into_iter().take(limit) {
        put_int(&mut out, row.source.0 as i32);
        put_int(&mut out, row.source.1 as i32);
        out.extend(row.score.to_be_bytes());
        out.extend(((row.score / max) as f32).to_be_bytes());
        put_int(&mut out, row.count);
        out.extend(row.latest.to_be_bytes());
    }
    Some(out)
}

fn prioritize(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let limit = limit(&mut r)?;
    let low: HashSet<_> = r.strings()?.into_iter().collect();
    let weights = weights(&mut r)?;
    let mut seen = HashSet::new();
    let mut ranked = Vec::new();
    for index in 0..r.count()? {
        let tag = tag(&mut r, &low)?;
        let score = tag.signal + weights.get(tag.key.as_str()).map_or(0., |(w, _)| w * 2.5);
        if !tag.key.is_empty() && seen.insert(tag.key) {
            ranked.push((index, score));
        }
    }
    r.finish()?;
    ranked.sort_by(|a, b| b.1.total_cmp(&a.1));
    Some(indices(ranked.into_iter().take(limit).map(|(i, _)| i)))
}

// Keep the first occurrence of each work, but retain all the matching queries
// for ranking. Source 0 is the plugin's own list, 1 and 2 are author and title.
fn related(mut reader: Reader<'_>) -> Option<Vec<u8>> {
    let current = reader.text()?;
    let expected_id = reader.text()?;
    let groups = reader.count()?;
    if groups < 3 {
        return None;
    }
    let mut first = HashMap::new();
    let mut merged = Vec::new();
    let mut evidence = Vec::new();
    let mut offset = 0usize;
    for group in 0..groups {
        let count = reader.count()?;
        let budget = match group {
            0 => count,
            1 => 12,
            _ => 10,
        };
        let mut seen = HashSet::new();
        let mut keys = Vec::new();
        for index in 0..count {
            let key = reader.text()?;
            let id = reader.text()?;
            if index >= budget || (group != 0 && (key == current || id == expected_id)) {
                continue;
            }
            let item = *first.entry(key).or_insert_with(|| {
                merged.push(offset + index);
                offset + index
            });
            if group > 0 && seen.insert(item) {
                keys.push(item);
            }
        }
        if group > 0 {
            evidence.extend(indices(keys));
        }
        offset += count;
    }
    reader.finish()?;
    let mut out = indices(merged);
    out.extend(evidence);
    Some(out)
}

// Group the search inputs by effective scope and query. A single result may
// provide evidence for more than one signal when a site only supports ALL.
fn discovery(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let author = r.text()?.trim();
    let title = Title::query(r.text()?);
    let author_scope = r.int().filter(|v| matches!(v, 0 | 1))?;
    let tag_scope = r.int().filter(|v| matches!(v, 0 | 1))? * 2;
    let tags = r.strings()?;
    r.finish()?;
    let mut requests = Vec::new();
    let mut slots = Vec::new();
    let mut seen = HashMap::new();
    let mut record = |scope: i32, query: &str, enabled: bool| {
        let index = if enabled {
            *seen.entry((scope, query.to_owned())).or_insert_with(|| {
                let index = requests.len() as i32;
                requests.push((scope, query.to_owned()));
                index
            })
        } else {
            -1
        };
        put_int(&mut slots, index);
    };
    record(author_scope, author, len(author) >= 2);
    record(
        0,
        &title,
        len(&title) >= 2 && title.to_lowercase() != author.to_lowercase(),
    );
    for tag in tags {
        record(tag_scope, tag, !tag.is_empty());
    }
    let mut result = Vec::new();
    put_int(&mut result, requests.len() as i32);
    for (scope, query) in requests {
        put_int(&mut result, scope);
        put_text(&mut result, &query);
    }
    result.extend(slots);
    Some(result)
}

pub fn run(kind: i32, input: &[u8]) -> Option<Vec<u8>> {
    match kind {
        22 => smart(Reader(input)),
        23 => similar(Reader(input)),
        24 => profile(Reader(input)),
        25 => prioritize(Reader(input)),
        94 => related(Reader(input)),
        95 => discovery(Reader(input)),
        _ => None,
    }
}

#[test]
fn discovery_merges_duplicate_scopes_without_losing_signals() {
    let mut bytes = Vec::new();
    put_text(&mut bytes, " Artist ");
    put_text(&mut bytes, "[Group] Artist Vol.2");
    for i in [0, 0, 2] {
        put_int(&mut bytes, i);
    }
    put_text(&mut bytes, "Artist");
    put_text(&mut bytes, "");
    let plan = discovery(Reader(&bytes)).unwrap();
    let mut reader = Reader(&plan);
    assert_eq!(reader.int(), Some(1));
    assert_eq!(reader.int(), Some(0));
    assert_eq!(reader.text(), Some("Artist"));
    for i in [0, -1, 0, -1] {
        assert_eq!(reader.int(), Some(i));
    }
    assert!(reader.finish().is_some());
    assert!(discovery(Reader(&bytes[..bytes.len() - 1])).is_none());
    let prefix = "a".repeat(31);
    assert_eq!(Title::query(&format!("{prefix}𠮷")), prefix);
}

#[test]
fn similarities_preserve_cjk_and_chapter_boundaries() {
    let a = Title::new("[group] 旅人记 第3章");
    assert_eq!(a.similarity(&Title::new("旅人记 第9章")), 1.);
    assert_eq!(a.similarity(&Title::new("新旅人记")), 0.85);
    assert!(a.similarity(&Title::new("旅人歌")) > 0.);
    assert_eq!(a.similarity(&Title::new("unrelated")), 0.);
    assert!(smart(Reader(&[0; 5])).is_none());
    assert!(similar(Reader(&[0; 5])).is_none());
}
