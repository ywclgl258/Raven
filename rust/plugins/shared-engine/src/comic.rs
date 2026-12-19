use std::collections::HashSet;

use crate::kit_ops::{KitOps, ParsedCard, ParsedChapter, ParsedStripSlice};

pub const JM_LEGACY_FIXED_TEN_THRESHOLD: i64 = 268_850;
pub const JM_MOD_EIGHT_THRESHOLD: i64 = 421_926;
pub const JM_DEFAULT_SCRAMBLE_ID: i64 = 220_980;
pub const JM_MIN_STRIPS: u32 = 2;
pub const JM_MAX_STRIPS: u32 = 20;

/// Exact parity with v1 `JmcomicStripMath.kt`, delegating MD5 to `KitOps`
/// so guest `.wasm` plugins never bundle an MD5 crate.
pub fn compute_jm_strip_count(
    kit: &dyn KitOps,
    chapter_id: i64,
    scramble_id: i64,
    filename_stem: &str,
) -> u32 {
    if chapter_id <= 0 || chapter_id < scramble_id {
        return 0;
    }
    if chapter_id < JM_LEGACY_FIXED_TEN_THRESHOLD {
        return 10;
    }
    let digest_hex = kit.md5_hex(&format!("{chapter_id}{filename_stem}"));
    let Some(last_byte) = digest_hex.as_bytes().last().copied() else {
        return 0;
    };
    let modulus = if chapter_id < JM_MOD_EIGHT_THRESHOLD {
        10
    } else {
        8
    };
    ((last_byte as u32) % modulus) * 2 + 2
}

/// Pure geometry plan matching v1 `JmcomicStripMath.planStrips` and `raven-media-utils`.
pub fn plan_jm_strip_slices(width: u32, height: u32, strip_count: u32) -> Vec<ParsedStripSlice> {
    if width == 0 || height == 0 || !(JM_MIN_STRIPS..=JM_MAX_STRIPS).contains(&strip_count) {
        return Vec::new();
    }
    if height < strip_count {
        return Vec::new();
    }
    let base_height = height / strip_count;
    let remainder = height % strip_count;
    let mut slices = Vec::with_capacity(strip_count as usize);

    for i in 0..strip_count {
        let slice_height = if i == 0 {
            base_height + remainder
        } else {
            base_height
        };
        let source_top = height - (i + 1) * base_height - if i == 0 { remainder } else { 0 };
        let destination_top = if i == 0 {
            0
        } else {
            remainder + i * base_height
        };
        slices.push(ParsedStripSlice {
            source_top,
            destination_top,
            height: slice_height,
        });
    }
    slices
}

pub fn parse_numbered_next_page(
    kit: &dyn KitOps,
    html: &str,
    current_page: u32,
    next_selector: &str,
) -> Option<u32> {
    if kit.html_select_first_attr(html, next_selector, "href").is_some() {
        return Some(current_page.saturating_add(1));
    }
    None
}

pub fn dedup_chapters_in_order(chapters: Vec<ParsedChapter>) -> Vec<ParsedChapter> {
    let mut seen = HashSet::new();
    let mut out = Vec::with_capacity(chapters.len());
    for mut ch in chapters {
        let key = if ch.id.is_empty() {
            ch.url.clone()
        } else {
            ch.id.clone()
        };
        if seen.insert(key) {
            ch.order = out.len() as u32;
            out.push(ch);
        }
    }
    out
}

/// Interleaves and deduplicates dual-language feeds (matching v1 `DualLanguageMerger`).
pub fn merge_dual_language_cards(primary: Vec<ParsedCard>, secondary: Vec<ParsedCard>) -> Vec<ParsedCard> {
    let mut seen = HashSet::new();
    let mut out = Vec::with_capacity(primary.len() + secondary.len());
    let mut p_iter = primary.into_iter();
    let mut s_iter = secondary.into_iter();

    loop {
        let next_p = p_iter.next();
        let next_s = s_iter.next();
        if next_p.is_none() && next_s.is_none() {
            break;
        }
        if let Some(card) = next_p {
            let key = format!("{}:{}", card.site_id, card.id);
            if seen.insert(key) {
                out.push(card);
            }
        }
        if let Some(card) = next_s {
            let key = format!("{}:{}", card.site_id, card.id);
            if seen.insert(key) {
                out.push(card);
            }
        }
    }
    out
}
