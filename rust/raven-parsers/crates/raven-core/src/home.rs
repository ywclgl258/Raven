//! Host-side decisions for the Android home feed. The host retains media objects,
//! opaque requests and credentials. Each group is deduplicated independently.
use crate::{
    put_int,
    wire::{flag, indices, Reader},
};
use std::collections::HashSet;

fn cards(r: &mut Reader<'_>) -> Option<Vec<usize>> {
    let mut seen = HashSet::new();
    let mut chosen = Vec::new();
    for i in 0..r.count()? {
        if seen.insert(r.int()?) {
            chosen.push(i);
        }
    }
    Some(chosen)
}

fn project(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let previous_page = r.int()?;
    let has_primary = flag(&mut r)?;
    let has_request = flag(&mut r)?;
    let primary = cards(&mut r)?;
    let hero = cards(&mut r)?;
    let count = r.count()?;
    let mut sections = Vec::new();
    let mut latest = None;
    let mut request = -1;
    for i in 0..count {
        let ranked = flag(&mut r)?;
        let linked = flag(&mut r)?;
        if !ranked {
            latest = Some(i);
            if linked && !has_request {
                request = i as i32;
            }
        }
        sections.push(cards(&mut r)?);
    }
    r.finish()?;

    // A later stage may add shelves, but cannot discard pages already appended.
    let mut out = Vec::new();
    put_int(&mut out, i32::from(previous_page > 1));
    put_int(&mut out, request);
    for group in &sections {
        out.extend(indices(group.iter().copied()));
    }
    let (source, items) = match latest {
        Some(i) if !has_primary => (i as i32, &sections[i]),
        _ => (-1, &primary),
    };
    // A ranked shelf still counts as content when the main feed is empty.
    let (source, items) = if items.is_empty() && sections.iter().all(Vec::is_empty) {
        (-2, &hero)
    } else {
        (source, items)
    };
    put_int(&mut out, source);
    out.extend(indices(items.iter().copied()));
    Some(out)
}

fn allowed_sections(r: &mut Reader<'_>) -> Option<bool> {
    let restricted: HashSet<_> = r.strings()?.into_iter().collect();
    let requested = r.strings()?;
    Some(requested.into_iter().all(|key| !restricted.contains(key)))
}

