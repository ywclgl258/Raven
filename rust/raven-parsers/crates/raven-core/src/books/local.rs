//! Local novels. A request never contains the file name, metadata path or any archive data.
//! Chapter and paragraph limits use Java UTF-16 units, shared with NovelImportLimits.
use super::*;
use std::borrow::Cow;

const MAX_CHAPTERS: usize = 5000;
const MAX_PARAGRAPH: usize = 20_000;
const CHUNK: usize = 8000;

static HEADING: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(concat!(
        r"(?i)^\s*(?:第\s*[0-9零一二三四五六七八九十百千万两]+\s*[章卷回节集部篇]\b",
        r"|chapter\s+[0-9ivxlcdm]+|序章|楔子|引子|前言|尾声|后记|番外|终章)",
        r"[^\n\r\u0085\u2028\u2029]*$",
    ))
    .unwrap()
});

pub(super) fn decode(input: &[u8], raw: bool) -> Option<Cow<'_, str>> {
    // GB18030 and malformed encodings use Android's existing decoder.
    if !raw {
        return std::str::from_utf8(input).ok().map(Cow::Borrowed);
    }
    if input.starts_with(&[0xff, 0xfe]) || input.starts_with(&[0xfe, 0xff]) {
        let (units, tail) = input[2..].as_chunks::<2>();
        if !tail.is_empty() {
            return None;
        }
        let read = if input[0] == 0xff {
            u16::from_le_bytes
        } else {
            u16::from_be_bytes
        };
        let mut decoded = char::decode_utf16(units.iter().copied().map(read))
            .collect::<Result<String, _>>()
            .ok()?;
        if decoded.starts_with('\u{feff}') {
            decoded.remove(0);
        }
        Some(Cow::Owned(decoded))
    } else {
        let bytes = input.strip_prefix(b"\xef\xbb\xbf").unwrap_or(input);
        let s = std::str::from_utf8(bytes).ok()?;
        Some(Cow::Borrowed(s.strip_prefix('\u{feff}').unwrap_or(s)))
    }
}

pub fn txt(input: &[u8], raw: bool) -> Option<Vec<u8>> {
    let text = decode(input, raw)?;
    let normalized = if text.contains('\r') {
        let mut normalized = String::with_capacity(text.len());
        for (i, part) in text.split('\r').enumerate() {
            if i == 0 {
                normalized.push_str(part);
            } else {
                normalized.push('\n');
                normalized.push_str(part.strip_prefix('\n').unwrap_or(part));
            }
        }
        Cow::Owned(normalized)
    } else {
        text
    };
    let text = normalized.trim_matches(blank);
    if text.is_empty() {
        // No title or chapter fields. The host reports the localized empty-file error.
        return Some(Vec::new());
    }
    let first = text.split('\n').next()?.trim_matches(blank);
    let mut out = Vec::new();
    // Empty means to use the host's fallback book title, which is never sent to JNI.
    put_text(
        &mut out,
        if first.encode_utf16().take(61).count() <= 60 && !HEADING.is_match(first) {
            first
        } else {
            ""
        },
    );
    let mut count = 0;
    let mut previous = None;
    let mut offset = 0;
    let mut multiple = false;
    for line in text.split_inclusive('\n') {
        let start = offset;
        offset += line.len();
        let name = line.strip_suffix('\n').unwrap_or(line);
        if !HEADING.is_match(name) {
            continue;
        }
        if let Some((title, body_start)) = previous {
            multiple = true;
            count += write_chapter(&mut out, Some(title), &text[body_start..start])?;
            if count == MAX_CHAPTERS {
                return Some(out);
            }
        }
        previous = Some((name, offset));
    }
    if let Some((title, body_start)) = previous.filter(|_| multiple) {
        count += write_chapter(&mut out, Some(title), &text[body_start..])?;
    }
    if count == 0 {
        let mut rest = text;
        while !rest.is_empty() && count < MAX_CHAPTERS {
            let (chunk, tail) = rest.split_at(chunk_end(rest));
            count += write_chapter(&mut out, None, chunk)?;
            rest = tail;
        }
    }
    (count > 0).then_some(out)
}

fn blank(c: char) -> bool {
    (c.is_whitespace() && c != '\u{85}') || ('\u{1c}'..='\u{1f}').contains(&c)
}

