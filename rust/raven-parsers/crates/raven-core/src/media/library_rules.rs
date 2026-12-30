//! Library shelf offline summary and subscription grouping rules (op 733).
use super::flag;
use crate::{
    put_int, put_text,
    wire::{indices, Reader},
};
use std::collections::{HashMap, HashSet};

fn aggregate_download_status(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    const PRIORITY: &[&str] = &[
        "COMPLETED",
        "DOWNLOADING",
        "QUEUED",
        "RETRY_WAIT",
        "PAUSED",
        "FAILED",
    ];
    let statuses = r.strings()?;
    let present: HashSet<&str> = statuses.iter().copied().collect();
    let chosen = PRIORITY
        .iter()
        .copied()
        .find(|status| present.contains(status))
        .or_else(|| statuses.first().copied())
        .unwrap_or("");
    let mut out = Vec::new();
    put_text(&mut out, chosen);
    Some(out)
}

fn offline_prep_summary(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let count = r.count()?;
    let mut ready = Vec::new();
    let mut queued = Vec::new();
    let mut missing = Vec::new();
    let mut file_only_audio = 0_i32;
    for idx in 0..count {
        let is_audio = flag(r)?;
        let is_offline_ready = flag(r)?;
        let status = r.text()?;
        if is_audio {
            file_only_audio += 1;
        } else if is_offline_ready {
            ready.push(idx);
        } else if matches!(status, "QUEUED" | "DOWNLOADING" | "PAUSED" | "RETRY_WAIT") {
            queued.push(idx);
        } else {
            missing.push(idx);
        }
    }
    let mut out = Vec::new();
    out.extend(indices(ready));
    out.extend(indices(queued));
    out.extend(indices(missing));
    put_int(&mut out, file_only_audio);
    Some(out)
}

struct SubRow<'a> {
    index: usize,
    scope: &'a str,
    slug: &'a str,
    site_id: &'a str,
    sort_order: i32,
    raw_label: &'a str,
    display_label: &'a str,
    slug_display_label: &'a str,
    source_id: &'a str,
}

struct SubGroup<'a> {
    scope: &'a str,
    slug: &'a str,
    label: &'a str,
    label_lower: String,
    coverage: i32,
    site_count: i32,
    unread_count: i32,
    min_sort_order: i32,
    row_indices: Vec<usize>,
}

fn subscription_groups(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let eligible_sites: HashSet<&str> = r.strings()?.into_iter().collect();
    let inbox_count = r.count()?;
    let mut unread_by_source: HashMap<&str, i32> = HashMap::new();
    for _ in 0..inbox_count {
        let is_tag_sub = flag(r)?;
        let is_read = flag(r)?;
        let source_id = r.text()?;
        if is_tag_sub && !is_read {
            *unread_by_source.entry(source_id).or_default() += 1;
        }
    }
    let sub_count = r.count()?;
    let mut group_order: Vec<((&str, &str), Vec<SubRow<'_>>)> = Vec::new();
    let mut group_pos: HashMap<(&str, &str), usize> = HashMap::new();
    for index in 0..sub_count {
        let row = SubRow {
            index,
            scope: r.text()?,
            slug: r.text()?,
            site_id: r.text()?,
            sort_order: r.int()?,
            raw_label: r.text()?,
            display_label: r.text()?,
            slug_display_label: r.text()?,
            source_id: r.text()?,
        };
        let key = (row.scope, row.slug);
        if let Some(&pos) = group_pos.get(&key) {
            group_order[pos].1.push(row);
        } else {
            let pos = group_order.len();
            group_pos.insert(key, pos);
            group_order.push((key, vec![row]));
        }
    }

    let mut groups: Vec<SubGroup<'_>> = group_order
        .into_iter()
        .map(|((scope, slug), mut rows)| {
            rows.sort_by(|a, b| {
                a.site_id
                    .encode_utf16()
                    .cmp(b.site_id.encode_utf16())
                    .then_with(|| a.sort_order.cmp(&b.sort_order))
                    .then_with(|| a.raw_label.encode_utf16().cmp(b.raw_label.encode_utf16()))
            });
            let mut site_ids = HashSet::new();
            let mut source_ids = HashSet::new();
            let mut min_sort_order = i32::MAX;
            for row in &rows {
                site_ids.insert(row.site_id);
                source_ids.insert(row.source_id);
                if row.sort_order < min_sort_order {
                    min_sort_order = row.sort_order;
                }
            }
            let coverage = if site_ids.len() <= 1 {
                0
            } else if eligible_sites.len() > 1
                && eligible_sites.iter().all(|s| site_ids.contains(s))
            {
                2
            } else {
                1
            };
            let label = rows
                .iter()
                .find(|row| !row.raw_label.trim().is_empty())
                .map(|row| row.display_label)
                .unwrap_or(rows[0].slug_display_label);
            let unread_count = source_ids
                .into_iter()
                .map(|src| unread_by_source.get(src).copied().unwrap_or(0))
                .sum();
            let row_indices = rows.into_iter().map(|row| row.index).collect();
            SubGroup {
                scope,
                slug,
                label,
                label_lower: label.to_lowercase(),
                coverage,
                site_count: site_ids.len() as i32,
                unread_count,
                min_sort_order,
                row_indices,
            }
        })
        .collect();

    groups.sort_by(|a, b| {
        a.min_sort_order
            .cmp(&b.min_sort_order)
            .then_with(|| {
                a.label_lower
                    .encode_utf16()
                    .cmp(b.label_lower.encode_utf16())
            })
            .then_with(|| a.scope.encode_utf16().cmp(b.scope.encode_utf16()))
            .then_with(|| a.slug.encode_utf16().cmp(b.slug.encode_utf16()))
    });

    let mut out = Vec::new();
    put_int(&mut out, groups.len() as i32);
    for group in groups {
        put_text(&mut out, &format!("{}:{}", group.scope, group.slug));
        put_text(&mut out, group.scope);
        put_text(&mut out, group.slug);
        put_text(&mut out, group.label);
        put_int(&mut out, group.coverage);
        put_int(&mut out, group.site_count);
        put_int(&mut out, group.unread_count);
        out.extend(indices(group.row_indices));
    }
    Some(out)
}

const DAY_MS: i64 = 86_400_000;

/// Howard Hinnant's exact civil-from-days conversion returning UTC `(month, day)`.
fn civil_month_day_from_utc_days(days_since_epoch: i64) -> (u32, u32) {
    let z = days_since_epoch + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as u64; // [0, 146096]
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365; // [0, 399]
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100); // [0, 365]
    let mp = (5 * doy + 2) / 153; // [0, 11]
    let day = (doy - (153 * mp + 2) / 5 + 1) as u32; // [1, 31]
    let month = if mp < 10 { mp + 3 } else { mp - 9 } as u32; // [1, 12]
    (month, day)
}