fn decision(mut r: Reader<'_>, action: &str) -> Option<Vec<u8>> {
    let allowed = match action {
        "DISK" => {
            let incognito = flag(&mut r)?;
            let visible = flag(&mut r)?;
            let signed_in = flag(&mut r)?;
            let disabled = flag(&mut r)?;
            let site_gate = flag(&mut r)?;
            let account_gate = flag(&mut r)?;
            visible && !(incognito || signed_in || disabled || site_gate || account_gate)
        }
        "SNAPSHOT" => {
            let has_content = flag(&mut r)?;
            let public = allowed_sections(&mut r)?;
            has_content && public
        }
        "RETAIN" => {
            let incognito = flag(&mut r)?;
            let unverified = flag(&mut r)?;
            let account_gate = flag(&mut r)?;
            let loading = flag(&mut r)?;
            let login = flag(&mut r)?;
            let failed = flag(&mut r)?;
            let public = allowed_sections(&mut r)?;
            public && !(incognito || unverified || account_gate || loading || login || failed)
        }
        "LOAD_FAILED" => {
            let refresh = flag(&mut r)?;
            let snapshot = flag(&mut r)?;
            let same_key = flag(&mut r)?;
            let login = flag(&mut r)?;
            (refresh || snapshot) && same_key && !login
        }
        "PAGE_SNAPSHOT" => {
            let same_site = flag(&mut r)?;
            let has_cursor = flag(&mut r)?;
            let has_query = flag(&mut r)?;
            let disabled = flag(&mut r)?;
            let site_gate = flag(&mut r)?;
            let account_gate = flag(&mut r)?;
            let req_section = r.text()?;
            let req_category = r.text()?;
            let restricted_sections = r.strings()?;
            let restricted_categories = r.strings()?;
            same_site
                && !(has_cursor || has_query || disabled || site_gate || account_gate)
                && !restricted_sections.contains(&req_section)
                && (req_category.is_empty() || !restricted_categories.contains(&req_category))
        }
        "EXPLORE_RETAIN" => {
            let is_private = flag(&mut r)?;
            let requires_auth = flag(&mut r)?;
            let has_account_epoch = flag(&mut r)?;
            let is_browsing = flag(&mut r)?;
            let unverified = flag(&mut r)?;
            let loading = flag(&mut r)?;
            let auth_gate = flag(&mut r)?;
            let has_error = flag(&mut r)?;
            let has_items = flag(&mut r)?;
            is_browsing
                && has_items
                && !(is_private
                    || requires_auth
                    || has_account_epoch
                    || unverified
                    || loading
                    || auth_gate
                    || has_error)
        }
        "EXPLORE_FAILED" => {
            let refresh = flag(&mut r)?;
            let snapshot = flag(&mut r)?;
            let same_key = flag(&mut r)?;
            let has_items = flag(&mut r)?;
            let auth_required = flag(&mut r)?;
            (refresh || snapshot) && same_key && has_items && !auth_required
        }
        "SITE_FEED_TAB_SAVE" => {
            let has_previous = flag(&mut r)?;
            let same_scope_key = flag(&mut r)?;
            let has_items = flag(&mut r)?;
            let is_refreshing = flag(&mut r)?;
            let has_error = flag(&mut r)?;
            has_previous && same_scope_key && has_items && !is_refreshing && !has_error
        }
        "SITE_FEED_BEGIN_REFRESH" => {
            let is_refresh = flag(&mut r)?;
            let same_key = flag(&mut r)?;
            let has_items = flag(&mut r)?;
            is_refresh && same_key && has_items
        }
        "SITE_FEED_FAILED" => {
            let refresh = flag(&mut r)?;
            let snapshot = flag(&mut r)?;
            let same_key = flag(&mut r)?;
            let has_items = flag(&mut r)?;
            let auth_required = flag(&mut r)?;
            (refresh || snapshot) && same_key && has_items && !auth_required
        }
        "SITE_FEED_CAN_PAGINATE" => {
            let load_active = flag(&mut r)?;
            let paginate_active = flag(&mut r)?;
            let has_key = flag(&mut r)?;
            let is_loading = flag(&mut r)?;
            let is_refreshing = flag(&mut r)?;
            let is_loading_more = flag(&mut r)?;
            let auth_gate = flag(&mut r)?;
            let has_more = flag(&mut r)?;
            !load_active
                && !paginate_active
                && has_key
                && !is_loading
                && !is_refreshing
                && !is_loading_more
                && !auth_gate
                && has_more
        }
        "SITE_DIR_CAN_PAGINATE" => {
            let is_loading = flag(&mut r)?;
            let is_refreshing = flag(&mut r)?;
            let is_loading_more = flag(&mut r)?;
            let auth_gate = flag(&mut r)?;
            let has_more = flag(&mut r)?;
            let query_matches = flag(&mut r)?;
            !is_loading
                && !is_refreshing
                && !is_loading_more
                && !auth_gate
                && has_more
                && query_matches
        }
        "SITE_DIR_BEGIN_REFRESH" => {
            let is_refresh = flag(&mut r)?;
            let has_entries = flag(&mut r)?;
            is_refresh && has_entries
        }
        "SITE_DIR_FAILED_KEEP" => {
            let is_refresh = flag(&mut r)?;
            let has_entries = flag(&mut r)?;
            let is_auth = flag(&mut r)?;
            is_refresh && has_entries && !is_auth
        }
        _ => return None,
    };
    r.finish()?;
    Some(i32::from(allowed).to_be_bytes().to_vec())
}

fn site_dir_dedup(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let existing = r.strings()?;
    let incoming = r.strings()?;
    r.finish()?;
    let mut seen: HashSet<&str> = existing.into_iter().collect();
    let mut chosen = Vec::new();
    for (idx, key) in incoming.into_iter().enumerate() {
        if seen.insert(key) {
            chosen.push(idx);
        }
    }
    Some(indices(chosen))
}

