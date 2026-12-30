//! Novel paragraph formatting, visual-width pagination, and full-text search (op 732).
use super::flag;
use crate::{put_int, put_text, wire::Reader};

fn format_paragraph(raw: &str, indent_chars: i32) -> String {
    let trimmed = raw
        .trim_start_matches(|c: char| c.is_whitespace() || c == '\u{3000}')
        .trim_end();
    if trimmed.is_empty() {
        return String::new();
    }
    let indent = indent_chars.clamp(0, 4) as usize;
    let mut out = String::with_capacity(indent * '\u{3000}'.len_utf8() + trimmed.len());
    for _ in 0..indent {
        out.push('\u{3000}');
    }
    out.push_str(trimmed);
    out
}

fn wrap_paragraph_lines(text: &str, chars_per_line: i32) -> Vec<&str> {
    if text.is_empty() {
        return Vec::new();
    }
    let limit = chars_per_line as f32;
    let mut lines = Vec::new();
    let mut start = 0;
    let mut visual_units = 0.0_f32;
    for (idx, ch) in text.char_indices() {
        visual_units += if (ch as u32) <= 0x7F {
            0.55_f32
        } else {
            ch.len_utf16() as f32
        };
        if visual_units >= limit {
            let end = idx + ch.len_utf8();
            lines.push(&text[start..end]);
            start = end;
            visual_units = 0.0_f32;
        }
    }
    if start < text.len() {
        lines.push(&text[start..]);
    }
    lines
}

fn format_cmd(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let raw = r.text()?;
    let indent = r.int()?;
    let mut out = Vec::new();
    put_text(&mut out, &format_paragraph(raw, indent));
    Some(out)
}

fn paginate_cmd(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let has_title = flag(r)?;
    let chars_per_line = r.int()?;
    let lines_per_page = r.int()?;
    let indent_chars = r.int()?;
    let gap = f32::from_bits(r.int()? as u32);
    if !gap.is_finite() {
        return None;
    }
    let block_count = r.count()?;
    let mut blocks = Vec::with_capacity(block_count);
    for _ in 0..block_count {
        blocks.push((flag(r)?, r.text()?));
    }

    let safe_cols = chars_per_line.max(10);
    let safe_rows = lines_per_page.max(4);
    let gap_lines = gap.max(0.2_f32);
    let mut pages: Vec<Vec<(i32, bool, i32, String)>> = Vec::new();
    let mut current: Vec<(i32, bool, i32, String)> = Vec::new();
    let mut used_lines = if has_title { 2.6_f32 } else { 0.0_f32 };

    let flush = |pages: &mut Vec<Vec<(i32, bool, i32, String)>>,
                 current: &mut Vec<(i32, bool, i32, String)>,
                 used_lines: &mut f32| {
        if !current.is_empty() {
            pages.push(std::mem::take(current));
        }
        *used_lines = 0.0_f32;
    };

    for (index, (is_image, text)) in blocks.into_iter().enumerate() {
        if is_image {
            flush(&mut pages, &mut current, &mut used_lines);
            pages.push(vec![(index as i32, true, 0, String::new())]);
            continue;
        }
        let formatted = format_paragraph(text, indent_chars);
        if formatted.is_empty() {
            continue;
        }
        let wrapped = wrap_paragraph_lines(&formatted, safe_cols);
        let mut cursor = 0usize;
        let mut char_cursor = 0i32;
        while cursor < wrapped.len() {
            let remaining_rows = (safe_rows as f32 - used_lines) as i32;
            if remaining_rows <= 0 {
                flush(&mut pages, &mut current, &mut used_lines);
                continue;
            }
            let take_count = (remaining_rows as usize).min(wrapped.len() - cursor);
            let slice_text = wrapped[cursor..cursor + take_count].concat();
            let slice_len_utf16 = slice_text.encode_utf16().count() as i32;
            current.push((index as i32, false, char_cursor, slice_text));
            used_lines += take_count as f32
                + if cursor + take_count == wrapped.len() {
                    gap_lines
                } else {
                    0.0_f32
                };
            char_cursor += slice_len_utf16;
            cursor += take_count;
            if cursor < wrapped.len() || used_lines >= safe_rows as f32 {
                flush(&mut pages, &mut current, &mut used_lines);
            }
        }
    }
    flush(&mut pages, &mut current, &mut used_lines);
    if pages.is_empty() {
        pages.push(Vec::new());
    }

    let mut out = Vec::new();
    put_int(&mut out, pages.len() as i32);
    for page in pages {
        put_int(&mut out, page.len() as i32);
        for (block_idx, is_image, offset, slice) in page {
            put_int(&mut out, block_idx);
            put_int(&mut out, i32::from(is_image));
            put_int(&mut out, offset);
            put_text(&mut out, &slice);
        }
    }
    Some(out)
}