fn stats_media_kind_shares(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let mut read_pairs = || -> Option<Vec<(&str, &str)>> {
        let n = r.count()?;
        (0..n).map(|_| Some((r.text()?, r.text()?))).collect()
    };
    let watches = read_pairs()?;
    let readings = read_pairs()?;
    let favorites = read_pairs()?;
    let downloads = read_pairs()?;

    let mut kind_by_work: HashMap<&str, &str> = HashMap::new();
    for (key, kind) in watches {
        kind_by_work.insert(key, kind);
    }
    for (key, kind) in readings {
        kind_by_work.insert(key, kind);
    }
    for (key, kind) in favorites {
        kind_by_work.entry(key).or_insert(kind);
    }
    for (key, kind) in downloads {
        kind_by_work.entry(key).or_insert(kind);
    }

    const ORDER: &[&str] = &["VIDEO", "COMIC", "PHOTO", "AUDIO", "NOVEL"];
    let mut counts = [0_i32; 5];
    for kind in kind_by_work.values() {
        let idx = ORDER.iter().position(|&k| k == *kind).unwrap_or(1); // fallback COMIC
        counts[idx] += 1;
    }
    let total: i32 = counts.iter().sum();
    let mut out = Vec::new();
    if total == 0 {
        put_int(&mut out, 0);
        return Some(out);
    }
    let non_zero: Vec<(usize, i32)> = counts
        .into_iter()
        .enumerate()
        .filter(|&(_, c)| c > 0)
        .collect();
    put_int(&mut out, non_zero.len() as i32);
    for (idx, count) in non_zero {
        put_text(&mut out, ORDER[idx]);
        put_int(&mut out, count);
        put_int(&mut out, (count as f32 / total as f32).to_bits() as i32);
    }
    Some(out)
}

fn stats_daily_activity(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let now_ms = r.long()?;
    let bucket_days = r.int()?;
    let ts_count = r.count()?;
    let mut timestamps = Vec::with_capacity(ts_count);
    for _ in 0..ts_count {
        timestamps.push(r.long()?);
    }
    let row_count = r.count()?;
    let mut reading_by_day: HashMap<i64, i64> = HashMap::new();
    for _ in 0..row_count {
        let day_start_ms = r.long()?;
        let duration_ms = r.long()?;
        let _pages_read = r.int()?;
        *reading_by_day
            .entry(day_start_ms.div_euclid(DAY_MS))
            .or_default() += duration_ms;
    }
    let daily_count = r.count()?;
    let mut daily_counts: HashMap<i64, i32> = HashMap::with_capacity(daily_count);
    for _ in 0..daily_count {
        let day_start_ms = r.long()?;
        let count = r.int()?;
        daily_counts.insert(day_start_ms, count);
    }

    let mut out = Vec::new();
    if bucket_days <= 0 {
        put_int(&mut out, 0);
        return Some(out);
    }
    let bucket_len = bucket_days as usize;
    let today_day = now_ms.div_euclid(DAY_MS);
    let start_day = today_day - (bucket_days as i64 - 1);
    let mut counts = vec![0_i32; bucket_len];
    for ts in timestamps {
        if ts <= 0 {
            continue;
        }
        let offset = ts.div_euclid(DAY_MS) - start_day;
        if offset >= 0 && offset < bucket_days as i64 {
            counts[offset as usize] += 1;
        }
    }
    put_int(&mut out, bucket_days);
    for (index, bucket_count) in counts.into_iter().enumerate() {
        let day_idx = start_day + index as i64;
        let day_start_ms = day_idx * DAY_MS;
        let (month, day) = civil_month_day_from_utc_days(day_idx);
        let count = daily_counts
            .get(&day_start_ms)
            .copied()
            .unwrap_or(bucket_count);
        let duration = reading_by_day.get(&day_idx).copied().unwrap_or(0);
        out.extend(day_start_ms.to_be_bytes());
        put_text(&mut out, &format!("{month}/{day}"));
        put_int(&mut out, count);
        out.extend(duration.to_be_bytes());
    }
    Some(out)
}