fn site_dir_project(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let raw_query = r.text()?;
    let has_loaded_query = flag(&mut r)?;
    let loaded_query = r.text()?;
    let has_more = flag(&mut r)?;
    let count = r.count()?;
    let mut entries = Vec::with_capacity(count);
    for idx in 0..count {
        let id = r.text()?;
        let title = r.text()?;
        let subtitle = r.text()?;
        let has_translated = flag(&mut r)?;
        let translated = r.text()?;
        entries.push((
            idx,
            id,
            title,
            subtitle,
            has_translated.then_some(translated),
        ));
    }
    r.finish()?;

    let current_query = {
        let trimmed = raw_query.trim();
        if trimmed.is_empty() {
            None
        } else {
            Some(trimmed)
        }
    };
    let loaded_opt = has_loaded_query.then_some(loaded_query);
    let matches_loaded_query = current_query == loaded_opt;
    let out_has_more = has_more && matches_loaded_query;
    let needle = match current_query {
        Some(q) if !matches_loaded_query => Some(q.to_lowercase()),
        _ => None,
    };

    let mut filtered: Vec<(usize, &str, Option<String>)> = Vec::new();
    for (idx, id, title, subtitle, translated_opt) in entries {
        let title_lower = title.to_lowercase();
        let differs_from_title = translated_opt.is_some_and(|t| t.to_lowercase() != title_lower);
        let display_title = match translated_opt {
            Some(t) if differs_from_title => t,
            _ => title,
        };
        let mut parts = Vec::new();
        if differs_from_title {
            parts.push(title);
        }
        if !subtitle.trim().is_empty() {
            parts.push(subtitle);
        }
        let joined = parts.join(" · ");
        let caption = if joined.trim().is_empty() {
            None
        } else {
            Some(joined)
        };
        let keep = match needle {
            None => true,
            Some(ref n) => {
                display_title.to_lowercase().contains(n)
                    || title_lower.contains(n)
                    || id.to_lowercase().contains(n)
                    || caption
                        .as_deref()
                        .is_some_and(|c| c.to_lowercase().contains(n))
            }
        };
        if keep {
            filtered.push((idx, display_title, caption));
        }
    }

    let mut out = Vec::new();
    put_int(&mut out, i32::from(out_has_more));
    put_int(&mut out, filtered.len() as i32);
    for (idx, display_title, caption) in filtered {
        put_int(&mut out, idx as i32);
        crate::put_text(&mut out, display_title);
        match caption {
            Some(c) => {
                put_int(&mut out, 1);
                crate::put_text(&mut out, &c);
            }
            None => put_int(&mut out, 0),
        }
    }
    Some(out)
}

