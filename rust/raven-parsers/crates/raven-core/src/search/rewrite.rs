use crate::put_text;
use regex::Regex;
use std::sync::LazyLock;

static PROTECTED: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"\$[^$\s]+\$?|"[^"]*""#).unwrap());
static GROUPS: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"\[[^\]]*\]|\([^)]*\)|【[^】]*】|〔[^〕]*〕").unwrap());
static PUNCT: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"[[:punct:]，。、；：！？“”‘’·]+").unwrap());

// ART and desktop differ on non-ASCII spacing and punctuation classes. Let
// the platform handle ambiguous inputs and literal placeholder characters.
pub(super) fn terms(query: &str) -> Option<Vec<u8>> {
    if query.contains(['\u{1}', '\u{2}'])
        || query.chars().any(|c| !c.is_ascii() && c.is_whitespace())
    {
        return None;
    }
    let mut masked = String::new();
    let mut tokens = Vec::new();
    let mut offset = 0;
    for m in PROTECTED.find_iter(query) {
        masked.push_str(&query[offset..m.start()]);
        masked.push('\u{1}');
        masked.push_str(&tokens.len().to_string());
        masked.push('\u{2}');
        tokens.push(m.as_str());
        offset = m.end();
    }
    masked.push_str(&query[offset..]);
    let cleaned = GROUPS.replace_all(&masked, " ");
    let cleaned = PUNCT.replace_all(&cleaned, " ");
    let mut restored = String::new();
    let mut text = cleaned.as_ref();
    while let Some((before, rest)) = text.split_once('\u{1}') {
        restored.push_str(before);
        let (n, tail) = rest.split_once('\u{2}')?;
        restored.push_str(tokens.get(n.parse::<usize>().ok()?)?);
        text = tail;
    }
    restored.push_str(text);
    let stripped = restored.split_whitespace().collect::<Vec<_>>().join(" ");
    let mut best = "";
    let mut length = 0;
    let mut count = 0;
    for token in masked.split_whitespace() {
        count += 1;
        if token.starts_with('\u{1}') && token.ends_with('\u{2}') {
            continue;
        }
        if matches!(
            token.to_ascii_lowercase().as_str(),
            "的" | "了" | "和" | "与" | "在" | "是" | "a" | "an" | "the" | "of" | "and"
        ) {
            continue;
        }
        let n = token.encode_utf16().count();
        if n > length {
            best = token;
            length = n;
        }
    }
    let core = if count < 2 || best == query { "" } else { best };
    let mut out = Vec::new();
    put_text(&mut out, &stripped);
    put_text(&mut out, core);
    Some(out)
}

#[test]
fn protects_quoted_phrases_selects_first_longest_and_counts_utf16_units() {
    use crate::wire::Reader;
    for (query, stripped, core) in [
        (
            "[x] book, $tag:Voice$ \"abc def\"",
            "book $tag:Voice$ \"abc def\"",
            "book,",
        ),
        ("the 猫 犬", "the 猫 犬", "猫"),
        ("a 🪶 x", "a 🪶 x", "🪶"),
        ("a \"two words\"", "a \"two words\"", ""),
        ("[C104]【同人】A", "A", ""),
    ] {
        let bytes = terms(query).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!((r.text(), r.text()), (Some(stripped), Some(core)));
        r.finish().unwrap();
    }
}