fn stats_reading_daily(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let now_ms = r.long()?;
    let bucket_days = r.int()?;
    let row_count = r.count()?;
    let mut totals_by_day: HashMap<i64, (i64, i32)> = HashMap::new();
    for _ in 0..row_count {
        let day_start_ms = r.long()?;
        let duration_ms = r.long()?;
        let pages_read = r.int()?;
        let entry = totals_by_day
            .entry(day_start_ms.div_euclid(DAY_MS))
            .or_default();
        entry.0 += duration_ms;
        entry.1 += pages_read;
    }
    let mut out = Vec::new();
    if bucket_days <= 0 {
        put_int(&mut out, 0);
        return Some(out);
    }
    let today_day = now_ms.div_euclid(DAY_MS);
    let start_day = today_day - (bucket_days as i64 - 1);
    put_int(&mut out, bucket_days);
    for index in 0..bucket_days as i64 {
        let day_idx = start_day + index;
        let day_start_ms = day_idx * DAY_MS;
        let (month, day) = civil_month_day_from_utc_days(day_idx);
        let (duration, pages) = totals_by_day.get(&day_idx).copied().unwrap_or((0, 0));
        out.extend(day_start_ms.to_be_bytes());
        put_text(&mut out, &format!("{month}/{day}"));
        out.extend(duration.to_be_bytes());
        put_int(&mut out, pages);
    }
    Some(out)
}

fn stats_reading_kind_shares(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let ordered_kinds = r.strings()?;
    let entry_count = r.count()?;
    let mut totals: HashMap<&str, i64> = ordered_kinds.iter().map(|&k| (k, 0_i64)).collect();
    for _ in 0..entry_count {
        let kind = r.text()?;
        let duration_ms = r.long()?;
        if let Some(sum) = totals.get_mut(kind) {
            *sum += duration_ms.max(0);
        }
    }
    let total: i64 = ordered_kinds.iter().map(|k| totals[k]).sum();
    let mut out = Vec::new();
    if total <= 0 {
        put_int(&mut out, 0);
        return Some(out);
    }
    let non_zero: Vec<(&str, i64)> = ordered_kinds
        .into_iter()
        .filter_map(|k| {
            let dur = totals[k];
            (dur > 0).then_some((k, dur))
        })
        .collect();
    put_int(&mut out, non_zero.len() as i32);
    for (kind, duration) in non_zero {
        put_text(&mut out, kind);
        out.extend(duration.to_be_bytes());
        put_int(&mut out, (duration as f32 / total as f32).to_bits() as i32);
    }
    Some(out)
}

fn series_follow_rows(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let follow_count = r.count()?;
    let mut follows = Vec::with_capacity(follow_count);
    for idx in 0..follow_count {
        let source_key = r.text()?;
        let has_last_checked = flag(r)?;
        let last_checked_at = r.long()?;
        let created_at = r.long()?;
        follows.push((
            idx,
            source_key,
            has_last_checked.then_some(last_checked_at),
            created_at,
        ));
    }
    let inbox_count = r.count()?;
    let mut unread_by_source: HashMap<&str, Vec<(usize, i64)>> = HashMap::new();
    for idx in 0..inbox_count {
        let is_series_follow = flag(r)?;
        let is_read = flag(r)?;
        let source_id = r.text()?;
        let discovered_at = r.long()?;
        if is_series_follow && !is_read {
            unread_by_source
                .entry(source_id)
                .or_default()
                .push((idx, discovered_at));
        }
    }

    let mut rows: Vec<(usize, Vec<usize>, i64)> = follows
        .into_iter()
        .map(|(idx, source_key, last_checked_at, created_at)| {
            let mut unread = unread_by_source.remove(source_key).unwrap_or_default();
            unread.sort_by_key(|&(_, discovered_at)| discovered_at);
            let updated_at = unread
                .iter()
                .map(|&(_, d)| d)
                .max()
                .or(last_checked_at)
                .unwrap_or(created_at);
            let unread_indices = unread.into_iter().map(|(i, _)| i).collect();
            (idx, unread_indices, updated_at)
        })
        .collect();
    rows.sort_by(|a, b| b.1.len().cmp(&a.1.len()).then_with(|| b.2.cmp(&a.2)));

    let mut out = Vec::new();
    put_int(&mut out, rows.len() as i32);
    for (follow_idx, unread_indices, _) in rows {
        put_int(&mut out, follow_idx as i32);
        out.extend(indices(unread_indices));
    }
    Some(out)
}

fn favorite_tag_index(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let item_count = r.count()?;
    let mut options_order: Vec<(String, String, i32)> = Vec::new();
    let mut option_pos: HashMap<String, usize> = HashMap::new();
    let mut kept_per_item: Vec<Vec<usize>> = Vec::with_capacity(item_count);

    for _ in 0..item_count {
        let tag_count = r.count()?;
        let mut seen_item: HashSet<String> = HashSet::new();
        let mut kept: Vec<usize> = Vec::new();
        for tag_idx in 0..tag_count {
            let namespace = r.text()?;
            let slug = r.text()?;
            let label = r.text()?;
            let is_author = flag(r)?;
            if is_author {
                continue;
            }
            let key = format!("{namespace}:{}", slug.to_lowercase());
            if !seen_item.insert(key.clone()) {
                continue;
            }
            kept.push(tag_idx);
            if let Some(&pos) = option_pos.get(&key) {
                options_order[pos].2 += 1;
            } else {
                let display_label = if label.trim().is_empty() { slug } else { label };
                let pos = options_order.len();
                option_pos.insert(key.clone(), pos);
                options_order.push((key, display_label.to_owned(), 1));
            }
        }
        kept_per_item.push(kept);
    }

    options_order.sort_by(|a, b| {
        b.2.cmp(&a.2)
            .then_with(|| a.1.encode_utf16().cmp(b.1.encode_utf16()))
    });

    let mut out = Vec::new();
    put_int(&mut out, options_order.len() as i32);
    for (key, label, count) in options_order {
        put_text(&mut out, &key);
        put_text(&mut out, &label);
        put_int(&mut out, count);
    }
    put_int(&mut out, item_count as i32);
    for kept in kept_per_item {
        out.extend(indices(kept));
    }
    Some(out)
}

