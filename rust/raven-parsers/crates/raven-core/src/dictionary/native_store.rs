//! Resident community tag index shared by ops 76..=79.
//!
//! The community EhTagTranslation pack carries 40,000+ rows. Keeping the normalized
//! index inside the native core frees the JVM heap: Kotlin keeps only the custom
//! layer and asks this store for translations, prefix suggestions and reverse lookups.

use crate::put_int;
use crate::put_text;
use crate::wire::Reader;
use std::collections::{HashMap, HashSet};
use std::sync::{LazyLock, RwLock};

/// Creator namespaces carry artist names, not reusable tag translations.
/// Mirrors `CREATOR_NAMESPACES` in `TagDictionaryLayers.kt`.
const CREATOR_NAMESPACES: [&str; 4] = ["artist", "group", "circle", "studio"];

/// Resident row ceiling. A larger pack is truncated instead of growing without bound.
const MAX_ENTRIES: usize = 200_000;

/// Upper bound for one suggestion request.
const MAX_SUGGESTIONS: usize = 1024;

/// One community tag row, already normalized on load.
#[derive(Clone, Debug)]
struct NativeEntry {
    /// Normalized namespace (trimmed, lowercased); empty for bare rows.
    ns: String,
    /// Normalized bare slug (separators folded to spaces, lowercased).
    bare: String,
    /// Trimmed Chinese name.
    zh: String,
    /// Normalized Chinese key used by the reverse index.
    zh_key: String,
}

/// ASCII whitespace, exactly what the app's `\s` expression collapses.
fn is_ascii_space(ch: char) -> bool {
    matches!(ch, ' ' | '\t' | '\n' | '\u{0b}' | '\u{0c}' | '\r')
}

/// Normalizes a namespace string the way `TagSlugNormalizer.normalizeNamespace` does.
fn normalize_namespace(raw: &str) -> String {
    raw.trim().to_lowercase()
}

/// Normalizes a bare slug the way `TagSlugNormalizer.normalizeBareSlug` does:
/// strip one leading `-`, fold `_`/`-` and whitespace into single spaces, lowercase.
fn normalize_bare(raw: &str) -> String {
    let trimmed = raw.trim();
    let stripped = trimmed.strip_prefix('-').unwrap_or(trimmed).trim();
    let mut out = String::with_capacity(stripped.len());
    let mut gap = false;
    for ch in stripped.chars() {
        if ch == '_' || ch == '-' || is_ascii_space(ch) {
            gap = !out.is_empty();
        } else {
            if gap {
                out.push(' ');
                gap = false;
            }
            out.push(ch);
        }
    }
    out.to_lowercase()
}

/// Normalizes a Chinese key the way `TagSlugNormalizer.normalizeChineseKey` does:
/// collapse whitespace runs into single spaces, lowercase.
fn normalize_zh_key(raw: &str) -> String {
    let trimmed = raw.trim();
    let mut out = String::with_capacity(trimmed.len());
    let mut gap = false;
    for ch in trimmed.chars() {
        if is_ascii_space(ch) {
            gap = !out.is_empty();
        } else {
            if gap {
                out.push(' ');
                gap = false;
            }
            out.push(ch);
        }
    }
    out.to_lowercase()
}

/// Splits an optional leading `-` exclusion and a `namespace:` prefix from a raw slug,
/// exactly like `TagSlugNormalizer.splitNamespace`.
fn split_namespace(raw: &str) -> (String, &str) {
    let trimmed = raw.trim();
    let cleaned = trimmed.strip_prefix('-').unwrap_or(trimmed).trim();
    let Some(colon) = cleaned.find(':') else {
        return (String::new(), cleaned);
    };
    let ns = cleaned[..colon].trim().to_lowercase();
    let rest = cleaned[colon + 1..].trim();
    if ns.is_empty() || rest.is_empty() {
        return (String::new(), cleaned);
    }
    if !ns
        .chars()
        .all(|ch| ch.is_alphanumeric() || ch == '_' || ch == '-')
    {
        return (String::new(), cleaned);
    }
    (ns, rest)
}

/// Splits the trailing word from a bare slug, keeping the prefix with its separator.
fn split_last_word(bare: &str) -> (&str, &str) {
    match bare.rfind(' ') {
        Some(at) => (&bare[..at + 1], &bare[at + 1..]),
        None => ("", bare),
    }
}

