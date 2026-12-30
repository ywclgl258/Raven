//! Reader spread-layout, nearest-page, and initial-page selection rules (op 89).
use crate::{
    put_int, put_text,
    wire::{flag, Reader},
};

fn nearest(pages: &[i32], target: i32) -> i32 {
    if pages.is_empty() {
        return 1;
    }
    match pages.binary_search(&target) {
        Ok(idx) => pages[idx],
        Err(ins) => pages[ins.min(pages.len() - 1)],
    }
}

fn read_pages(r: &mut Reader<'_>) -> Option<Vec<i32>> {
    let count = r.count()?;
    (0..count).map(|_| r.int()).collect()
}

fn spread_layout(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let combine_cover = flag(&mut r)?;
    let shift_by_one = flag(&mut r)?;
    let count = r.count()?;
    let mut entries = Vec::with_capacity(count);
    for _ in 0..count {
        entries.push((r.int()?, flag(&mut r)?));
    }
    r.finish()?;
    let mut sheets: Vec<Vec<i32>> = Vec::new();
    let mut index = 0;
    let mut shift_run = shift_by_one;
    while index < entries.len() {
        let (page, wide) = entries[index];
        index += 1;
        let solo = wide || (page == 1 && !combine_cover);
        let next = entries.get(index).copied();
        if solo || shift_run || next.is_none() || next.is_some_and(|(_, w)| w) {
            sheets.push(vec![page]);
        } else if let Some((next_page, _)) = next {
            sheets.push(vec![page, next_page]);
            index += 1;
        }
        // Each solo cover or wide scan starts a new run of facing pages.
        shift_run = solo && shift_by_one;
    }
    let mut out = Vec::new();
    put_int(&mut out, sheets.len() as i32);
    for sheet in sheets {
        put_int(&mut out, sheet.len() as i32);
        for page in sheet {
            put_int(&mut out, page);
        }
    }
    Some(out)
}

fn nearest_page(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let target = r.int()?;
    let pages = read_pages(&mut r)?;
    r.finish()?;
    let mut out = Vec::new();
    put_int(&mut out, nearest(&pages, target));
    Some(out)
}

fn initial_page(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let requested = r.int()?;
    let start_position = r.text()?;
    if !matches!(start_position, "FIRST" | "LAST" | "RESUME") {
        return None;
    }
    let has_saved = flag(&mut r)?;
    let saved_completed = flag(&mut r)?;
    let saved_page = r.int()?;
    let pages = read_pages(&mut r)?;
    r.finish()?;
    let result = if pages.is_empty() {
        1
    } else if requested > 0 {
        nearest(&pages, requested)
    } else {
        let target = match start_position {
            "LAST" => pages[pages.len() - 1],
            "FIRST" => pages[0],
            _ if has_saved && !saved_completed && pages.contains(&saved_page) => saved_page,
            _ => pages[0],
        };
        nearest(&pages, target)
    };
    let mut out = Vec::new();
    put_int(&mut out, result);
    Some(out)
}

fn serial_chapter_matches(
    chapter_id: &str,
    chapter_url: &str,
    current_id: &str,
    current_url: &str,
    hints: &[&str],
) -> bool {
    chapter_id == current_id
        || (!current_url.trim().is_empty() && chapter_url == current_url)
        || hints.iter().any(|h| {
            !h.trim().is_empty() && (chapter_id == *h || chapter_id.ends_with(&format!(":{h}")))
        })
}

fn logical_pages(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let auto_split = flag(&mut r)?;
    let count = r.count()?;
    let mut entries = Vec::with_capacity(count);
    for _ in 0..count {
        entries.push((r.int()?, flag(&mut r)?));
    }
    r.finish()?;
    let mut pages = Vec::with_capacity(if auto_split { count + 4 } else { count });
    for (page, wide) in entries {
        if auto_split && wide {
            pages.push((page, 1_i32));
            pages.push((page, 2_i32));
        } else {
            pages.push((page, 0_i32));
        }
    }
    let mut out = Vec::new();
    put_int(&mut out, pages.len() as i32);
    for (page, half) in pages {
        put_int(&mut out, page);
        put_int(&mut out, half);
    }
    Some(out)
}

fn find_logical_page(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let target_page = r.int()?;
    let preferred_half = r.int()?;
    if !(0..=2).contains(&preferred_half) {
        return None;
    }
    let count = r.count()?;
    let mut items = Vec::with_capacity(count);
    for _ in 0..count {
        let page = r.int()?;
        let half = r.int()?;
        if !(0..=2).contains(&half) {
            return None;
        }
        items.push((page, half));
    }
    r.finish()?;
    let idx = if items.is_empty() {
        0
    } else {
        items
            .iter()
            .position(|&(p, h)| p == target_page && h == preferred_half)
            .or_else(|| items.iter().position(|&(p, _)| p == target_page))
            .unwrap_or(0)
    };
    let mut out = Vec::new();
    put_int(&mut out, idx as i32);
    Some(out)
}