fn favorite_bucket_groups(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let item_count = r.count()?;
    let mut item_keys: Vec<Vec<&str>> = Vec::with_capacity(item_count);
    for _ in 0..item_count {
        item_keys.push(r.strings()?);
    }
    let bucket_count = r.count()?;
    let mut predefined: Vec<(&str, i32)> = Vec::with_capacity(bucket_count);
    let mut pos_by_key: HashMap<&str, i32> = HashMap::with_capacity(bucket_count);
    for _ in 0..bucket_count {
        let key = r.text()?;
        let position = r.int()?;
        predefined.push((key, position));
        pos_by_key.insert(key, position);
    }
    let sort_mode = r.int()?;
    let include_empty = flag(r)?;
    let ungrouped_key = r.text()?;

    let mut by_key: HashMap<&str, Vec<usize>> = HashMap::new();
    let mut ungrouped: Vec<usize> = Vec::new();
    for (idx, keys) in item_keys.into_iter().enumerate() {
        if keys.is_empty() {
            ungrouped.push(idx);
        } else {
            for key in keys {
                by_key.entry(key).or_default().push(idx);
            }
        }
    }

    let mut sections: Vec<(&str, Vec<usize>)> = match sort_mode {
        0 => {
            predefined.sort_by_key(|&(_, position)| position);
            if include_empty {
                predefined
                    .into_iter()
                    .map(|(key, _)| {
                        let list = by_key.remove(key).unwrap_or_default();
                        (key, list)
                    })
                    .collect()
            } else {
                let mut non_empty: Vec<(&str, Vec<usize>)> = by_key.into_iter().collect();
                non_empty.sort_by_key(|&(key, _)| pos_by_key.get(key).copied().unwrap_or(i32::MAX));
                non_empty
            }
        }
        1 => {
            let mut non_empty: Vec<(&str, Vec<usize>)> = by_key.into_iter().collect();
            non_empty.sort_by(|a, b| {
                a.0.to_lowercase()
                    .encode_utf16()
                    .cmp(b.0.to_lowercase().encode_utf16())
            });
            non_empty
        }
        _ => return None,
    };
    if !ungrouped.is_empty() {
        sections.push((ungrouped_key, ungrouped));
    }

    let mut out = Vec::new();
    put_int(&mut out, sections.len() as i32);
    for (key, list) in sections {
        put_text(&mut out, key);
        out.extend(indices(list));
    }
    Some(out)
}

fn image_favorites_filter(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let raw_query = r.text()?;
    let has_site_filter = flag(r)?;
    let site_filter = r.text()?;
    let has_tag_filter = flag(r)?;
    let tag_filter = r.text()?;
    let img_count = r.count()?;

    struct ImgRow<'a> {
        title: &'a str,
        site_label: &'a str,
        site_id: &'a str,
        tags: Vec<(&'a str, &'a str, &'a str)>,
    }
    let mut images = Vec::with_capacity(img_count);
    let mut tag_map: HashMap<&str, (&str, &str)> = HashMap::new();
    for _ in 0..img_count {
        let title = r.text()?;
        let site_label = r.text()?;
        let site_id = r.text()?;
        let tag_count = r.count()?;
        let mut tags = Vec::with_capacity(tag_count);
        for _ in 0..tag_count {
            let key = r.text()?;
            let label = r.text()?;
            let namespace = r.text()?;
            tag_map.entry(key).or_insert((label, namespace));
            tags.push((key, label, namespace));
        }
        images.push(ImgRow {
            title,
            site_label,
            site_id,
            tags,
        });
    }

    let mut tag_options: Vec<(&str, &str, &str)> =
        tag_map.into_iter().map(|(k, (l, ns))| (k, l, ns)).collect();
    tag_options.sort_by(|a, b| {
        a.1.encode_utf16()
            .cmp(b.1.encode_utf16())
            .then_with(|| a.2.encode_utf16().cmp(b.2.encode_utf16()))
    });
    let selected_tag_idx = if has_tag_filter {
        tag_options
            .iter()
            .position(|&(k, _, _)| k == tag_filter)
            .map(|i| i as i32)
            .unwrap_or(-1)
    } else {
        -1
    };
    let selected_key = (selected_tag_idx >= 0).then(|| tag_options[selected_tag_idx as usize].0);
    let needle = raw_query.trim().to_lowercase();
    let mut matched = Vec::new();
    for (idx, img) in images.iter().enumerate() {
        let matches_query = needle.is_empty()
            || img.title.to_lowercase().contains(&needle)
            || img.site_label.to_lowercase().contains(&needle)
            || img.site_id.to_lowercase().contains(&needle);
        let matches_site = !has_site_filter || img.site_id == site_filter;
        let matches_tag = match selected_key {
            None => true,
            Some(sel) => img.tags.iter().any(|&(k, _, _)| k == sel),
        };
        if matches_query && matches_site && matches_tag {
            matched.push(idx);
        }
    }

    let mut out = Vec::new();
    put_int(&mut out, tag_options.len() as i32);
    for (key, label, namespace) in tag_options {
        put_text(&mut out, key);
        put_text(&mut out, label);
        put_text(&mut out, namespace);
    }
    put_int(&mut out, selected_tag_idx);
    out.extend(indices(matched));
    Some(out)
}