/// Drops the last [count] characters of a word.
fn drop_tail(word: &str, count: usize) -> String {
    let total = word.chars().count();
    word.chars().take(total.saturating_sub(count)).collect()
}

/// Singular variants of a bare slug, like `TagSlugNormalizer.singularCandidates`.
fn singular_candidates(bare: &str) -> Vec<String> {
    let (prefix, word) = split_last_word(bare);
    let length = word.chars().count();
    if length <= 3 || word.ends_with("ss") || word.ends_with("us") {
        return Vec::new();
    }
    let mut out = Vec::with_capacity(2);
    if word.ends_with("ies") && length > 4 {
        out.push(format!("{prefix}{}y", drop_tail(word, 3)));
    }
    if (word.ends_with("ches")
        || word.ends_with("shes")
        || word.ends_with("xes")
        || word.ends_with("zes"))
        && length > 4
    {
        out.push(format!("{prefix}{}", drop_tail(word, 2)));
    }
    if word.ends_with('s') && !word.ends_with("is") {
        out.push(format!("{prefix}{}", drop_tail(word, 1)));
    }
    out
}

/// Plural variants of a bare slug, like `TagSlugNormalizer.pluralCandidates`.
fn plural_candidates(bare: &str) -> Vec<String> {
    let (prefix, word) = split_last_word(bare);
    let length = word.chars().count();
    if length <= 2 || word.ends_with('s') {
        return Vec::new();
    }
    let mut out = vec![format!("{prefix}{word}s")];
    if word.ends_with("ch") || word.ends_with("sh") || word.ends_with('x') || word.ends_with('z') {
        out.push(format!("{prefix}{word}es"));
    }
    out
}

/// Lookup candidates for one bare slug: exact match, singular variants, plural variants.
fn lookup_candidates(bare: &str) -> Vec<String> {
    let mut out = vec![bare.to_string()];
    for variant in singular_candidates(bare)
        .into_iter()
        .chain(plural_candidates(bare))
    {
        if !out.contains(&variant) {
            out.push(variant);
        }
    }
    out
}

/// Rank categories for suggestions, in strict priority order.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
enum MatchRank {
    Exact,
    SlugPrefix,
    ZhPrefix,
    Contains,
}

/// Process-wide community dictionary store shared by all ops.
struct NativeDictionaryStore {
    /// Rows in insertion order.
    entries: Vec<NativeEntry>,
    /// Namespace -> bare slug -> row index.
    by_key: HashMap<String, HashMap<String, usize>>,
    /// Bare fallback -> row index. Explicit bare rows win over namespaced fallbacks.
    by_bare: HashMap<String, usize>,
    /// First character buckets over bare slugs and Chinese keys.
    prefix_buckets: HashMap<char, Vec<usize>>,
    /// Chinese key -> row indices (reverse index, creator namespaces excluded).
    reverse_zh: HashMap<String, Vec<usize>>,
}

impl NativeDictionaryStore {
    fn new() -> Self {
        NativeDictionaryStore {
            entries: Vec::new(),
            by_key: HashMap::new(),
            by_bare: HashMap::new(),
            prefix_buckets: HashMap::new(),
            reverse_zh: HashMap::new(),
        }
    }

    fn clear(&mut self) {
        self.entries.clear();
        self.by_key.clear();
        self.by_bare.clear();
        self.prefix_buckets.clear();
        self.reverse_zh.clear();
    }

    /// Clears then bulk-loads rows in one pass (op 76 sub 1 = replace).
    fn replace(&mut self, rows: impl Iterator<Item = (String, String, String)>) {
        self.clear();
        self.append(rows);
    }