pub(crate) fn run(data: &[u8]) -> Option<Vec<u8>> {
    let mut reader = Reader(data);
    match reader.text()? {
        "PROJECT" => project(reader),
        "SITE_DIR_DEDUP" => site_dir_dedup(reader),
        "SITE_DIR_PROJECT" => site_dir_project(reader),
        action => decision(reader, action),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{put_int, put_text};

    fn packet(action: &str) -> Vec<u8> {
        let mut data = Vec::new();
        put_text(&mut data, action);
        data
    }

    fn push_ints(out: &mut Vec<u8>, values: &[i32]) {
        put_int(out, values.len() as i32);
        for &v in values {
            put_int(out, v);
        }
    }

    fn push_strings(out: &mut Vec<u8>, values: &[&str]) {
        put_int(out, values.len() as i32);
        for &s in values {
            put_text(out, s);
        }
    }

    fn project_frame(
        previous_page: i32,
        has_primary: bool,
        has_request: bool,
        primary: &[i32],
        hero: &[i32],
        sections: &[(bool, bool, &[i32])],
    ) -> Vec<u8> {
        let mut data = packet("PROJECT");
        put_int(&mut data, previous_page);
        put_int(&mut data, i32::from(has_primary));
        put_int(&mut data, i32::from(has_request));
        push_ints(&mut data, primary);
        push_ints(&mut data, hero);
        put_int(&mut data, sections.len() as i32);
        for &(ranked, linked, items) in sections {
            put_int(&mut data, i32::from(ranked));
            put_int(&mut data, i32::from(linked));
            push_ints(&mut data, items);
        }
        data
    }

    fn read_indices(r: &mut Reader<'_>) -> Vec<i32> {
        let n = r.int().expect("index count") as usize;
        (0..n).map(|_| r.int().expect("index")).collect()
    }

    #[test]
    fn project_deduplicates_groups_keeps_pagination_and_selects_request_section() {
        let frame = project_frame(
            2,
            true,
            false,
            &[0, 1, 0, 2],
            &[9, 9],
            &[
                (false, true, &[3, 3, 4]),
                (true, true, &[5, 6, 5]),
                (false, true, &[7, 8, 7]),
                (false, false, &[10]),
            ],
        );
        let out = crate::run_operation(877, &mut frame.clone(), 0, 0, false).expect("project");
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(1)); // keep_pagination (previous_page > 1)
        assert_eq!(r.int(), Some(2)); // last !ranked && linked section
        assert_eq!(read_indices(&mut r), vec![0, 2]);
        assert_eq!(read_indices(&mut r), vec![0, 1]);
        assert_eq!(read_indices(&mut r), vec![0, 1]);
        assert_eq!(read_indices(&mut r), vec![0]);
        assert_eq!(r.int(), Some(-1)); // primary source
        assert_eq!(read_indices(&mut r), vec![0, 1, 3]);
        assert!(r.finish().is_some());

        // When has_request is already true, request stays -1.
        let with_req = project_frame(1, true, true, &[0], &[], &[(false, true, &[1])]);
        let out = run(&with_req).expect("project with request");
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(0)); // previous_page == 1
        assert_eq!(r.int(), Some(-1));
        assert_eq!(read_indices(&mut r), vec![0]);
        assert_eq!(r.int(), Some(-1));
        assert_eq!(read_indices(&mut r), vec![0]);
        assert!(r.finish().is_some());

        // Truncated, trailing bytes, or invalid flag rejected.
        assert_eq!(run(&frame[..frame.len() - 1]), None);
        let mut trailing = frame.clone();
        trailing.push(0);
        assert_eq!(run(&trailing), None);
        let mut bad_flag = project_frame(1, true, false, &[], &[], &[]);
        let flag_offset = 4 + "PROJECT".len() + 4;
        bad_flag[flag_offset..flag_offset + 4].copy_from_slice(&2_i32.to_be_bytes());
        assert_eq!(run(&bad_flag), None);
    }

    #[test]
    fn project_fallbacks_cover_latest_section_hero_and_ranked_only() {
        // Without primary, falls back to last !ranked section with raw indices.
        let no_primary = project_frame(
            0,
            false,
            false,
            &[],
            &[9],
            &[(false, true, &[1, 1, 2]), (true, false, &[3])],
        );
        let out = run(&no_primary).expect("no primary");
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(0));
        assert_eq!(read_indices(&mut r), vec![0, 2]);
        assert_eq!(read_indices(&mut r), vec![0]);
        assert_eq!(r.int(), Some(0));
        assert_eq!(read_indices(&mut r), vec![0, 2]);
        assert!(r.finish().is_some());

        // When primary and all sections are empty, falls back to deduplicated hero (source = -2).
        let hero_only = project_frame(0, false, false, &[], &[4, 4, 5], &[(false, false, &[])]);
        let out = run(&hero_only).expect("hero fallback");
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(-1));
        assert_eq!(read_indices(&mut r), Vec::<i32>::new());
        assert_eq!(r.int(), Some(-2));
        assert_eq!(read_indices(&mut r), vec![0, 2]);
        assert!(r.finish().is_some());

        // Ranked-only non-empty section prevents hero fallback.
        let ranked_only = project_frame(0, true, false, &[], &[4], &[(true, false, &[7])]);
        let out = run(&ranked_only).expect("ranked only");
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(-1));
        assert_eq!(read_indices(&mut r), vec![0]);
        assert_eq!(r.int(), Some(-1));
        assert_eq!(read_indices(&mut r), Vec::<i32>::new());
        assert!(r.finish().is_some());
    }

    #[test]
    fn disk_requires_visible_and_all_blocking_flags_clear() {
        for mask in 0..64 {
            let mut data = packet("DISK");
            let flags = [
                mask & 1 != 0,
                mask & 2 != 0,
                mask & 4 != 0,
                mask & 8 != 0,
                mask & 16 != 0,
                mask & 32 != 0,
            ];
            for flag_val in flags {
                put_int(&mut data, i32::from(flag_val));
            }
            let expected = i32::from(mask == 2); // only visible (bit 1) set
            assert_eq!(run(&data), Some(expected.to_be_bytes().to_vec()));
        }
    }

    #[test]
    fn snapshot_blocks_empty_and_restricted_sections() {
        for (has_content, restricted, requested, expected) in [
            (false, &[][..], &[][..], 0_i32),
            (true, &[], &["latest"], 1),
            (true, &["private"], &["latest", "private"], 0),
            (true, &["private"], &["latest", "public"], 1),
        ] {
            let mut data = packet("SNAPSHOT");
            put_int(&mut data, i32::from(has_content));
            push_strings(&mut data, restricted);
            push_strings(&mut data, requested);
            assert_eq!(run(&data), Some(expected.to_be_bytes().to_vec()));
        }
    }

    #[test]
    fn retain_rejects_every_blocking_flag_and_restricted_section() {
        let mut allowed = packet("RETAIN");
        for _ in 0..6 {
            put_int(&mut allowed, 0);
        }
        push_strings(&mut allowed, &["auth"]);
        push_strings(&mut allowed, &["latest"]);
        assert_eq!(run(&allowed), Some(1_i32.to_be_bytes().to_vec()));

        for bit in 0..6 {
            let mut blocked = packet("RETAIN");
            for i in 0..6 {
                put_int(&mut blocked, i32::from(i == bit));
            }
            push_strings(&mut blocked, &["auth"]);
            push_strings(&mut blocked, &["latest"]);
            assert_eq!(run(&blocked), Some(0_i32.to_be_bytes().to_vec()));
        }

        let mut restricted = packet("RETAIN");
        for _ in 0..6 {
            put_int(&mut restricted, 0);
        }
        push_strings(&mut restricted, &["auth"]);
        push_strings(&mut restricted, &["latest", "auth"]);
        assert_eq!(run(&restricted), Some(0_i32.to_be_bytes().to_vec()));
    }

    #[test]
    fn load_failed_matches_all_sixteen_combinations() {
        for mask in 0..16 {
            let refresh = mask & 1 != 0;
            let snapshot = mask & 2 != 0;
            let same_key = mask & 4 != 0;
            let login = mask & 8 != 0;
            let mut data = packet("LOAD_FAILED");
            for flag_val in [refresh, snapshot, same_key, login] {
                put_int(&mut data, i32::from(flag_val));
            }
            let expected = i32::from((refresh || snapshot) && same_key && !login);
            assert_eq!(run(&data), Some(expected.to_be_bytes().to_vec()));
        }
    }

    #[test]
    fn rejects_unknown_action_and_trailing_bytes() {
        assert_eq!(run(&packet("UNKNOWN")), None);
        let mut extra = packet("LOAD_FAILED");
        for _ in 0..5 {
            put_int(&mut extra, 0);
        }
        assert_eq!(run(&extra), None);
    }

    fn page_snapshot_frame(
        flags: [bool; 6],
        section: &str,
        category: &str,
        restricted_sections: &[&str],
        restricted_categories: &[&str],
    ) -> Vec<u8> {
        let mut data = packet("PAGE_SNAPSHOT");
        for flag_val in flags {
            put_int(&mut data, i32::from(flag_val));
        }
        put_text(&mut data, section);
        put_text(&mut data, category);
        push_strings(&mut data, restricted_sections);
        push_strings(&mut data, restricted_categories);
        data
    }

    fn expect_decision(data: &[u8], allowed: bool) {
        assert_eq!(run(data), Some(i32::from(allowed).to_be_bytes().to_vec()));
    }

    #[test]
    fn page_snapshot_blocks_every_guard_and_restricted_section_or_category() {
        let clean = [true, false, false, false, false, false];
        expect_decision(
            &page_snapshot_frame(clean, "latest", "", &["private"], &["nsfw"]),
            true,
        );
        expect_decision(
            &page_snapshot_frame(clean, "latest", "safe", &["private"], &["nsfw"]),
            true,
        );
        expect_decision(
            &page_snapshot_frame(clean, "private", "", &["private"], &[]),
            false,
        );
        expect_decision(
            &page_snapshot_frame(clean, "latest", "nsfw", &[], &["nsfw"]),
            false,
        );
        for bit in 0..6 {
            let mut flags = clean;
            flags[bit] = bit != 0;
            expect_decision(&page_snapshot_frame(flags, "latest", "", &[], &[]), false);
        }

        let frame = page_snapshot_frame(clean, "latest", "", &["private"], &["nsfw"]);
        assert_eq!(run(&frame[..frame.len() - 1]), None);
        let mut trailing = frame.clone();
        trailing.push(0);
        assert_eq!(run(&trailing), None);
        let mut bad_flag = page_snapshot_frame(clean, "latest", "", &[], &[]);
        bad_flag[4 + "PAGE_SNAPSHOT".len()..4 + "PAGE_SNAPSHOT".len() + 4]
            .copy_from_slice(&2_i32.to_be_bytes());
        assert_eq!(run(&bad_flag), None);
    }

    #[test]
    fn explore_retain_blocks_every_guard() {
        let clean = [false, false, false, true, false, false, false, false, true];
        let mut frame = packet("EXPLORE_RETAIN");
        for flag_val in clean.iter().copied() {
            put_int(&mut frame, i32::from(flag_val));
        }
        expect_decision(&frame, true);
        for bit in 0..9 {
            let mut flags = clean;
            flags[bit] = !flags[bit];
            let mut blocked = packet("EXPLORE_RETAIN");
            for flag_val in flags.iter().copied() {
                put_int(&mut blocked, i32::from(flag_val));
            }
            expect_decision(&blocked, false);
        }
        for bit in 0..9 {
            let mut blocked = packet("EXPLORE_RETAIN");
            for i in 0..9 {
                put_int(&mut blocked, i32::from(i == bit));
            }
            expect_decision(&blocked, false);
        }
        // Missing trailing flag is rejected; trailing byte is rejected.
        assert_eq!(run(&frame[..frame.len() - 1]), None);
        frame.push(0);
        assert_eq!(run(&frame), None);
    }

    #[test]
    fn explore_failed_matches_all_combinations() {
        for mask in 0..32 {
            let refresh = mask & 1 != 0;
            let snapshot = mask & 2 != 0;
            let same_key = mask & 4 != 0;
            let has_items = mask & 8 != 0;
            let auth_required = mask & 16 != 0;
            let mut data = packet("EXPLORE_FAILED");
            for flag_val in [refresh, snapshot, same_key, has_items, auth_required] {
                put_int(&mut data, i32::from(flag_val));
            }
            let expected =
                i32::from((refresh || snapshot) && same_key && has_items && !auth_required);
            expect_decision(&data, expected == 1);
        }

        let mut trailing = packet("EXPLORE_FAILED");
        for _ in 0..6 {
            put_int(&mut trailing, 0);
        }
        assert_eq!(run(&trailing), None);
        assert_eq!(run(&packet("EXPLORE_FAILED")), None);
    }

    fn flag_frame(action: &str, flags: &[bool]) -> Vec<u8> {
        let mut data = packet(action);
        for &flag_val in flags {
            put_int(&mut data, i32::from(flag_val));
        }
        data
    }

    fn assert_flag_rejections(action: &str, clean: &[bool]) {
        // Malformed flag value 2 is rejected.
        let mut bad = flag_frame(action, clean);
        let offset = 4 + action.len();
        bad[offset..offset + 4].copy_from_slice(&2_i32.to_be_bytes());
        assert_eq!(run(&bad), None);
        // Trailing extra bytes are rejected.
        let mut trailing = flag_frame(action, clean);
        trailing.push(0);
        assert_eq!(run(&trailing), None);
        // Missing trailing flag is rejected.
        let frame = flag_frame(action, clean);
        assert_eq!(run(&frame[..frame.len() - 1]), None);
    }

    #[test]
    fn site_feed_tab_save_requires_every_guard() {
        let clean = [true, true, true, false, false];
        expect_decision(&flag_frame("SITE_FEED_TAB_SAVE", &clean), true);
        for bit in 0..clean.len() {
            let mut flags = clean;
            flags[bit] = !flags[bit];
            expect_decision(&flag_frame("SITE_FEED_TAB_SAVE", &flags), false);
        }
        assert_flag_rejections("SITE_FEED_TAB_SAVE", &clean);
    }

    #[test]
    fn site_feed_begin_refresh_requires_every_guard() {
        let clean = [true, true, true];
        expect_decision(&flag_frame("SITE_FEED_BEGIN_REFRESH", &clean), true);
        for bit in 0..clean.len() {
            let mut flags = clean;
            flags[bit] = !flags[bit];
            expect_decision(&flag_frame("SITE_FEED_BEGIN_REFRESH", &flags), false);
        }
        assert_flag_rejections("SITE_FEED_BEGIN_REFRESH", &clean);
    }

    #[test]
    fn site_feed_failed_matches_all_combinations() {
        for mask in 0..32 {
            let refresh = mask & 1 != 0;
            let snapshot = mask & 2 != 0;
            let same_key = mask & 4 != 0;
            let has_items = mask & 8 != 0;
            let auth_required = mask & 16 != 0;
            let expected = (refresh || snapshot) && same_key && has_items && !auth_required;
            expect_decision(
                &flag_frame(
                    "SITE_FEED_FAILED",
                    &[refresh, snapshot, same_key, has_items, auth_required],
                ),
                expected,
            );
        }
        // Flipping either OR clause alone keeps the decision true.
        expect_decision(
            &flag_frame("SITE_FEED_FAILED", &[false, true, true, true, false]),
            true,
        );
        expect_decision(
            &flag_frame("SITE_FEED_FAILED", &[true, false, true, true, false]),
            true,
        );
        // Flipping both OR clauses becomes false.
        expect_decision(
            &flag_frame("SITE_FEED_FAILED", &[false, false, true, true, false]),
            false,
        );
        assert_flag_rejections("SITE_FEED_FAILED", &[true, false, true, true, false]);
    }

    #[test]
    fn site_feed_can_paginate_requires_every_guard() {
        let clean = [false, false, true, false, false, false, false, true];
        expect_decision(&flag_frame("SITE_FEED_CAN_PAGINATE", &clean), true);
        for bit in 0..clean.len() {
            let mut flags = clean;
            flags[bit] = !flags[bit];
            expect_decision(&flag_frame("SITE_FEED_CAN_PAGINATE", &flags), false);
        }
        assert_flag_rejections("SITE_FEED_CAN_PAGINATE", &clean);
    }

    #[test]
    fn site_dir_flags_dedup_and_project_work_end_to_end() {
        let pag_clean = [false, false, false, false, true, true];
        expect_decision(&flag_frame("SITE_DIR_CAN_PAGINATE", &pag_clean), true);
        for bit in 0..pag_clean.len() {
            let mut flags = pag_clean;
            flags[bit] = !flags[bit];
            expect_decision(&flag_frame("SITE_DIR_CAN_PAGINATE", &flags), false);
        }
        assert_flag_rejections("SITE_DIR_CAN_PAGINATE", &pag_clean);

        expect_decision(&flag_frame("SITE_DIR_BEGIN_REFRESH", &[true, true]), true);
        expect_decision(&flag_frame("SITE_DIR_BEGIN_REFRESH", &[false, true]), false);
        expect_decision(&flag_frame("SITE_DIR_BEGIN_REFRESH", &[true, false]), false);

        expect_decision(
            &flag_frame("SITE_DIR_FAILED_KEEP", &[true, true, false]),
            true,
        );
        expect_decision(
            &flag_frame("SITE_DIR_FAILED_KEEP", &[true, true, true]),
            false,
        );
        expect_decision(
            &flag_frame("SITE_DIR_FAILED_KEEP", &[false, true, false]),
            false,
        );

        let mut dedup = packet("SITE_DIR_DEDUP");
        push_strings(&mut dedup, &["a:1", "b:2"]);
        push_strings(&mut dedup, &["a:1", "c:3", "c:3", "d:4"]);
        let out = run(&dedup).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(2));
        assert_eq!((r.int(), r.int()), (Some(1), Some(3)));
        r.finish().unwrap();

        let mut proj = packet("SITE_DIR_PROJECT");
        put_text(&mut proj, "  猫 ");
        put_int(&mut proj, 0);
        put_text(&mut proj, "");
        put_int(&mut proj, 1);
        put_int(&mut proj, 2);
        // entry 0: translated differs from title, matches query "猫"
        put_text(&mut proj, "cat");
        put_text(&mut proj, "Cat");
        put_text(&mut proj, "123 works");
        put_int(&mut proj, 1);
        put_text(&mut proj, "猫耳");
        // entry 1: no match
        put_text(&mut proj, "dog");
        put_text(&mut proj, "Dog");
        put_text(&mut proj, "");
        put_int(&mut proj, 0);
        put_text(&mut proj, "");
        let out = run(&proj).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(0)); // hasMore false because query mismatch
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("猫耳"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("Cat · 123 works"));
        r.finish().unwrap();
    }
}