fn spread_realign(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let current_page = r.int()?;
    let pager_index = r.int()?;
    let is_user_scrolling = flag(&mut r)?;
    let sheet_count = r.count()?;
    let mut sheets = Vec::with_capacity(sheet_count);
    for _ in 0..sheet_count {
        sheets.push(read_pages(&mut r)?);
    }
    r.finish()?;
    let result = if sheets.is_empty() || is_user_scrolling {
        -1
    } else {
        let target_idx = sheets
            .iter()
            .position(|s| s.contains(&current_page))
            .unwrap_or(0) as i32;
        if target_idx == pager_index {
            -1
        } else {
            target_idx
        }
    };
    let mut out = Vec::new();
    put_int(&mut out, result);
    Some(out)
}

fn spread_rtl(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let has_explicit = flag(&mut r)?;
    let explicit_rtl = flag(&mut r)?;
    let language = r.text()?;
    r.finish()?;
    let rtl = if has_explicit {
        explicit_rtl
    } else {
        let norm = language.trim().to_lowercase();
        !norm.is_empty()
            && (norm.contains("japanese")
                || norm.contains("日本語")
                || norm.contains("日文")
                || norm == "ja"
                || norm == "jp")
    };
    let mut out = Vec::new();
    put_int(&mut out, i32::from(rtl));
    Some(out)
}

fn match_serial_chapter(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let chapter_id = r.text()?;
    let chapter_url = r.text()?;
    let current_id = r.text()?;
    let current_url = r.text()?;
    let hints = r.strings()?;
    r.finish()?;
    let matched = serial_chapter_matches(chapter_id, chapter_url, current_id, current_url, &hints);
    let mut out = Vec::new();
    put_int(&mut out, i32::from(matched));
    Some(out)
}

fn next_unread_chapter(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let current_id = r.text()?;
    let current_url = r.text()?;
    let hints = r.strings()?;
    let count = r.count()?;
    let mut chapters = Vec::with_capacity(count);
    for _ in 0..count {
        chapters.push((r.text()?, r.text()?, flag(&mut r)?));
    }
    r.finish()?;
    let result = if chapters.is_empty() {
        -1
    } else {
        let cur = chapters.iter().position(|(id, url, _)| {
            serial_chapter_matches(id, url, current_id, current_url, &hints)
        });
        let start = cur.map_or(0, |i| i + 1);
        if start >= chapters.len() {
            -1
        } else {
            chapters[start..]
                .iter()
                .position(|(_, _, completed)| !*completed)
                .map_or(-1, |offset| (start + offset) as i32)
        }
    };
    let mut out = Vec::new();
    put_int(&mut out, result);
    Some(out)
}