fn shelf_detail_filter_sort(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let raw_query = r.text()?;
    let completion_filter = r.text()?;
    let has_kind_filter = flag(r)?;
    let kind_filter = r.text()?;
    let has_site_filter = flag(r)?;
    let site_filter = r.text()?;
    let has_window = flag(r)?;
    let window_ms = r.long()?;
    let now_ms = r.long()?;
    let view_sort = r.text()?;
    let entry_count = r.count()?;

    struct ShelfRow<'a> {
        idx: usize,
        title: &'a str,
        site_label: &'a str,
        site_id: &'a str,
        media_id: &'a str,
        completed: bool,
        kind: &'a str,
        added_at: i64,
        position: i32,
    }
    let mut rows = Vec::with_capacity(entry_count);
    for idx in 0..entry_count {
        rows.push(ShelfRow {
            idx,
            title: r.text()?,
            site_label: r.text()?,
            site_id: r.text()?,
            media_id: r.text()?,
            completed: flag(r)?,
            kind: r.text()?,
            added_at: r.long()?,
            position: r.int()?,
        });
    }

    if !matches!(completion_filter, "ALL" | "UNCOMPLETED" | "COMPLETED")
        || !matches!(view_sort, "MANUAL" | "NEWEST" | "OLDEST" | "TITLE_AZ")
    {
        return None;
    }
    let needle = raw_query.trim().to_lowercase();
    let mut filtered: Vec<ShelfRow<'_>> = rows
        .into_iter()
        .filter(|entry| {
            let matches_query = needle.is_empty()
                || entry.title.to_lowercase().contains(&needle)
                || entry.site_label.to_lowercase().contains(&needle)
                || entry.site_id.to_lowercase().contains(&needle)
                || entry.media_id.to_lowercase().contains(&needle);
            let matches_completion = match completion_filter {
                "ALL" => true,
                "UNCOMPLETED" => !entry.completed,
                "COMPLETED" => entry.completed,
                _ => false,
            };
            let matches_kind = !has_kind_filter || entry.kind == kind_filter;
            let matches_site = !has_site_filter || entry.site_id == site_filter;
            let matches_window = !has_window
                || (entry.added_at > 0 && now_ms.saturating_sub(entry.added_at) <= window_ms);
            matches_query && matches_completion && matches_kind && matches_site && matches_window
        })
        .collect();
    match view_sort {
        "MANUAL" => filtered.sort_by_key(|e| e.position),
        "NEWEST" => filtered.sort_by_key(|e| std::cmp::Reverse(e.added_at)),
        "OLDEST" => filtered.sort_by_key(|e| e.added_at),
        "TITLE_AZ" => {}
        _ => return None,
    }
    Some(indices(filtered.into_iter().map(|e| e.idx)))
}

