use crate::{
    put_text,
    wire::{indices, Reader},
};
use std::collections::{HashSet, VecDeque};
mod discovery;
mod dual;
mod filters;
pub(crate) use filters::fold;
mod results;
mod rewrite;
#[cfg(not(target_arch = "wasm32"))]
mod sort;

#[cfg(not(target_arch = "wasm32"))]
pub fn sort_policy(data: &[u8]) -> Option<Vec<u8>> {
    sort::run(data)
}

fn space(c: char) -> bool {
    (c.is_whitespace() && c != '\u{85}') || ('\u{1c}'..='\u{1f}').contains(&c)
}

fn token_end(s: &str) -> usize {
    let mut chars = s.char_indices().peekable();
    let mut quote = false;
    while let Some((i, c)) = chars.next() {
        if !quote && space(c) {
            return i;
        }
        if c == '"' {
            quote = !quote;
        }
        if c == '\\' && matches!(chars.peek(), Some((_, '"' | '\\'))) {
            chars.next();
        }
    }
    s.len()
}

fn exclusions(query: &str) -> Vec<u8> {
    let mut positive = String::new();
    let mut tags = Vec::new();
    let mut rest = query;
    let mut changed = false;
    while !rest.is_empty() {
        let start = rest.trim_start_matches(space);
        if start.is_empty() {
            positive.push_str(rest);
            break;
        }
        let native = start
            .strip_prefix('$')
            .and_then(|body| body.find('$'))
            .filter(|&pos| pos != 0)
            .map(|pos| pos + 2)
            .filter(|&end| start[end..].chars().next().is_none_or(space));
        let end = native.unwrap_or_else(|| token_end(start));
        let token = &start[..end];
        let tag = match token.strip_prefix('-') {
            Some(t) => Some(
                t.strip_prefix('"')
                    .and_then(|s| s.strip_suffix('"'))
                    .unwrap_or(t),
            ),
            None if native.is_some()
                && token
                    .get(..6)
                    .is_some_and(|s| s.eq_ignore_ascii_case("$-tag:")) =>
            {
                Some(&token[6..end - 1])
            }
            _ => None,
        };
        let next = &start[end..];
        if let Some(raw) = tag {
            changed = true;
            let name = raw.trim_matches(space);
            if !name.is_empty() {
                tags.push(name);
            }
        } else {
            positive.push_str(&rest[..rest.len() - next.len()]);
        }
        rest = next;
    }
    let mut result = Vec::new();
    put_text(
        &mut result,
        if changed {
            positive.trim_matches(space)
        } else {
            query
        },
    );
    for name in tags {
        put_text(&mut result, name);
    }
    result
}

fn work_title(title: &str) -> String {
    // Record the innermost pair of each kind. For crossing groups the leftmost
    // matched opening wins, exactly as in the original single regex replacement.
    let brackets = [('[', ']'), ('(', ')'), ('【', '】'), ('（', '）')];
    let mut open = [None; 4];
    let mut spans = Vec::new();
    for (i, c) in title.char_indices() {
        for (slot, &(left, right)) in brackets.iter().enumerate() {
            if c == left {
                open[slot] = Some(i);
            }
            if c == right {
                if let Some(begin) = open[slot].take() {
                    spans.push((begin, i + c.len_utf8()));
                }
            }
        }
    }
    spans.sort_unstable();
    let mut text = String::new();
    let mut cursor = 0;
    for (a, b) in spans {
        if a < cursor {
            continue;
        }
        text.push_str(&title[cursor..a]);
        text.push(' ');
        cursor = b;
    }
    text.push_str(&title[cursor..]);
    let normalized = text.split_whitespace().collect::<Vec<_>>().join(" ");
    if normalized.is_empty() {
        title.trim_matches(space).to_owned()
    } else {
        normalized
    }
}

// A queue visits each result once, even when one source is much longer than all others.
fn interleave(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut buckets = VecDeque::new();
    let mut base = 0usize;
    for _ in 0..r.count()? {
        let keys = r.strings()?;
        let n = keys.len();
        if n > 0 {
            buckets.push_back((base, keys.into_iter()));
        }
        base += n;
    }
    r.finish()?;
    let mut seen = HashSet::with_capacity(base);
    let mut order = Vec::with_capacity(base);
    while let Some((index, mut bucket)) = buckets.pop_front() {
        if seen.insert(bucket.next()?) {
            order.push(index);
        }
        if bucket.len() != 0 {
            buckets.push_back((index + 1, bucket));
        }
    }
    Some(indices(order))
}

pub fn run(kind: i32, data: &[u8]) -> Option<Vec<u8>> {
    match kind {
        12 => interleave(Reader(data)),
        18 => dual::merge(Reader(data)),
        19 => rewrite::terms(std::str::from_utf8(data).ok()?),
        26 => results::trending(Reader(data)),
        27 => results::visible_order(Reader(data)),
        28 => results::page(Reader(data)),
        29 => discovery::supplements(Reader(data)),
        90 => discovery::interests(Reader(data)),
        91 => filters::choices(Reader(data)),
        92 => filters::filter(Reader(data)),
        93 => discovery::unread(Reader(data)),
        10 => Some(exclusions(std::str::from_utf8(data).ok()?)),
        11 => {
            let text = std::str::from_utf8(data).ok()?;
            let mut out = Vec::new();
            put_text(&mut out, &work_title(text));
            Some(out)
        }
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_int;

    #[test]
    fn quoted_native_dsl_and_interleaving() {
        let out = exclusions(
            r#"  long-form "quoted \"-term\" text" -first  $-TAG:two words$  -"fandom name"  exact  phrase  "#,
        );
        let mut r = Reader(&out);
        assert_eq!(
            r.text(),
            Some(r#"long-form "quoted \"-term\" text"  exact  phrase"#)
        );
        for name in ["first", "two words", "fandom name"] {
            assert_eq!(r.text(), Some(name));
        }
        assert_eq!(r.finish(), Some(()));
        assert_eq!(work_title(" A [one]【two】（3）(4) B "), "A B");
        assert_eq!(work_title("[Only]"), "[Only]");
        assert_eq!(work_title("A [b [c] d]"), "A [b d]");
        let mut data = Vec::new();
        put_int(&mut data, 3);
        for bucket in [&["a", "b", "c"][..], &[], &["b", "d"]] {
            put_int(&mut data, bucket.len() as i32);
            for key in bucket {
                put_text(&mut data, key);
            }
        }
        assert_eq!(run(12, &data), Some(indices([0, 3, 4, 2])));
        data.pop();
        assert!(run(12, &data).is_none());
    }
}