fn utf16_slice(text: &str, start_u16: usize, end_u16: usize) -> (usize, usize) {
    let mut pos_u16 = 0usize;
    let mut start_byte = text.len();
    let mut end_byte = text.len();
    let mut start_set = false;
    for (byte_idx, ch) in text.char_indices() {
        if !start_set && pos_u16 >= start_u16 {
            start_byte = byte_idx;
            start_set = true;
        }
        if pos_u16 >= end_u16 {
            end_byte = byte_idx;
            break;
        }
        pos_u16 += ch.len_utf16();
    }
    if !start_set {
        start_byte = text.len();
    }
    (start_byte, end_byte.max(start_byte))
}

fn snippet(text: &str, start_u16: usize, end_u16: usize, radius: usize) -> String {
    let total_u16 = text.encode_utf16().count();
    let from = start_u16.saturating_sub(radius);
    let to = end_u16.saturating_add(radius).min(total_u16);
    let (sb, eb) = utf16_slice(text, from, to);
    let mut out = String::new();
    if from > 0 {
        out.push('…');
    }
    out.push_str(&text[sb..eb]);
    if to < total_u16 {
        out.push('…');
    }
    out
}

fn fold_with_offsets(text: &str) -> (String, Vec<usize>, Vec<usize>) {
    let mut folded = String::with_capacity(text.len());
    let mut folded_boundaries = Vec::with_capacity(text.len() + 1);
    let mut orig_u16 = Vec::with_capacity(text.len() + 1);
    let mut u16_pos = 0usize;
    for ch in text.chars() {
        folded_boundaries.push(folded.len());
        orig_u16.push(u16_pos);
        let mut buf = [0u8; 4];
        let s = ch.encode_utf8(&mut buf);
        folded.push_str(&crate::search::fold(s));
        u16_pos += ch.len_utf16();
    }
    folded_boundaries.push(folded.len());
    orig_u16.push(u16_pos);
    (folded, folded_boundaries, orig_u16)
}

fn search_cmd(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let raw_query = r.text()?;
    let max_hits = usize::try_from(r.int()?).ok()?;
    let radius = usize::try_from(r.int()?).ok()?;
    let chapter_count = r.count()?;
    let query = raw_query.trim();
    let active = query.encode_utf16().count() >= 2 && max_hits > 0;
    let folded_query = if active {
        crate::search::fold(query)
    } else {
        String::new()
    };

    let mut hits: Vec<(i32, i32, i32, i32, String)> = Vec::new();
    for ch_idx in 0..chapter_count {
        let block_count = r.count()?;
        for blk_idx in 0..block_count {
            let is_paragraph = flag(r)?;
            let text = r.text()?;
            if !active || !is_paragraph || hits.len() >= max_hits {
                continue;
            }
            let (folded, boundaries, orig_u16) = fold_with_offsets(text);
            let mut from_byte = 0usize;
            while hits.len() < max_hits {
                let Some(rel) = folded[from_byte..].find(&folded_query) else {
                    break;
                };
                let match_start = from_byte + rel;
                let match_end = match_start + folded_query.len();
                let (Ok(si), Ok(ei)) = (
                    boundaries.binary_search(&match_start),
                    boundaries.binary_search(&match_end),
                ) else {
                    from_byte = match_start + 1;
                    continue;
                };
                let start_u16 = orig_u16[si];
                let end_u16 = orig_u16[ei];
                hits.push((
                    ch_idx as i32,
                    blk_idx as i32,
                    start_u16 as i32,
                    end_u16 as i32,
                    snippet(text, start_u16, end_u16, radius),
                ));
                from_byte = match_end;
            }
        }
    }

    let mut out = Vec::new();
    put_int(&mut out, hits.len() as i32);
    for (ch_idx, blk_idx, start_u16, end_u16, snip) in hits {
        put_int(&mut out, ch_idx);
        put_int(&mut out, blk_idx);
        put_int(&mut out, start_u16);
        put_int(&mut out, end_u16);
        put_text(&mut out, &snip);
    }
    Some(out)
}

