//! The host supplies display facets. Keep encounter order for both menu fields and values.
use super::space;
use crate::{
    put_int, put_text,
    wire::{indices, Reader},
};
use std::collections::{HashMap, HashSet};

#[derive(Default)]
struct Frequency<'a> {
    // count and first occurrence, used for the stable tie-break
    values: HashMap<&'a str, (usize, usize)>,
}

impl<'a> Frequency<'a> {
    fn add(&mut self, value: &'a str) {
        if value.trim_matches(space).is_empty() || value.encode_utf16().take(33).count() > 32 {
            return;
        }
        let position = self.values.len();
        self.values.entry(value).or_insert((0, position)).0 += 1;
    }

    fn ranked(self, size: usize) -> Vec<&'a str> {
        let mut entries: Vec<_> = self
            .values
            .into_iter()
            .filter(|(_, (count, _))| (2..size).contains(count))
            .map(|(s, (n, i))| (std::cmp::Reverse(n), i, s))
            .collect();
        if entries.len() > 12 {
            entries.select_nth_unstable(12);
            entries.truncate(12);
        }
        entries.sort_unstable();
        entries.into_iter().map(|(_, _, s)| s).collect()
    }
}

pub(super) fn choices(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let size = r.count()?;
    let mut fields = HashMap::<&str, (usize, Vec<&str>)>::new();
    let mut order = Vec::new();
    let mut creators = Frequency::default();
    let mut tags = Frequency::default();
    let mut distinct = HashSet::new();
    for _ in 0..size {
        for _ in 0..r.count()? {
            let name = r.text()?;
            let value = r.text()?;
            let (n, values) = fields.entry(name).or_insert_with(|| {
                order.push(name);
                (0, Vec::new())
            });
            *n += 1;
            if values.len() < 24 && !values.contains(&value) {
                values.push(value);
            }
        }
        creators.add(r.text()?);
        distinct.clear();
        for _ in 0..r.count()? {
            let tag = r.text()?;
            if distinct.insert(tag) {
                tags.add(tag);
            }
        }
    }
    r.finish()?;
    let mut menu = Vec::new();
    for name in order {
        let (count, values) = fields.remove(name)?;
        if count < size || values.len() > 1 {
            menu.push((name, values));
            if menu.len() == 10 {
                break;
            }
        }
    }
    for (key, values) in [
        ("常见标签", tags.ranked(size)),
        ("创作者", creators.ranked(size)),
    ] {
        if !values.is_empty() {
            menu.push((key, values));
        }
    }
    let mut out = Vec::new();
    put_int(&mut out, menu.len() as i32);
    for (name, values) in menu {
        put_text(&mut out, name);
        put_int(&mut out, values.len() as i32);
        for value in values {
            put_text(&mut out, value);
        }
    }
    Some(out)
}

// Kotlin contains(ignoreCase = true) compares characters, not expanded strings.
// In particular lowercasing a word as a whole changes final sigma contextually.
pub(crate) fn fold(raw: &str) -> String {
    raw.chars()
        .map(|c| {
            if c.is_ascii() {
                return c.to_ascii_lowercase();
            }
            let mut upper = c.to_uppercase();
            let first = upper.next().unwrap_or(c);
            let upper = if upper.next().is_some() { c } else { first };
            upper.to_lowercase().next().unwrap_or(upper)
        })
        .collect()
}

fn fields<'a>(r: &mut Reader<'a>) -> Option<Vec<(&'a str, &'a str)>> {
    (0..r.count()?)
        .map(|_| Some((r.text()?, r.text()?)))
        .collect()
}

pub(super) fn filter(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let selected = fields(&mut r)?;
    let words: Vec<_> = r.strings()?.into_iter().map(fold).collect();
    let mut matches = Vec::new();
    let mut values = Vec::new();
    for i in 0..r.count()? {
        let facets = fields(&mut r)?;
        let has_author = crate::wire::flag(&mut r)?;
        let author = r.text()?;
        let tags = r.strings()?;
        let eligible = selected.iter().all(|&(key, value)| match key {
            "创作者" => has_author && author == value,
            "常见标签" => tags.contains(&value),
            _ => facets.contains(&(key, value)),
        });
        if words.is_empty() {
            if eligible {
                matches.push(i);
            }
            continue;
        }
        let id = r.text()?;
        let extra = r.strings()?;
        if !eligible {
            continue;
        }
        let id = fold(id);
        values.clear();
        values.extend(
            std::iter::once(author)
                .chain(tags)
                .chain(extra)
                .chain(facets.iter().map(|f| f.1))
                .filter(|s| !s.is_empty())
                .map(fold),
        );
        if words
            .iter()
            .all(|word| word == &id || values.iter().any(|value| value.contains(word)))
        {
            matches.push(i);
        }
    }
    r.finish()?;
    Some(indices(matches))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::search::run;
    fn texts(out: &mut Vec<u8>, values: &[&str]) {
        put_int(out, values.len() as i32);
        for value in values {
            put_text(out, value);
        }
    }

    #[test]
    fn choices_count_each_tag_once_per_item_and_keep_encounter_order() {
        let mut data = Vec::new();
        put_int(&mut data, 4);
        for (creator, labels) in [
            ("A", &["B", "B", "C", "X", "X"][..]),
            ("A", &["C"]),
            ("B", &["B"]),
            ("", &[]),
        ] {
            put_int(&mut data, 1);
            put_text(&mut data, "same");
            put_text(&mut data, "all");
            put_text(&mut data, creator);
            texts(&mut data, labels);
        }
        let out = run(91, &data).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(2));
        assert_eq!(r.text(), Some("常见标签"));
        assert_eq!(r.strings(), Some(vec!["B", "C"]));
        assert_eq!(r.text(), Some("创作者"));
        assert_eq!(r.strings(), Some(vec!["A"]));
        assert!(r.finish().is_some());
        data.pop();
        assert!(run(91, &data).is_none());
    }

    #[test]
    fn all_words_may_match_different_fields_but_id_must_be_exact() {
        let mut data = Vec::new();
        put_int(&mut data, 1);
        put_text(&mut data, "常见标签");
        put_text(&mut data, "tag");
        texts(&mut data, &["42", "A", "Σ", "yellow"]);
        put_int(&mut data, 2);
        for id in ["42", "142"] {
            put_int(&mut data, 0);
            put_int(&mut data, 1);
            put_text(&mut data, "a");
            texts(&mut data, &["tag"]);
            put_text(&mut data, id);
            texts(&mut data, &["Yellow", "ς"]);
        }
        assert_eq!(run(92, &data), Some(indices([0])));
        data.push(0);
        assert!(run(92, &data).is_none());
    }

    #[test]
    fn empty_creator_filter_distinguishes_absent_author_from_empty_name() {
        let mut data = Vec::new();
        put_int(&mut data, 1);
        put_text(&mut data, "创作者");
        put_text(&mut data, "");
        texts(&mut data, &[]);
        put_int(&mut data, 2);
        // Item 0: author == null
        put_int(&mut data, 0);
        put_int(&mut data, 0);
        put_text(&mut data, "");
        texts(&mut data, &[]);
        // Item 1: author == AuthorRef(name = "")
        put_int(&mut data, 0);
        put_int(&mut data, 1);
        put_text(&mut data, "");
        texts(&mut data, &[]);
        assert_eq!(run(92, &data), Some(indices([1])));
    }
}