    /// Appends rows to the store, overwriting rows with the same `(namespace, bare)` key.
    fn append(&mut self, rows: impl Iterator<Item = (String, String, String)>) {
        for (ns, raw_slug, zh) in rows {
            if self.entries.len() >= MAX_ENTRIES {
                break;
            }
            let zh = zh.trim();
            if zh.is_empty() {
                continue;
            }
            let (embedded_ns, bare_raw) = split_namespace(&raw_slug);
            let explicit_ns = normalize_namespace(&ns);
            let effective_ns = if explicit_ns.is_empty() {
                embedded_ns
            } else {
                explicit_ns
            };
            let bare = normalize_bare(bare_raw);
            if bare.is_empty() {
                continue;
            }
            let zh_key = normalize_zh_key(zh);
            let creator = is_creator_namespace(&effective_ns);
            if let Some(&existing) = self
                .by_key
                .get(&effective_ns)
                .and_then(|bucket| bucket.get(&bare))
            {
                self.overwrite(
                    existing,
                    effective_ns,
                    bare,
                    zh.to_string(),
                    zh_key,
                    creator,
                );
                continue;
            }
            let index = self.entries.len();
            self.entries.push(NativeEntry {
                ns: effective_ns.clone(),
                bare: bare.clone(),
                zh: zh.to_string(),
                zh_key: zh_key.clone(),
            });
            self.by_key
                .entry(effective_ns.clone())
                .or_default()
                .insert(bare.clone(), index);
            if effective_ns.is_empty() {
                self.by_bare.insert(bare.clone(), index);
            } else if !creator {
                // Namespaced rows only fill a bare gap; explicit bare rows keep priority.
                self.by_bare.entry(bare.clone()).or_insert(index);
            }
            self.index_buckets(index, &bare, &zh_key);
            if !creator {
                self.reverse_zh.entry(zh_key).or_default().push(index);
            }
        }
    }

    /// Replaces one row in place and moves it between the reverse index buckets.
    fn overwrite(
        &mut self,
        index: usize,
        ns: String,
        bare: String,
        zh: String,
        zh_key: String,
        creator: bool,
    ) {
        let previous = self.entries[index].zh_key.clone();
        self.entries[index] = NativeEntry {
            ns,
            bare: bare.clone(),
            zh,
            zh_key: zh_key.clone(),
        };
        if previous == zh_key {
            return;
        }
        let mut empty = false;
        if let Some(rows) = self.reverse_zh.get_mut(&previous) {
            rows.retain(|row| *row != index);
            empty = rows.is_empty();
        }
        if empty {
            self.reverse_zh.remove(&previous);
        }
        if !creator {
            self.reverse_zh
                .entry(zh_key.clone())
                .or_default()
                .push(index);
        }
        if let Some(first) = zh_key.chars().next() {
            self.prefix_buckets.entry(first).or_default().push(index);
        }
    }

    /// Adds one row to the first character buckets of its slug and Chinese key.
    fn index_buckets(&mut self, index: usize, bare: &str, zh_key: &str) {
        let bare_first = bare.chars().next();
        let zh_first = zh_key.chars().next();
        if let Some(first) = bare_first {
            self.prefix_buckets.entry(first).or_default().push(index);
        }
        if let Some(first) = zh_first {
            if Some(first) != bare_first {
                self.prefix_buckets.entry(first).or_default().push(index);
            }
        }
    }

    fn size(&self) -> usize {
        self.entries.len()
    }

    /// Looks up one `(namespace, raw_slug)` pair and returns the Chinese translation.
    fn translate(&self, ns: &str, raw_slug: &str) -> Option<&str> {
        let (embedded_ns, bare_raw) = split_namespace(raw_slug);
        let bare = normalize_bare(bare_raw);
        if bare.is_empty() {
            return None;
        }
        let explicit_ns = normalize_namespace(ns);
        let effective_ns = if explicit_ns.is_empty() {
            embedded_ns
        } else {
            explicit_ns
        };
        let candidates = lookup_candidates(&bare);
        if !effective_ns.is_empty() {
            if let Some(bucket) = self.by_key.get(&effective_ns) {
                for candidate in &candidates {
                    if let Some(&index) = bucket.get(candidate) {
                        return Some(self.entries[index].zh.as_str());
                    }
                }
            }
        }
        for candidate in &candidates {
            if let Some(&index) = self.by_bare.get(candidate) {
                return Some(self.entries[index].zh.as_str());
            }
        }
        None
    }