pub(super) fn run(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    match r.text()? {
        "FORMAT_PARAGRAPH" => format_cmd(r),
        "PAGINATE" => paginate_cmd(r),
        "SEARCH" => search_cmd(r),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::media;

    fn packet(action: &str) -> Vec<u8> {
        let mut data = Vec::new();
        put_text(&mut data, action);
        data
    }

    #[test]
    fn format_paragraph_trims_and_prepends_fullwidth_indent() {
        for (raw, indent, expected) in [
            ("  \u{3000}正文第一段  ", 2, "\u{3000}\u{3000}正文第一段"),
            ("\u{3000}\u{3000}无缩进文本", 0, "无缩进文本"),
            ("  \u{3000}  ", 2, ""),
            ("abc", 9, "\u{3000}\u{3000}\u{3000}\u{3000}abc"),
        ] {
            let mut data = packet("FORMAT_PARAGRAPH");
            put_text(&mut data, raw);
            put_int(&mut data, indent);
            let out = media::run(732, &data).unwrap();
            assert_eq!(Reader(&out).text(), Some(expected));
        }
    }

    #[test]
    fn paginate_splits_long_paragraph_and_isolates_images() {
        let long = "这是一段很长的轻小说测试正文，用来验证横向分页计算不会丢失任何文字内容，并且能够均匀切分到多个页面中。第二句继续补充长度确保超过单页容量限制。";
        let mut data = packet("PAGINATE");
        put_int(&mut data, 1); // has_title
        put_int(&mut data, 16);
        put_int(&mut data, 5);
        put_int(&mut data, 2);
        put_int(&mut data, 0.5_f32.to_bits() as i32);
        put_int(&mut data, 3);
        put_int(&mut data, 0);
        put_text(&mut data, long);
        put_int(&mut data, 1);
        put_text(&mut data, "");
        put_int(&mut data, 0);
        put_text(&mut data, "插图之后的段落。");

        let out = media::run(732, &data).unwrap();
        let mut r = Reader(&out);
        let page_count = r.int().unwrap() as usize;
        assert!(page_count >= 3);
        let mut first_block = String::new();
        let mut saw_image = false;
        for _ in 0..page_count {
            let item_count = r.int().unwrap() as usize;
            for _ in 0..item_count {
                let blk = r.int().unwrap();
                let is_img = r.int().unwrap() == 1;
                let _offset = r.int().unwrap();
                let slice = r.text().unwrap();
                if blk == 0 {
                    first_block.push_str(slice);
                }
                if is_img {
                    assert_eq!(item_count, 1);
                    saw_image = true;
                }
            }
        }
        assert!(r.finish().is_some());
        assert!(saw_image);
        assert_eq!(first_block, format!("\u{3000}\u{3000}{long}"));
    }

    #[test]
    fn search_matches_case_insensitively_and_consumes_trailing_chapters() {
        let mut data = packet("SEARCH");
        put_text(&mut data, "raven");
        put_int(&mut data, 1); // cap at 1 hit
        put_int(&mut data, 6);
        put_int(&mut data, 2);
        put_int(&mut data, 2);
        put_int(&mut data, 0); // image
        put_text(&mut data, "ignored raven");
        put_int(&mut data, 1); // paragraph
        put_text(&mut data, "The Raven flies at night.");
        put_int(&mut data, 1);
        put_int(&mut data, 1);
        put_text(&mut data, "Another raven waits.");

        let out = media::run(732, &data).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(4));
        assert_eq!(r.int(), Some(9));
        assert_eq!(r.text(), Some("The Raven flies…"));
        assert!(r.finish().is_some());

        // Short query still consumes full frame cleanly.
        let mut short = packet("SEARCH");
        put_text(&mut short, "r");
        put_int(&mut short, 10);
        put_int(&mut short, 6);
        put_int(&mut short, 1);
        put_int(&mut short, 1);
        put_int(&mut short, 1);
        put_text(&mut short, "raven");
        let out = media::run(732, &short).unwrap();
        assert_eq!(Reader(&out).int(), Some(0));
    }
}