// Never emit half a surrogate pair at a UTF-16 budget boundary.
fn prefix(text: &str, limit: usize) -> (&str, usize) {
    let mut units = 0;
    for (offset, c) in text.char_indices() {
        if units + c.len_utf16() > limit {
            return (&text[..offset], units);
        }
        units += c.len_utf16();
    }
    (text, units)
}

fn chunk_end(text: &str) -> usize {
    let mut units = 0;
    let mut last_break = None;
    for (index, c) in text.char_indices() {
        if c == '\n' && units > CHUNK / 2 {
            last_break = Some(index);
        }
        if units + c.len_utf16() > CHUNK {
            return last_break.unwrap_or(index);
        }
        units += c.len_utf16();
    }
    text.len()
}

fn write_chapter(out: &mut Vec<u8>, heading: Option<&str>, body: &str) -> Option<usize> {
    let mut lines = body
        .split('\n')
        .map(|line| line.trim_matches(blank))
        .filter(|s| !s.is_empty());
    let Some(first) = lines.next() else {
        return Some(0);
    };
    let title = match heading {
        Some(name) => prefix(name.trim_matches(blank), 80).0,
        None => prefix(first, 40).0,
    };
    put_text(out, title);
    let position = out.len();
    put_int(out, 0);
    let mut paragraphs = 0_i32;
    for line in std::iter::once(first).chain(lines) {
        let value = if line.len() <= MAX_PARAGRAPH {
            line
        } else {
            prefix(line, MAX_PARAGRAPH).0
        };
        if out.len() + 4 + value.len() > crate::MAX_BYTES {
            return None;
        }
        put_text(out, value);
        paragraphs += 1;
    }
    out[position..position + 4].copy_from_slice(&paragraphs.to_be_bytes());
    Some(1)
}

const MAX_CHAPTER_CHARS: usize = 400_000;

// Match the text-only extractor, including the order of named and numeric
// entity expansion. No DOM, script execution or external entity resolution.
static DROP: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(concat!(
        r"(?is)<(?:script\b[^>]*>.*?</script\s*>",
        r"|style\b[^>]*>.*?</style\s*>",
        r"|head\b[^>]*>.*?</head\s*>)",
    ))
    .unwrap()
});
static BREAK: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(
        r"(?i)</?(?:p|div|br|li|tr|h[1-6]|blockquote|section|article|figure|figcaption)\b[^>]*>",
    )
    .unwrap()
});
static TAG: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"<[^>]*>").unwrap());
static WHITESPACE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[\t\r\x0c\x0b]+").unwrap());
static NUMERIC: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"&#(x?)([0-9a-fA-F]+);").unwrap());