    /// Produces prefix suggestions ranked `EXACT > SLUG_PREFIX > ZH_PREFIX > CONTAINS`.
    fn suggest(&self, raw_query: &str, limit: usize) -> Vec<(String, String, String)> {
        if limit == 0 {
            return Vec::new();
        }
        let (ns_filter, bare_raw) = split_namespace(raw_query);
        let needle = normalize_bare(bare_raw);
        if needle.is_empty() {
            return Vec::new();
        }
        let contains_cap = (limit * 8).max(64);
        let mut buckets: [Vec<usize>; 4] = [Vec::new(), Vec::new(), Vec::new(), Vec::new()];
        let mut seen: HashSet<usize> = HashSet::new();

        // The first character buckets hold every row that can match by prefix.
        if let Some(first) = needle.chars().next() {
            if let Some(candidates) = self.prefix_buckets.get(&first) {
                for &index in candidates {
                    let Some(rank) = rank_of(&self.entries[index], &ns_filter, &needle) else {
                        continue;
                    };
                    if seen.insert(index) {
                        push_rank(&mut buckets, rank, index);
                    }
                }
            }
        }
        // Rows whose first character differs can only match by containment.
        if buckets[0].len() + buckets[1].len() + buckets[2].len() < limit {
            for (index, entry) in self.entries.iter().enumerate() {
                if seen.contains(&index) || buckets[3].len() >= contains_cap {
                    continue;
                }
                if !ns_filter.is_empty() && entry.ns != ns_filter {
                    continue;
                }
                if entry.bare.contains(&needle) || entry.zh_key.contains(&needle) {
                    seen.insert(index);
                    buckets[3].push(index);
                }
            }
        }

        let mut out: Vec<(String, String, String)> = Vec::with_capacity(limit);
        for bucket in &mut buckets {
            bucket.sort_by(|&left, &right| {
                let first = &self.entries[left];
                let second = &self.entries[right];
                first
                    .bare
                    .encode_utf16()
                    .count()
                    .cmp(&second.bare.encode_utf16().count())
                    .then_with(|| first.bare.cmp(&second.bare))
            });
            for &index in bucket.iter() {
                if out.len() >= limit {
                    return out;
                }
                let entry = &self.entries[index];
                out.push((entry.ns.clone(), entry.bare.clone(), entry.zh.clone()));
            }
        }
        out
    }

    /// Reverse Chinese -> English slugs (op 79 sub 1).
    fn canonical_english_slugs(&self, term: &str) -> Vec<String> {
        let key = normalize_zh_key(term);
        if key.is_empty() {
            return Vec::new();
        }
        let Some(rows) = self.reverse_zh.get(&key) else {
            return Vec::new();
        };
        let mut seen: HashSet<&str> = HashSet::new();
        let mut out = Vec::with_capacity(rows.len());
        for &index in rows {
            let bare = self.entries[index].bare.as_str();
            if seen.insert(bare) {
                out.push(bare.to_string());
            }
        }
        out
    }
}

/// Creator namespaces hold artist names, not reusable tag translations.
fn is_creator_namespace(ns: &str) -> bool {
    CREATOR_NAMESPACES.contains(&ns)
}

/// Ranks one row against the suggestion needle.
fn rank_of(entry: &NativeEntry, ns_filter: &str, needle: &str) -> Option<MatchRank> {
    if !ns_filter.is_empty() && entry.ns != ns_filter {
        return None;
    }
    if entry.bare == needle || entry.zh_key == needle {
        Some(MatchRank::Exact)
    } else if entry.bare.starts_with(needle) {
        Some(MatchRank::SlugPrefix)
    } else if entry.zh_key.starts_with(needle) {
        Some(MatchRank::ZhPrefix)
    } else if entry.bare.contains(needle) || entry.zh_key.contains(needle) {
        Some(MatchRank::Contains)
    } else {
        None
    }
}

/// Files one row under its rank bucket.
fn push_rank(buckets: &mut [Vec<usize>; 4], rank: MatchRank, index: usize) {
    match rank {
        MatchRank::Exact => buckets[0].push(index),
        MatchRank::SlugPrefix => buckets[1].push(index),
        MatchRank::ZhPrefix => buckets[2].push(index),
        MatchRank::Contains => buckets[3].push(index),
    }
}

/// Returns the global store, initializing it on first access.
fn store() -> &'static RwLock<NativeDictionaryStore> {
    static STORE: LazyLock<RwLock<NativeDictionaryStore>> =
        LazyLock::new(|| RwLock::new(NativeDictionaryStore::new()));
    &STORE
}