pub(super) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    match r.text()? {
        "SPREAD_LAYOUT" => spread_layout(r),
        "NEAREST_PAGE" => nearest_page(r),
        "INITIAL_PAGE" => initial_page(r),
        "LOGICAL_PAGES" => logical_pages(r),
        "FIND_LOGICAL_PAGE" => find_logical_page(r),
        "SPREAD_REALIGN" => spread_realign(r),
        "SPREAD_RTL" => spread_rtl(r),
        "MATCH_SERIAL_CHAPTER" => match_serial_chapter(r),
        "NEXT_UNREAD_CHAPTER" => next_unread_chapter(r),
        "TAG_SUBSCRIPTION_SLUG" => {
            let slug = r.text()?;
            let label = r.text()?;
            r.finish()?;
            let chosen = {
                let s = slug.trim();
                if !s.is_empty() {
                    s
                } else {
                    label.trim()
                }
            };
            let mut out = Vec::new();
            put_text(&mut out, chosen);
            Some(out)
        }
        "FAVORITE_KIND_OF" => {
            let media_kind = r.text()?;
            r.finish()?;
            let mapped = match media_kind {
                "PHOTO" => "PHOTO",
                "VIDEO" => "VIDEO",
                "AUDIO" => "AUDIO",
                "NOVEL" => "NOVEL",
                "COMIC" | "SERIAL_COMIC" => "COMIC",
                _ => return None,
            };
            let mut out = Vec::new();
            put_text(&mut out, mapped);
            Some(out)
        }
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{put_text, reading};

    fn packet(action: &str) -> Vec<u8> {
        let mut out = Vec::new();
        put_text(&mut out, action);
        out
    }

    fn spread_frame(combine_cover: bool, shift_by_one: bool, entries: &[(i32, bool)]) -> Vec<u8> {
        let mut data = packet("SPREAD_LAYOUT");
        put_int(&mut data, i32::from(combine_cover));
        put_int(&mut data, i32::from(shift_by_one));
        put_int(&mut data, entries.len() as i32);
        for &(page, wide) in entries {
            put_int(&mut data, page);
            put_int(&mut data, i32::from(wide));
        }
        data
    }

    fn read_sheets(bytes: Vec<u8>) -> Vec<Vec<i32>> {
        let mut r = Reader(&bytes);
        let count = r.int().unwrap() as usize;
        let sheets = (0..count)
            .map(|_| {
                let len = r.int().unwrap() as usize;
                (0..len).map(|_| r.int().unwrap()).collect()
            })
            .collect();
        assert!(r.finish().is_some());
        sheets
    }

    fn read_single(bytes: Vec<u8>) -> i32 {
        let mut r = Reader(&bytes);
        let value = r.int().unwrap();
        assert!(r.finish().is_some());
        value
    }

    #[test]
    fn spread_layout_keeps_cover_and_wide_pages_solo_with_shift_restarts() {
        let entries = [
            (1, false),
            (2, false),
            (3, true),
            (4, false),
            (5, false),
            (6, false),
        ];
        assert_eq!(
            read_sheets(reading::run(89, &spread_frame(false, false, &entries)).unwrap()),
            vec![vec![1], vec![2], vec![3], vec![4, 5], vec![6]],
        );
        assert_eq!(
            read_sheets(reading::run(89, &spread_frame(true, true, &entries)).unwrap()),
            vec![vec![1], vec![2], vec![3], vec![4], vec![5, 6]],
        );
        assert_eq!(
            read_sheets(
                reading::run(
                    89,
                    &spread_frame(
                        true,
                        false,
                        &[(1, false), (2, false), (5, true), (7, false)]
                    )
                )
                .unwrap()
            ),
            vec![vec![1, 2], vec![5], vec![7]],
        );
    }

    #[test]
    fn nearest_and_initial_page_match_sparse_and_resume_rules() {
        let pages = [2, 5, 8];
        for (target, expected) in [(1, 2), (2, 2), (3, 5), (5, 5), (7, 8), (99, 8)] {
            let mut data = packet("NEAREST_PAGE");
            put_int(&mut data, target);
            put_int(&mut data, pages.len() as i32);
            for p in pages {
                put_int(&mut data, p);
            }
            assert_eq!(read_single(reading::run(89, &data).unwrap()), expected);
        }
        let mut empty = packet("NEAREST_PAGE");
        put_int(&mut empty, 5);
        put_int(&mut empty, 0);
        assert_eq!(read_single(reading::run(89, &empty).unwrap()), 1);

        let initial = |req: i32, pos: &str, has_saved: bool, completed: bool, saved: i32| {
            let mut data = packet("INITIAL_PAGE");
            put_int(&mut data, req);
            put_text(&mut data, pos);
            put_int(&mut data, i32::from(has_saved));
            put_int(&mut data, i32::from(completed));
            put_int(&mut data, saved);
            put_int(&mut data, pages.len() as i32);
            for p in pages {
                put_int(&mut data, p);
            }
            reading::run(89, &data)
        };
        assert_eq!(read_single(initial(4, "LAST", true, false, 5).unwrap()), 5);
        assert_eq!(read_single(initial(0, "LAST", false, false, 0).unwrap()), 8);
        assert_eq!(read_single(initial(0, "FIRST", true, false, 5).unwrap()), 2);
        assert_eq!(
            read_single(initial(0, "RESUME", true, false, 5).unwrap()),
            5
        );
        assert_eq!(read_single(initial(0, "RESUME", true, true, 5).unwrap()), 2);
        assert_eq!(
            read_single(initial(0, "RESUME", true, false, 6).unwrap()),
            2
        );
        assert_eq!(initial(0, "INVALID", false, false, 0), None);
    }

    #[test]
    fn logical_pages_realign_rtl_and_serial_chapter_rules() {
        // LOGICAL_PAGES
        let mut lp = packet("LOGICAL_PAGES");
        put_int(&mut lp, 1);
        put_int(&mut lp, 2);
        put_int(&mut lp, 1);
        put_int(&mut lp, 0);
        put_int(&mut lp, 2);
        put_int(&mut lp, 1);
        let out = reading::run(89, &lp).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(3));
        assert_eq!((r.int(), r.int()), (Some(1), Some(0)));
        assert_eq!((r.int(), r.int()), (Some(2), Some(1)));
        assert_eq!((r.int(), r.int()), (Some(2), Some(2)));
        assert!(r.finish().is_some());

        // FIND_LOGICAL_PAGE
        let mut flp = packet("FIND_LOGICAL_PAGE");
        put_int(&mut flp, 2);
        put_int(&mut flp, 2);
        put_int(&mut flp, 3);
        for (p, h) in [(1, 0), (2, 1), (2, 2)] {
            put_int(&mut flp, p);
            put_int(&mut flp, h);
        }
        assert_eq!(read_single(reading::run(89, &flp).unwrap()), 2);

        // SPREAD_REALIGN
        let mut sr = packet("SPREAD_REALIGN");
        put_int(&mut sr, 3);
        put_int(&mut sr, 0);
        put_int(&mut sr, 0);
        put_int(&mut sr, 2);
        put_int(&mut sr, 1);
        put_int(&mut sr, 1);
        put_int(&mut sr, 2);
        put_int(&mut sr, 2);
        put_int(&mut sr, 3);
        assert_eq!(read_single(reading::run(89, &sr).unwrap()), 1);

        // SPREAD_RTL
        let mut rtl = packet("SPREAD_RTL");
        put_int(&mut rtl, 0);
        put_int(&mut rtl, 0);
        put_text(&mut rtl, "日本語");
        assert_eq!(read_single(reading::run(89, &rtl).unwrap()), 1);

        // MATCH_SERIAL_CHAPTER
        let mut mc = packet("MATCH_SERIAL_CHAPTER");
        for s in ["work:ch2", "https://e/2", "other", ""] {
            put_text(&mut mc, s);
        }
        put_int(&mut mc, 1);
        put_text(&mut mc, "ch2");
        assert_eq!(read_single(reading::run(89, &mc).unwrap()), 1);

        // NEXT_UNREAD_CHAPTER
        let mut nu = packet("NEXT_UNREAD_CHAPTER");
        put_text(&mut nu, "c1");
        put_text(&mut nu, "");
        put_int(&mut nu, 0);
        put_int(&mut nu, 3);
        for (id, url, done) in [("c1", "u1", 1), ("c2", "u2", 1), ("c3", "u3", 0)] {
            put_text(&mut nu, id);
            put_text(&mut nu, url);
            put_int(&mut nu, done);
        }
        assert_eq!(read_single(reading::run(89, &nu).unwrap()), 2);

        // Invalid half rejected.
        let mut bad_half = packet("FIND_LOGICAL_PAGE");
        put_int(&mut bad_half, 1);
        put_int(&mut bad_half, 3);
        put_int(&mut bad_half, 0);
        assert_eq!(reading::run(89, &bad_half), None);
    }

    #[test]
    fn rejects_unknown_action_and_trailing_bytes() {
        assert_eq!(reading::run(89, &packet("UNKNOWN")), None);
        let mut trailing = spread_frame(false, false, &[(1, false)]);
        trailing.push(0);
        assert_eq!(reading::run(89, &trailing), None);
    }

    #[test]
    fn tag_subscription_slug_and_favorite_kind_of_match_contract() {
        let mut slug_req = packet("TAG_SUBSCRIPTION_SLUG");
        put_text(&mut slug_req, "  my_tag ");
        put_text(&mut slug_req, "Label");
        let out = reading::run(89, &slug_req).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.text(), Some("my_tag"));
        r.finish().unwrap();

        let mut fallback_req = packet("TAG_SUBSCRIPTION_SLUG");
        put_text(&mut fallback_req, "   ");
        put_text(&mut fallback_req, " Readable ");
        let out = reading::run(89, &fallback_req).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.text(), Some("Readable"));
        r.finish().unwrap();

        for (media, fav) in [
            ("PHOTO", "PHOTO"),
            ("VIDEO", "VIDEO"),
            ("AUDIO", "AUDIO"),
            ("NOVEL", "NOVEL"),
            ("COMIC", "COMIC"),
            ("SERIAL_COMIC", "COMIC"),
        ] {
            let mut req = packet("FAVORITE_KIND_OF");
            put_text(&mut req, media);
            let out = reading::run(89, &req).unwrap();
            let mut r = Reader(&out);
            assert_eq!(r.text(), Some(fav));
            r.finish().unwrap();
        }
        let mut bad = packet("FAVORITE_KIND_OF");
        put_text(&mut bad, "UNKNOWN");
        assert_eq!(reading::run(89, &bad), None);
    }
}