pub(super) fn run(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    match r.text()? {
        "AGGREGATE_DOWNLOAD_STATUS" => aggregate_download_status(r),
        "OFFLINE_PREP_SUMMARY" => offline_prep_summary(r),
        "SUBSCRIPTION_GROUPS" => subscription_groups(r),
        "STATS_MEDIA_KIND_SHARES" => stats_media_kind_shares(r),
        "STATS_DAILY_ACTIVITY" => stats_daily_activity(r),
        "STATS_READING_DAILY" => stats_reading_daily(r),
        "STATS_READING_KIND_SHARES" => stats_reading_kind_shares(r),
        "SERIES_FOLLOW_ROWS" => series_follow_rows(r),
        "FAVORITE_TAG_INDEX" => favorite_tag_index(r),
        "FAVORITE_BUCKET_GROUPS" => favorite_bucket_groups(r),
        "IMAGE_FAVORITES_FILTER" => image_favorites_filter(r),
        "SHELF_DETAIL_FILTER_SORT" => shelf_detail_filter_sort(r),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::media;

    fn packet(action: &str) -> Vec<u8> {
        let mut out = Vec::new();
        put_text(&mut out, action);
        out
    }

    fn read_indices(r: &mut Reader<'_>) -> Vec<i32> {
        let n = r.count().unwrap();
        (0..n).map(|_| r.int().unwrap()).collect()
    }

    #[test]
    fn aggregate_download_status_respects_priority_and_fallback() {
        let call = |statuses: &[&str]| {
            let mut req = packet("AGGREGATE_DOWNLOAD_STATUS");
            put_int(&mut req, statuses.len() as i32);
            for &s in statuses {
                put_text(&mut req, s);
            }
            let out = media::run(733, &req).unwrap();
            let mut r = Reader(&out);
            let value = r.text().unwrap().to_owned();
            r.finish().unwrap();
            value
        };
        assert_eq!(call(&[]), "");
        assert_eq!(call(&["CANCELLED"]), "CANCELLED");
        assert_eq!(call(&["CANCELLED", "FAILED", "PAUSED"]), "PAUSED");
        assert_eq!(call(&["FAILED", "RETRY_WAIT", "QUEUED"]), "QUEUED");
        assert_eq!(call(&["DOWNLOADING", "COMPLETED"]), "COMPLETED");
    }

    #[test]
    fn offline_prep_summary_buckets_audio_ready_queued_and_missing() {
        let mut req = packet("OFFLINE_PREP_SUMMARY");
        let items = [
            (true, true, "COMPLETED"),
            (false, true, "FAILED"),
            (false, false, "QUEUED"),
            (false, false, "RETRY_WAIT"),
            (false, false, "PAUSED"),
            (false, false, "DOWNLOADING"),
            (false, false, "FAILED"),
            (false, false, ""),
        ];
        put_int(&mut req, items.len() as i32);
        for (audio, ready, status) in items {
            put_int(&mut req, i32::from(audio));
            put_int(&mut req, i32::from(ready));
            put_text(&mut req, status);
        }
        let out = media::run(733, &req).unwrap();
        let mut r = Reader(&out);
        assert_eq!(read_indices(&mut r), vec![1]);
        assert_eq!(read_indices(&mut r), vec![2, 3, 4, 5]);
        assert_eq!(read_indices(&mut r), vec![6, 7]);
        assert_eq!(r.int(), Some(1));
        r.finish().unwrap();
    }

    #[test]
    fn subscription_groups_handles_coverage_dedup_unread_and_sorting() {
        let mut req = packet("SUBSCRIPTION_GROUPS");
        put_int(&mut req, 2);
        put_text(&mut req, "a");
        put_text(&mut req, "b");
        // inbox
        put_int(&mut req, 4);
        for (tag_sub, read, src) in [
            (true, false, "sub:TAG:a:x"),
            (true, false, "sub:TAG:b:x"),
            (true, true, "sub:TAG:a:x"),
            (false, false, "sub:TAG:a:x"),
        ] {
            put_int(&mut req, i32::from(tag_sub));
            put_int(&mut req, i32::from(read));
            put_text(&mut req, src);
        }
        // subscriptions
        put_int(&mut req, 4);
        let subs = [
            ("TAG", "x", "b", 2, "", "", "slug-x", "sub:TAG:b:x"),
            (
                "TAG",
                "x",
                "a",
                1,
                "raw-x",
                "disp-x",
                "slug-x",
                "sub:TAG:a:x",
            ),
            (
                "TAG",
                "x",
                "a",
                3,
                "raw-x2",
                "disp-x2",
                "slug-x",
                "sub:TAG:a:x",
            ),
            (
                "AUTHOR",
                "y",
                "a",
                0,
                " ",
                "slug-y",
                "slug-y",
                "sub:AUTHOR:a:y",
            ),
        ];
        for (scope, slug, site, order, raw_label, disp_label, slug_disp, src) in subs {
            put_text(&mut req, scope);
            put_text(&mut req, slug);
            put_text(&mut req, site);
            put_int(&mut req, order);
            put_text(&mut req, raw_label);
            put_text(&mut req, disp_label);
            put_text(&mut req, slug_disp);
            put_text(&mut req, src);
        }
        let out = media::run(733, &req).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(2));
        // group 0: AUTHOR:y (sortOrder 0)
        assert_eq!(r.text(), Some("AUTHOR:y"));
        assert_eq!(r.text(), Some("AUTHOR"));
        assert_eq!(r.text(), Some("y"));
        assert_eq!(r.text(), Some("slug-y"));
        assert_eq!(r.int(), Some(0)); // SINGLE
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(0));
        assert_eq!(read_indices(&mut r), vec![3]);
        // group 1: TAG:x (sortOrder 1, ALL coverage, deduped unread = 2)
        assert_eq!(r.text(), Some("TAG:x"));
        assert_eq!(r.text(), Some("TAG"));
        assert_eq!(r.text(), Some("x"));
        assert_eq!(r.text(), Some("disp-x"));
        assert_eq!(r.int(), Some(2)); // ALL
        assert_eq!(r.int(), Some(2));
        assert_eq!(r.int(), Some(2));
        assert_eq!(read_indices(&mut r), vec![1, 2, 0]);
        r.finish().unwrap();
        assert_eq!(media::run(733, &packet("UNKNOWN")), None);
    }

    #[test]
    fn civil_month_day_handles_epoch_known_date_and_leap_year() {
        assert_eq!(civil_month_day_from_utc_days(0), (1, 1));
        assert_eq!(
            civil_month_day_from_utc_days(1_700_000_000_000_i64.div_euclid(DAY_MS)),
            (11, 14)
        );
        // 2024-02-29 is day 19782 since 1970-01-01.
        assert_eq!(civil_month_day_from_utc_days(19_782), (2, 29));
    }

    #[test]
    fn stats_media_kind_and_reading_kind_shares_match_precedence() {
        let mut req = packet("STATS_MEDIA_KIND_SHARES");
        // watches: a -> VIDEO
        put_int(&mut req, 1);
        put_text(&mut req, "s:a");
        put_text(&mut req, "VIDEO");
        // readings: a -> COMIC (overrides watch), b -> NOVEL
        put_int(&mut req, 2);
        put_text(&mut req, "s:a");
        put_text(&mut req, "COMIC");
        put_text(&mut req, "s:b");
        put_text(&mut req, "NOVEL");
        // favorites: a -> PHOTO (ignored), c -> AUDIO
        put_int(&mut req, 2);
        put_text(&mut req, "s:a");
        put_text(&mut req, "PHOTO");
        put_text(&mut req, "s:c");
        put_text(&mut req, "AUDIO");
        // downloads: d -> UNKNOWN (bucketed to COMIC)
        put_int(&mut req, 1);
        put_text(&mut req, "s:d");
        put_text(&mut req, "UNKNOWN");

        let out = media::run(733, &req).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(3));
        assert_eq!(r.text(), Some("COMIC"));
        assert_eq!(r.int(), Some(2));
        assert_eq!(f32::from_bits(r.int().unwrap() as u32), 0.5_f32);
        assert_eq!(r.text(), Some("AUDIO"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(f32::from_bits(r.int().unwrap() as u32), 0.25_f32);
        assert_eq!(r.text(), Some("NOVEL"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(f32::from_bits(r.int().unwrap() as u32), 0.25_f32);
        r.finish().unwrap();

        let mut rk = packet("STATS_READING_KIND_SHARES");
        put_int(&mut rk, 2);
        put_text(&mut rk, "COMIC");
        put_text(&mut rk, "NOVEL");
        put_int(&mut rk, 3);
        put_text(&mut rk, "COMIC");
        rk.extend(300_i64.to_be_bytes());
        put_text(&mut rk, "NOVEL");
        rk.extend(100_i64.to_be_bytes());
        put_text(&mut rk, "NOVEL");
        rk.extend((-50_i64).to_be_bytes());
        let out = media::run(733, &rk).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(2));
        assert_eq!((r.text(), r.long()), (Some("COMIC"), Some(300)));
        assert_eq!(f32::from_bits(r.int().unwrap() as u32), 0.75_f32);
        assert_eq!((r.text(), r.long()), (Some("NOVEL"), Some(100)));
        assert_eq!(f32::from_bits(r.int().unwrap() as u32), 0.25_f32);
        r.finish().unwrap();
    }

    #[test]
    fn stats_daily_activity_and_reading_daily_align_utc_buckets() {
        let now = 1_700_000_000_000_i64;
        let today = now.div_euclid(DAY_MS) * DAY_MS;

        let mut req = packet("STATS_DAILY_ACTIVITY");
        req.extend(now.to_be_bytes());
        put_int(&mut req, 3);
        put_int(&mut req, 2);
        req.extend(now.to_be_bytes());
        req.extend(0_i64.to_be_bytes()); // ignored
        put_int(&mut req, 2);
        req.extend(today.to_be_bytes());
        req.extend(120_i64.to_be_bytes());
        put_int(&mut req, 5);
        req.extend((today - 2 * DAY_MS).to_be_bytes());
        req.extend(60_i64.to_be_bytes());
        put_int(&mut req, 2);
        put_int(&mut req, 1);
        req.extend((today - DAY_MS).to_be_bytes());
        put_int(&mut req, 9);

        let out = media::run(733, &req).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(3));
        assert_eq!(
            (r.long(), r.text(), r.int(), r.long()),
            (Some(today - 2 * DAY_MS), Some("11/12"), Some(0), Some(60))
        );
        assert_eq!(
            (r.long(), r.text(), r.int(), r.long()),
            (Some(today - DAY_MS), Some("11/13"), Some(9), Some(0))
        );
        assert_eq!(
            (r.long(), r.text(), r.int(), r.long()),
            (Some(today), Some("11/14"), Some(1), Some(120))
        );
        r.finish().unwrap();

        let mut rd = packet("STATS_READING_DAILY");
        rd.extend(now.to_be_bytes());
        put_int(&mut rd, 2);
        put_int(&mut rd, 2);
        rd.extend((today - DAY_MS).to_be_bytes());
        rd.extend(30_i64.to_be_bytes());
        put_int(&mut rd, 4);
        rd.extend((today - DAY_MS).to_be_bytes());
        rd.extend(20_i64.to_be_bytes());
        put_int(&mut rd, 2);
        let out = media::run(733, &rd).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(2));
        assert_eq!(
            (r.long(), r.text(), r.long(), r.int()),
            (Some(today - DAY_MS), Some("11/13"), Some(50), Some(6))
        );
        assert_eq!(
            (r.long(), r.text(), r.long(), r.int()),
            (Some(today), Some("11/14"), Some(0), Some(0))
        );
        r.finish().unwrap();
    }

    #[test]
    fn series_follow_rows_sorts_unread_and_follows() {
        let mut req = packet("SERIES_FOLLOW_ROWS");
        put_int(&mut req, 3);
        // follow 0: no unread, lastChecked 500
        put_text(&mut req, "s:0");
        put_int(&mut req, 1);
        req.extend(500_i64.to_be_bytes());
        req.extend(100_i64.to_be_bytes());
        // follow 1: 2 unread (discovered 200, 100)
        put_text(&mut req, "s:1");
        put_int(&mut req, 0);
        req.extend(0_i64.to_be_bytes());
        req.extend(50_i64.to_be_bytes());
        // follow 2: no unread, created 900
        put_text(&mut req, "s:2");
        put_int(&mut req, 0);
        req.extend(0_i64.to_be_bytes());
        req.extend(900_i64.to_be_bytes());

        put_int(&mut req, 4);
        for (is_sf, is_read, src, disc) in [
            (true, false, "s:1", 200_i64),
            (true, false, "s:1", 100_i64),
            (true, true, "s:1", 999_i64),
            (false, false, "s:0", 999_i64),
        ] {
            put_int(&mut req, i32::from(is_sf));
            put_int(&mut req, i32::from(is_read));
            put_text(&mut req, src);
            req.extend(disc.to_be_bytes());
        }

        let out = media::run(733, &req).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(3));
        assert_eq!(r.int(), Some(1));
        assert_eq!(read_indices(&mut r), vec![1, 0]); // sorted by discovered_at asc
        assert_eq!(r.int(), Some(2));
        assert_eq!(read_indices(&mut r), Vec::<i32>::new());
        assert_eq!(r.int(), Some(0));
        assert_eq!(read_indices(&mut r), Vec::<i32>::new());
        r.finish().unwrap();
    }

    #[test]
    fn favorite_tag_index_and_bucket_groups_order_correctly() {
        let mut ti = packet("FAVORITE_TAG_INDEX");
        put_int(&mut ti, 2);
        // item 0: author ignored, duplicate slug deduped
        put_int(&mut ti, 3);
        put_text(&mut ti, "author");
        put_text(&mut ti, "a1");
        put_text(&mut ti, "Author");
        put_int(&mut ti, 1);
        put_text(&mut ti, "general");
        put_text(&mut ti, "Cat");
        put_text(&mut ti, "猫");
        put_int(&mut ti, 0);
        put_text(&mut ti, "general");
        put_text(&mut ti, "cat");
        put_text(&mut ti, "猫 dup");
        put_int(&mut ti, 0);
        // item 1: cat + dog
        put_int(&mut ti, 2);
        put_text(&mut ti, "general");
        put_text(&mut ti, "cat");
        put_text(&mut ti, "猫");
        put_int(&mut ti, 0);
        put_text(&mut ti, "general");
        put_text(&mut ti, "dog");
        put_text(&mut ti, "");
        put_int(&mut ti, 0);
        let out = media::run(733, &ti).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(2));
        assert_eq!(
            (r.text(), r.text(), r.int()),
            (Some("general:cat"), Some("猫"), Some(2))
        );
        assert_eq!(
            (r.text(), r.text(), r.int()),
            (Some("general:dog"), Some("dog"), Some(1))
        );
        assert_eq!(r.int(), Some(2));
        assert_eq!(read_indices(&mut r), vec![1]);
        assert_eq!(read_indices(&mut r), vec![0, 1]);
        r.finish().unwrap();

        let mut bg = packet("FAVORITE_BUCKET_GROUPS");
        put_int(&mut bg, 2);
        put_int(&mut bg, 1);
        put_text(&mut bg, "f2");
        put_int(&mut bg, 0);
        put_int(&mut bg, 2);
        put_text(&mut bg, "f1");
        put_int(&mut bg, 2);
        put_text(&mut bg, "f2");
        put_int(&mut bg, 1);
        put_int(&mut bg, 0);
        put_int(&mut bg, 1);
        put_text(&mut bg, "ungrouped");
        let out = media::run(733, &bg).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(3));
        assert_eq!(r.text(), Some("f2"));
        assert_eq!(read_indices(&mut r), vec![0]);
        assert_eq!(r.text(), Some("f1"));
        assert_eq!(read_indices(&mut r), Vec::<i32>::new());
        assert_eq!(r.text(), Some("ungrouped"));
        assert_eq!(read_indices(&mut r), vec![1]);
        r.finish().unwrap();
    }

    #[test]
    fn image_favorites_and_shelf_detail_filter_sort_match_contract() {
        let mut img = packet("IMAGE_FAVORITES_FILTER");
        put_text(&mut img, "  moon ");
        put_int(&mut img, 0);
        put_text(&mut img, "");
        put_int(&mut img, 1);
        put_text(&mut img, "g:night");
        put_int(&mut img, 2);
        put_text(&mut img, "Moonlight");
        put_text(&mut img, "SiteA");
        put_text(&mut img, "a");
        put_int(&mut img, 1);
        put_text(&mut img, "g:night");
        put_text(&mut img, "Night");
        put_text(&mut img, "g");
        put_text(&mut img, "Sun");
        put_text(&mut img, "SiteA");
        put_text(&mut img, "a");
        put_int(&mut img, 0);
        let out = media::run(733, &img).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(1));
        assert_eq!(
            (r.text(), r.text(), r.text()),
            (Some("g:night"), Some("Night"), Some("g"))
        );
        assert_eq!(r.int(), Some(0));
        assert_eq!(read_indices(&mut r), vec![0]);
        r.finish().unwrap();

        let mut sd = packet("SHELF_DETAIL_FILTER_SORT");
        put_text(&mut sd, "");
        put_text(&mut sd, "UNCOMPLETED");
        put_int(&mut sd, 0);
        put_text(&mut sd, "");
        put_int(&mut sd, 0);
        put_text(&mut sd, "");
        put_int(&mut sd, 1);
        sd.extend(100_i64.to_be_bytes());
        sd.extend(1000_i64.to_be_bytes());
        put_text(&mut sd, "NEWEST");
        put_int(&mut sd, 3);
        for (title, done, added, pos) in [
            ("Old", 0, 800_i64, 0),
            ("Done", 1, 990_i64, 1),
            ("New", 0, 950_i64, 2),
        ] {
            put_text(&mut sd, title);
            put_text(&mut sd, "Site");
            put_text(&mut sd, "s");
            put_text(&mut sd, "m");
            put_int(&mut sd, done);
            put_text(&mut sd, "COMIC");
            sd.extend(added.to_be_bytes());
            put_int(&mut sd, pos);
        }
        let out = media::run(733, &sd).unwrap();
        let mut r = Reader(&out);
        assert_eq!(read_indices(&mut r), vec![2]);
        r.finish().unwrap();
    }
}