/// Op 76: batch load/append/reset the community layer.
/// Sub 0 = clear, sub 1 = replace, sub 2 = append batch of (ns, raw_slug, zh).
pub fn community_index(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let sub = r.int()?;
    let mut out = Vec::new();
    let count = match sub {
        0 => {
            store().write().ok()?.clear();
            0usize
        }
        1 | 2 => {
            let rows = read_rows(r)?;
            let mut guard = store().write().ok()?;
            if sub == 1 {
                guard.replace(rows.into_iter());
            } else {
                guard.append(rows.into_iter());
            }
            guard.size()
        }
        _ => return None,
    };
    put_int(&mut out, count as i32);
    Some(out)
}

/// Op 77: batch translate `(ns, raw_slug)` -> same-length optional zh list.
pub fn translate_batch(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let count = r.count()?;
    let mut queries = Vec::with_capacity(count);
    for _ in 0..count {
        let ns = r.text()?.to_string();
        let raw_slug = crate::text::simplify(r.text()?);
        queries.push((ns, raw_slug));
    }
    let guard = store().read().ok()?;
    let mut out = Vec::new();
    put_int(&mut out, count as i32);
    for (ns, raw_slug) in queries {
        match guard.translate(&ns, &raw_slug) {
            Some(zh) => {
                put_int(&mut out, 1);
                put_text(&mut out, zh);
            }
            None => put_int(&mut out, 0),
        }
    }
    Some(out)
}

/// Op 78: prefix suggestion query ranked `EXACT > SLUG_PREFIX > ZH_PREFIX > CONTAINS`.
pub fn prefix_suggestion(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let raw_query = crate::text::simplify(r.text()?);
    let limit = r.int()?;
    if !(0..=MAX_SUGGESTIONS as i32).contains(&limit) {
        return None;
    }
    let guard = store().read().ok()?;
    let results = guard.suggest(&raw_query, limit as usize);
    let mut out = Vec::new();
    put_int(&mut out, results.len() as i32);
    for (ns, slug, zh) in results {
        put_text(&mut out, &ns);
        put_text(&mut out, &slug);
        put_text(&mut out, &zh);
    }
    Some(out)
}

/// Op 79: reverse Chinese -> English slugs / stats.
/// Sub 0 = size, sub 1 = canonical_english_slugs(term).
pub fn reverse_english(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let sub = r.int()?;
    let mut out = Vec::new();
    match sub {
        0 => {
            let guard = store().read().ok()?;
            put_int(&mut out, guard.size() as i32);
        }
        1 => {
            let term = crate::text::simplify(r.text()?);
            let guard = store().read().ok()?;
            let slugs = guard.canonical_english_slugs(&term);
            put_int(&mut out, slugs.len() as i32);
            for slug in slugs {
                put_text(&mut out, &slug);
            }
        }
        _ => return None,
    }
    Some(out)
}