fn entities(mut text: Cow<'_, str>) -> Cow<'_, str> {
    if !text.contains('&') {
        return text;
    }
    for (entity, value) in [
        ("&nbsp;", " "),
        ("&lt;", "<"),
        ("&gt;", ">"),
        ("&quot;", "\""),
        ("&apos;", "'"),
        ("&#39;", "'"),
        ("&mdash;", "—"),
        ("&ndash;", "–"),
        ("&hellip;", "…"),
        ("&amp;", "&"),
    ] {
        if text.contains(entity) {
            text = Cow::Owned(text.replace(entity, value));
        }
    }
    if !text.contains("&#") {
        return text;
    }
    let mut start = 0;
    let mut out = String::new();
    for m in NUMERIC.captures_iter(&text) {
        let radix = if m[1].is_empty() { 10 } else { 16 };
        let Ok(code) = u32::from_str_radix(&m[2], radix) else {
            continue;
        };
        if code > 0x10ffff {
            continue;
        }
        let c = char::from_u32(code).unwrap_or(char::REPLACEMENT_CHARACTER);
        let full = m.get(0).expect("capture zero is the full numeric entity");
        out.push_str(&text[start..full.start()]);
        out.push(c);
        start = full.end();
    }
    if start == 0 {
        return text;
    }
    out.push_str(&text[start..]);
    Cow::Owned(out)
}

pub fn html(input: &[u8], chapter: bool) -> Option<Vec<u8>> {
    let mut text = decode(input, chapter)?;
    for (pattern, replacement) in [(&*DROP, " "), (&*BREAK, "\n"), (&*TAG, "")] {
        if let Cow::Owned(value) = pattern.replace_all(&text, replacement) {
            text = Cow::Owned(value);
        }
    }
    let text = entities(text);
    let mut total = 0;
    let mut out = Vec::new();
    for line in text.split('\n') {
        let s = line.trim_matches(blank);
        if s.is_empty() {
            continue;
        }
        let normalized = WHITESPACE.replace_all(s, " ");
        let (value, units) = prefix(&normalized, MAX_PARAGRAPH);
        total += units;
        if chapter && total > MAX_CHAPTER_CHARS {
            break;
        }
        if out.len() + 4 + value.len() > crate::MAX_BYTES {
            return None;
        }
        put_text(&mut out, value);
    }
    Some(out)
}

#[test]
fn xhtml_uses_the_same_two_pass_entity_rules() {
    let html = r#"<html><HEAD><title>unused</title></HEAD><style>css</style>
         <body><h1>第一章</h1><p>A&amp;B&nbsp;&#x41;&mdash;&#x1F600;</p>
         <script>bad</script><div>a<b>b</b><br>c</div>
         <p>&amp;#39; &amp;nbsp; &#x110000; &#oops; &amp;#65;</p></body></html>"#;
    let bytes = super::run(341, html.as_bytes()).unwrap();
    let mut r = Reader(&bytes);
    for field in [
        "第一章",
        "A&B A—😀",
        "ab",
        "c",
        "' &nbsp; &#x110000; &#oops; A",
    ] {
        assert_eq!(r.text(), Some(field));
    }
    assert_eq!(r.finish(), Some(()));
    let surrogate = super::run(341, b"<p>&#xD800;</p>").unwrap();
    assert_eq!(Reader(&surrogate).text(), Some("�"));
    assert_eq!(super::run(341, b"<style>x</style>"), Some(vec![]));
    assert_eq!(super::run(343, b"<p>\xff</p>"), None);
}

#[test]
fn chapter_budget_is_after_paragraph_truncation() {
    let line = format!("<p>{}</p>", "A".repeat(MAX_PARAGRAPH + 1));
    let n = MAX_CHAPTER_CHARS / MAX_PARAGRAPH;
    let input = line.repeat(n + 1);
    for (kind, expected) in [(341, n), (343, n + 1)] {
        let bytes = super::run(kind, input.as_bytes()).unwrap();
        let mut r = Reader(&bytes);
        for _ in 0..expected {
            assert_eq!(r.text().unwrap().len(), MAX_PARAGRAPH);
        }
        assert_eq!(r.finish(), Some(()));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn decoded_novels_accept_large_packets_through_the_last_byte() {
        for (kind, text) in [(342, "书名\n正文😀"), (343, "<p>正文😀</p>")] {
            let expected = run(kind, text.as_bytes()).unwrap();
            assert!(!expected.is_empty());
            let mut input = vec![b' '; crate::MAX_BYTES - text.len()];
            input.extend_from_slice(text.as_bytes());
            assert_eq!(run(kind, &input), Some(expected));
        }
    }

    #[test]
    fn raw_boms_match_decoded_text_operations() {
        for (raw, decoded, text) in [(340, 342, "书名\n正文😀"), (341, 343, "<p>正文😀</p>")]
        {
            let expected = run(decoded, text.as_bytes()).unwrap();
            let marked = format!("\u{feff}{text}");
            for bytes in [
                marked.as_bytes().to_vec(),
                marked.encode_utf16().flat_map(u16::to_le_bytes).collect(),
                marked.encode_utf16().flat_map(u16::to_be_bytes).collect(),
            ] {
                assert_eq!(run(raw, &bytes).as_ref(), Some(&expected));
            }
            for invalid in [
                b"\xef\xbb\xbf\xff".as_slice(),
                b"\xff\xfe\x00",
                b"\xfe\xff\xdc\x00",
                b"\xff\xfe\x00\xd8",
            ] {
                assert_eq!(run(raw, invalid), None);
            }
        }
    }

    #[test]
    fn raw_chapters_decode_boms_before_removing_markup() {
        let html = "\u{feff}<p>正文&#x1f600;</p>";
        let mut expected = Vec::new();
        put_text(&mut expected, "正文😀");
        for bytes in [
            html.as_bytes().to_vec(),
            html.encode_utf16().flat_map(u16::to_le_bytes).collect(),
            html.encode_utf16().flat_map(u16::to_be_bytes).collect(),
        ] {
            assert_eq!(super::html(&bytes, true).as_ref(), Some(&expected));
        }
        for chapter in [false, true] {
            assert_eq!(
                super::html(b"<head>skip</head><p>&nbsp;</p>", chapter),
                Some(vec![])
            );
            assert_eq!(txt(b" \r\n\t", chapter), Some(vec![]));
        }
        // GB18030 requires the platform decoder.
        assert_eq!(super::html(b"<p>\xb1\xbe</p>", true), None);
    }

    #[test]
    fn raw_inputs_above_text_limit_and_unicode_boundaries() {
        let prose = format!("{}😀tail", "a".repeat(CHUNK - 1));
        let bytes = txt(prose.as_bytes(), false).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some(""));
        for part in [&prose[..CHUNK - 1], "😀tail"] {
            r.text().unwrap();
            assert_eq!(r.int(), Some(1));
            assert_eq!(r.text(), Some(part));
        }
        assert_eq!(r.finish(), Some(()));
        let input = format!("{}<p>ok</p>", " ".repeat(crate::MAX_TEXT));
        let output = html(input.as_bytes(), true).unwrap();
        assert_eq!(Reader(&output).text(), Some("ok"));
        let input = format!(
            "{}A\u{2028}B\nChapter 1\u{85}text\n序章\nend",
            " ".repeat(crate::MAX_TEXT)
        );
        let output = txt(input.as_bytes(), true).unwrap();
        let mut r = Reader(&output);
        assert_eq!(r.text(), Some("A\u{2028}B"));
        assert_eq!(r.text(), Some("A\u{2028}B"));
        assert_eq!(r.int(), Some(4));
    }

    #[test]
    fn txt_boms_newlines_empty_chapters_and_roman_numerals() {
        let text = "书名\r\n第一章 标题\r 正文 \n   \n😀\r\n序章\nChapter IV: Then\nPart II\n";
        let mut expected = Vec::new();
        put_text(&mut expected, "书名");
        put_text(&mut expected, "第一章 标题");
        put_int(&mut expected, 2);
        put_text(&mut expected, "正文");
        put_text(&mut expected, "😀");
        put_text(&mut expected, "Chapter IV: Then");
        put_int(&mut expected, 1);
        put_text(&mut expected, "Part II");
        let utf8 = format!("\u{feff}{text}");
        let le = utf8
            .encode_utf16()
            .flat_map(|c| c.to_le_bytes())
            .collect::<Vec<_>>();
        let be = utf8
            .encode_utf16()
            .flat_map(|c| c.to_be_bytes())
            .collect::<Vec<_>>();
        for input in [utf8.as_bytes(), le.as_slice(), be.as_slice()] {
            assert_eq!(txt(input, true).as_deref(), Some(expected.as_slice()));
        }
        assert_eq!(txt(text.as_bytes(), false), Some(expected));
        for input in [b"\xff\xfe\x00".as_slice(), b"\xff\xfe\x00\xd8", b"\xb1\xbe"] {
            assert!(txt(input, true).is_none());
        }
    }

    #[test]
    fn txt_chunks_in_utf16_units_prefer_line_breaks() {
        let line = "😀".repeat(3000);
        let tail = "字".repeat(3000);
        let text = format!("{line}\n{tail}");
        let bytes = txt(text.as_bytes(), true).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some(""));
        for (value, title) in [(line, "😀".repeat(20)), (tail, "字".repeat(40))] {
            assert_eq!(r.text(), Some(title.as_str()));
            assert_eq!(r.int(), Some(1));
            assert_eq!(r.text(), Some(value.as_str()));
        }
        assert_eq!(r.finish(), Some(()));
        assert_eq!(prefix("A😀", 2), ("A", 1));
        assert_eq!(prefix("A😀", 3), ("A😀", 3));
        assert_eq!(
            chunk_end(&format!("{}😀", "a".repeat(CHUNK - 1))),
            CHUNK - 1
        );
    }

    #[test]
    fn heading_and_paragraph_limits_match_android() {
        let text = format!("序章\n{}\n第二章 标题\n末尾", "a".repeat(MAX_PARAGRAPH + 1));
        let bytes = txt(text.as_bytes(), true).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.text(), Some("序章"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text().unwrap().len(), MAX_PARAGRAPH);
        assert_eq!(r.text(), Some("第二章 标题"));
        let text = "第一章 标题\nx\n".repeat(MAX_CHAPTERS + 1);
        let bytes = txt(text.as_bytes(), true).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some(""));
        for _ in 0..MAX_CHAPTERS {
            assert_eq!(r.text(), Some("第一章 标题"));
            assert_eq!(r.int(), Some(1));
            assert_eq!(r.text(), Some("x"));
        }
        assert_eq!(r.finish(), Some(()));
    }
}
