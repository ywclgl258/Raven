//! Home, local catalog search and author fallback. Only indices into the caller's
//! snapshots are returned, so identifiers and account data need no persistent cache here.
use crate::{
    put_int, put_text,
    wire::{indices, Reader},
};
use std::collections::HashSet;

pub fn run(kind: i32, input: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(input);
    let result = match kind {
        35 => home(&mut r)?,
        36 => directory(&mut r)?,
        37 => {
            let page = r.int()?;
            let stage = r.text()?;
            let has_rows = r.int()? != 0;
            let total = r.long()?;
            let action = author(page, stage, has_rows || total != 0)?;
            let mut out = Vec::new();
            put_text(&mut out, action);
            out
        }
        38 => {
            let page = r.int()?;
            let rows = r.int()?;
            let count = r.int()?;
            let size = r.int()?;
            let current = r.int()?;
            let valid = page > 0
                && rows >= 0
                && count >= rows
                && size > 0
                && current == page
                && (rows > 0 || count == 0);
            let result = if valid {
                i32::from(i64::from(page) * i64::from(size) < i64::from(count))
            } else {
                -1
            };
            result.to_be_bytes().to_vec()
        }
        39 => {
            let source = r.text()?;
            let id = lookup(source, r.text()?);
            let mut out = super::response(id.is_some());
            if let Some(id) = id {
                put_int(&mut out, id);
            }
            out
        }
        _ => return None,
    };
    r.finish()?;
    Some(result)
}

fn lookup(source: &str, json: &str) -> Option<i32> {
    let root: serde_json::Value = serde_json::from_str(json).ok()?;
    let entry = root["works"].as_array()?.iter().find(|item| {
        item["source_id"]
            .as_str()
            .is_some_and(|id| id.eq_ignore_ascii_case(source))
    })?;
    match &entry["id"] {
        serde_json::Value::String(value) => value.parse().ok(),
        value => i32::try_from(value.as_i64()?).ok(),
    }
}

// A jump to an empty later page may just mean the author has few works.
// Only a second empty result on page one permits the alternate lookup.
fn author(page: i32, stage: &str, populated: bool) -> Option<&'static str> {
    if page < 1 {
        return None;
    }
    Some(match stage {
        "primary" if populated => "rememberPrimary",
        "primary" if page > 1 => "probeFirst",
        "primary" => "tryCircle",
        "probe" if !populated => "tryCircle",
        "circle" if populated => "rememberCircle",
        "probe" | "circle" => "keepPrimary",
        _ => return None,
    })
}

fn home(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let official = r.int()? != 0;
    let groups = [
        r.strings()?,
        r.strings()?,
        r.strings()?,
        r.strings()?,
        r.strings()?,
    ];
    let mut seen = HashSet::new();
    let heroes = groups
        .iter()
        .enumerate()
        .filter(|(i, _)| *i != 3)
        .flat_map(|(group, ids)| {
            ids.iter()
                .enumerate()
                .map(move |(slot, id)| (group, slot, *id))
        })
        .filter(|(_, _, id)| seen.insert(*id))
        .take(6)
        .collect::<Vec<_>>();
    let mut out = Vec::new();
    put_int(&mut out, heroes.len() as i32);
    for (group, slot, _) in heroes {
        put_int(&mut out, group as i32);
        put_int(&mut out, slot as i32);
    }
    let labels = [
        (
            "top-popular",
            if official {
                "热门作品"
            } else {
                "人气音声"
            },
            "",
            true,
        ),
        ("recommended", "推荐作品", "个性化推荐音声", false),
        ("subtitled", "带字幕精选", "含 LRC / VTT 字幕", false),
        ("top-rated", "高分精选", "", true),
        ("latest", "最新音声", "", false),
    ];
    for (i, (id, title, subtitle, ranked)) in labels.into_iter().enumerate() {
        let group = &groups[i];
        if group.is_empty() || (i == 1 && group.iter().take(3).eq(groups[0].iter().take(3))) {
            continue;
        }
        put_int(&mut out, i as i32);
        put_text(&mut out, id);
        put_text(&mut out, title);
        put_text(&mut out, subtitle);
        put_int(&mut out, i32::from(ranked));
        let size = if i == 4 {
            group.len()
        } else {
            group.len().min(10)
        };
        put_int(&mut out, size as i32);
    }
    Some(out)
}