/// Reads batch rows of `(namespace, raw_slug, chinese_name)`.
fn read_rows(r: &mut Reader<'_>) -> Option<Vec<(String, String, String)>> {
    let count = r.count()?;
    let mut rows = Vec::with_capacity(count);
    for _ in 0..count {
        let ns = r.text()?.to_string();
        let raw_slug = crate::text::simplify(r.text()?);
        let zh = crate::text::simplify(r.text()?);
        rows.push((ns, raw_slug, zh));
    }
    Some(rows)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::dictionary::run;
    use std::sync::Mutex;

    /// The resident store is process-wide, so the tests that touch it run one after another.
    static TEST_LOCK: Mutex<()> = Mutex::new(());

    fn reset() {
        let mut packet = Vec::new();
        put_int(&mut packet, 0);
        run(76, &packet).unwrap();
    }

    fn load(rows: &[(&str, &str, &str)]) -> i32 {
        let mut packet = Vec::new();
        put_int(&mut packet, 2);
        put_int(&mut packet, rows.len() as i32);
        for (ns, slug, zh) in rows {
            put_text(&mut packet, ns);
            put_text(&mut packet, slug);
            put_text(&mut packet, zh);
        }
        let out = run(76, &packet).unwrap();
        let mut r = Reader(&out);
        r.int().unwrap()
    }

    fn translate(queries: &[(&str, &str)]) -> Vec<Option<String>> {
        let mut packet = Vec::new();
        put_int(&mut packet, queries.len() as i32);
        for (ns, slug) in queries {
            put_text(&mut packet, ns);
            put_text(&mut packet, slug);
        }
        let out = run(77, &packet).unwrap();
        let mut r = Reader(&out);
        let count = r.int().unwrap() as usize;
        assert_eq!(count, queries.len());
        let mut values = Vec::with_capacity(count);
        for _ in 0..count {
            if r.int().unwrap() == 1 {
                values.push(Some(r.text().unwrap().to_string()));
            } else {
                values.push(None);
            }
        }
        assert_eq!(r.finish(), Some(()));
        values
    }

    fn suggest(query: &str, limit: i32) -> Vec<(String, String)> {
        let mut packet = Vec::new();
        put_text(&mut packet, query);
        put_int(&mut packet, limit);
        let out = run(78, &packet).unwrap();
        let mut r = Reader(&out);
        let count = r.int().unwrap() as usize;
        let mut values = Vec::with_capacity(count);
        for _ in 0..count {
            let _ns = r.text().unwrap();
            let slug = r.text().unwrap().to_string();
            let _zh = r.text().unwrap();
            values.push((_ns.to_string(), slug));
        }
        assert_eq!(r.finish(), Some(()));
        values
    }

    fn reverse(term: &str) -> Vec<String> {
        let mut packet = Vec::new();
        put_int(&mut packet, 1);
        put_text(&mut packet, term);
        let out = run(79, &packet).unwrap();
        let mut r = Reader(&out);
        let count = r.int().unwrap() as usize;
        let mut values = Vec::with_capacity(count);
        for _ in 0..count {
            values.push(r.text().unwrap().to_string());
        }
        assert_eq!(r.finish(), Some(()));
        values
    }

    fn size() -> i32 {
        let mut packet = Vec::new();
        put_int(&mut packet, 0);
        let out = run(79, &packet).unwrap();
        let mut r = Reader(&out);
        r.int().unwrap()
    }

    #[test]
    fn loads_appends_replaces_and_clears() {
        let _guard = TEST_LOCK.lock().unwrap();
        reset();
        assert_eq!(
            load(&[
                ("", "big_breasts", "巨乳"),
                ("female", "stockings", "女式长袜")
            ]),
            2
        );
        assert_eq!(load(&[("", "fox", "狐狸")]), 3);
        assert_eq!(size(), 3);

        let mut packet = Vec::new();
        put_int(&mut packet, 1);
        put_int(&mut packet, 1);
        put_text(&mut packet, "");
        put_text(&mut packet, "elf");
        put_text(&mut packet, "精灵");
        let out = run(76, &packet).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(1));
        assert_eq!(size(), 1);

        let mut clear = Vec::new();
        put_int(&mut clear, 0);
        let out = run(76, &clear).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(0));
        assert_eq!(size(), 0);
    }

    #[test]
    fn resident_normalizes_traditional_rows_and_queries() {
        let _guard = TEST_LOCK.lock().unwrap();
        reset();
        load(&[("", "book", "畫冊"), ("", "漫畫", "漫畫")]);
        assert_eq!(translate(&[("", "漫画")]), [Some("漫画".into())]);
        assert_eq!(reverse("畫冊"), ["book"]);
        assert_eq!(suggest("冊", 1)[0].1, "book");
    }

    #[test]
    fn translates_with_tag_slug_normalization() {
        let _guard = TEST_LOCK.lock().unwrap();
        reset();
        load(&[
            ("", "Big_Breasts", "巨乳"),
            ("female", "Stockings", "女式长袜"),
            ("", "fox girl", "狐狸女孩"),
        ]);
        assert_eq!(
            translate(&[
                ("", "-big-breasts"),
                ("female", "stockings"),
                ("", "female:big_breasts"),
                ("", "FOX GIRL"),
                ("", "unknown tag"),
                ("artist", "big breasts"),
            ]),
            vec![
                Some("巨乳".into()),
                Some("女式长袜".into()),
                Some("巨乳".into()),
                Some("狐狸女孩".into()),
                None,
                // An explicit bare row answers every namespace, exactly like the JVM layer.
                Some("巨乳".into()),
            ]
        );
    }

    #[test]
    fn translates_with_singular_and_plural_inflections() {
        let _guard = TEST_LOCK.lock().unwrap();
        reset();
        load(&[("", "stockings", "长筒袜"), ("", "tentacles", "触手")]);
        assert_eq!(
            translate(&[("", "stocking"), ("", "tentacle"), ("", "stockings")]),
            vec![
                Some("长筒袜".into()),
                Some("触手".into()),
                Some("长筒袜".into())
            ]
        );
    }

    #[test]
    fn namespaced_rows_fall_back_to_bare_but_creator_namespaces_do_not() {
        let _guard = TEST_LOCK.lock().unwrap();
        reset();
        load(&[
            ("female", "stockings", "女式长袜"),
            ("artist", "reimu", "博丽灵梦"),
            ("", "reimu", "灵梦"),
        ]);
        // The namespaced row answers the bare query as long as no explicit bare row exists.
        assert_eq!(
            translate(&[("", "stockings")]),
            vec![Some("女式长袜".into())]
        );
        // An explicit bare row wins over the namespaced fallback.
        assert_eq!(translate(&[("", "reimu")]), vec![Some("灵梦".into())]);
        // Creator namespaces never leak into the bare fallback.
        reset();
        load(&[("artist", "reimu", "博丽灵梦")]);
        assert_eq!(
            translate(&[("", "reimu"), ("artist", "reimu")]),
            vec![None, Some("博丽灵梦".into())]
        );
    }

    #[test]
    fn suggests_in_priority_order() {
        let _guard = TEST_LOCK.lock().unwrap();
        reset();
        load(&[
            ("", "fox", "狐狸"),
            ("", "fox girl", "狐狸女孩"),
            ("", "red fox tail", "红狐狸尾巴"),
            ("", "another", "含狐其他"),
        ]);
        let slugs: Vec<String> = suggest("fox", 3)
            .into_iter()
            .map(|(_, slug)| slug)
            .collect();
        // EXACT (fox) then SLUG_PREFIX (fox girl) then CONTAINS (red fox tail)
        assert_eq!(slugs, vec!["fox", "fox girl", "red fox tail"]);

        // The Chinese name is matched by prefix as well.
        let zh: Vec<String> = suggest("狐狸女", 2)
            .into_iter()
            .map(|(_, slug)| slug)
            .collect();
        assert_eq!(zh, vec!["fox girl"]);

        // A namespace filter only keeps rows of that namespace.
        reset();
        load(&[("female", "fox", "母狐"), ("", "fox", "狐狸")]);
        let filtered: Vec<(String, String)> = suggest("female:fox", 5);
        assert_eq!(filtered, vec![("female".to_string(), "fox".to_string())]);
    }

    #[test]
    fn reverse_lookup_and_size() {
        let _guard = TEST_LOCK.lock().unwrap();
        reset();
        load(&[
            ("", "fox", "狐狸"),
            ("", "red_fox", "红狐狸"),
            ("female", "fox", "母狐"),
        ]);
        assert_eq!(size(), 3);
        assert_eq!(reverse("狐狸"), vec!["fox".to_string()]);
        // The same Chinese name under two namespaces keeps one canonical slug.
        assert_eq!(reverse("母狐"), vec!["fox".to_string()]);
        assert!(reverse("不存在").is_empty());
    }

    #[test]
    fn rejects_truncated_and_invalid_input() {
        // Truncated sub command
        assert!(run(76, &[0, 0, 0]).is_none());
        // Invalid sub command
        assert!(run(76, &[0, 0, 0, 99]).is_none());
        // Truncated row
        assert!(run(76, &[0, 0, 0, 1, 0, 0, 0, 2]).is_none());
        // Truncated translate
        assert!(run(77, &[0, 0, 0, 2, 0, 0, 0, 1]).is_none());
        // Truncated suggestion
        assert!(run(78, &[0, 0, 0, 3, 97]).is_none());
        // Truncated reverse
        assert!(run(79, &[0, 0, 0, 1]).is_none());
        // Invalid sub for reverse
        assert!(run(79, &[0, 0, 0, 5]).is_none());
        // Invalid UTF-8 in a row
        assert!(run(76, &[0, 0, 0, 2, 0, 0, 0, 1, 0, 0, 0, 1, 0xFF, 0, 0, 0]).is_none());
    }
}