fn directory(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let page = i64::from(r.int()?.max(1));
    let size = i64::from(r.int()?);
    if size <= 0 {
        return None;
    }
    // Kotlin trim includes file/group/record/unit separators and excludes NEL.
    let query = r
        .text()?
        .trim_matches(|c: char| {
            (c.is_whitespace() && c != '\u{85}') || ('\u{1c}'..='\u{1f}').contains(&c)
        })
        .to_lowercase();
    let offset = (page - 1) * size;
    let mut matched = 0;
    let mut hits = Vec::new();
    for pos in 0..r.count()? {
        let row = [r.text()?, r.text()?, r.text()?];
        if matched >= offset + size
            || (!query.is_empty() && !row.iter().any(|v| v.to_lowercase().contains(&query)))
        {
            continue;
        }
        if matched >= offset {
            hits.push(pos)
        }
        matched += 1;
    }
    Some(indices(hits))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn lookup_distinguishes_no_match_from_a_broken_packet() {
        let request = |json: &str| {
            let mut data = Vec::new();
            put_text(&mut data, "RJ1");
            put_text(&mut data, json);
            data
        };
        for json in [
            "{",
            "{}",
            r#"{"works":[]}"#,
            r#"{"works":[{"source_id":"RJ1","id":"bad"}]}"#,
        ] {
            assert_eq!(run(39, &request(json)), Some(vec![0; 4]));
        }
        let mut data = request(r#"{"works":[{"source_id":"rj1","id":"7"}]}"#);
        assert_eq!(
            run(39, &data),
            Some([1_i32.to_be_bytes(), 7_i32.to_be_bytes()].concat())
        );
        data.push(0);
        assert_eq!(run(39, &data), None);
    }

    #[test]
    fn empty_late_page_probes_before_changing_author() {
        assert_eq!(author(2, "primary", false), Some("probeFirst"));
        assert_eq!(author(2, "probe", true), Some("keepPrimary"));
        assert_eq!(author(2, "probe", false), Some("tryCircle"));
        assert_eq!(author(2, "circle", true), Some("rememberCircle"));
        assert_eq!(author(2, "circle", false), Some("keepPrimary"));
    }
    #[test]
    fn duplicate_recommendation_can_still_supply_another_hero() {
        let mut input = vec![0; 4];
        for ids in [
            &["a", "b", "c"][..],
            &["a", "b", "c", "d"],
            &[],
            &["rank"],
            &["e"],
        ] {
            put_int(&mut input, ids.len() as i32);
            for id in ids {
                put_text(&mut input, id)
            }
        }
        let output = run(35, &input).unwrap();
        let mut r = Reader(&output);
        assert_eq!(r.int(), Some(5));
        for (group, slot) in [(0, 0), (0, 1), (0, 2), (1, 3), (4, 0)] {
            assert_eq!((r.int(), r.int()), (Some(group), Some(slot)));
        }
        for group in [0, 3, 4] {
            assert_eq!(r.int(), Some(group));
            for _ in 0..3 {
                r.text().unwrap();
            }
            r.int().unwrap();
            r.int().unwrap();
        }
        r.finish().unwrap();
    }
    #[test]
    fn large_directory_pages_alias_matches_through_the_last_entry() {
        let count = 100_001;
        let mut data = Vec::new();
        put_int(&mut data, 2);
        put_int(&mut data, 1);
        put_text(&mut data, "alias");
        put_int(&mut data, count);
        for i in 0..count {
            put_text(&mut data, "字幕");
            put_text(&mut data, "tag");
            let subtitle = if i == 0 || i == count - 1 {
                "Alias"
            } else {
                ""
            };
            put_text(&mut data, subtitle);
        }
        assert!(data.len() > crate::MAX_TEXT && data.len() <= crate::MAX_BYTES);
        assert_eq!(run(36, &data), Some(indices([count as usize - 1])));
    }

    #[test]
    fn aliases_match_before_paging_and_extreme_offsets_are_empty() {
        let mut data = vec![];
        put_int(&mut data, 0);
        put_int(&mut data, 50);
        put_text(&mut data, "\u{1c}ALIAS");
        put_int(&mut data, 2);
        for field in ["title", "id", "Alias", "other", "alias:2", ""] {
            put_text(&mut data, field);
        }
        assert_eq!(run(36, &data), Some(indices([0, 1])));
        data[..4].copy_from_slice(&i32::MAX.to_be_bytes());
        assert_eq!(run(36, &data), Some(indices([])));
    }

    #[test]
    fn paging_filters_before_skipping_and_rejects_partial_frames() {
        let mut data = Vec::new();
        put_int(&mut data, 2);
        put_int(&mut data, 1);
        put_text(&mut data, " a ");
        put_int(&mut data, 3);
        for word in ["A", "B", "cat"] {
            for _ in 0..3 {
                put_text(&mut data, word);
            }
        }
        assert_eq!(run(36, &data), Some(indices([2])));
        data.pop();
        assert_eq!(run(36, &data), None);
    }
    #[test]
    fn account_pagination_rejects_mismatched_and_incomplete_responses() {
        for (row, expected) in [
            ([1, 12, 13, 12, 1], 1_i32),
            ([2, 1, 13, 12, 2], 0),
            ([2, 1, 13, 12, 1], -1),
            ([1, 0, 5, 12, 1], -1),
            ([1, 0, 0, 12, 1], 0),
        ] {
            let mut data = Vec::new();
            for n in row {
                put_int(&mut data, n)
            }
            assert_eq!(run(38, &data), Some(expected.to_be_bytes().to_vec()));
        }
    }
}
