//! Bounded document parsing and Jsoup-compatible text for plain elements.
use scraper::{ElementRef, Html};

/// Compiles a static CSS selector once on first use and caches it for the process lifetime.
macro_rules! css {
    ($expr:expr) => {{
        static SELECTOR: std::sync::LazyLock<scraper::Selector> = std::sync::LazyLock::new(|| {
            scraper::Selector::parse($expr).expect("valid static CSS selector")
        });
        &*SELECTOR
    }};
}
pub(crate) use css;

pub(crate) fn document(html: &str) -> Option<Html> {
    // Avoid expensive DOM expansion on malformed tag floods.
    if html.bytes().filter(|&c| c == b'<').count() > 80_000 {
        return None;
    }
    Some(Html::parse_document(html))
}

// Rich inline markup changes Jsoup's whitespace rules. Let the caller
// delegate the complete document rather than emit differently titled rows.
pub(crate) fn plain_text(element: ElementRef<'_>) -> Option<String> {
    if element.child_elements().next().is_some() {
        return None;
    }
    let text = element
        .text()
        .collect::<String>()
        .replace(['\u{200b}', '\u{ad}'], "");
    Some(
        text.split([' ', '\r', '\n', '\t', '\u{c}', '\u{a0}'])
            .filter(|part| !part.is_empty())
            .collect::<Vec<_>>()
            .join(" ")
            .trim()
            .to_owned(),
    )
}

// Jsoup joins inline text without adding spaces. A line break or block
// creates a boundary. Script and style contents are data, not text nodes.
fn block(tag: &str) -> bool {
    matches!(
        tag,
        "html"
            | "head"
            | "body"
            | "title"
            | "script"
            | "style"
            | "noscript"
            | "template"
            | "section"
            | "article"
            | "aside"
            | "header"
            | "footer"
            | "nav"
            | "main"
            | "hgroup"
            | "h1"
            | "h2"
            | "h3"
            | "h4"
            | "h5"
            | "h6"
            | "div"
            | "p"
            | "address"
            | "blockquote"
            | "table"
            | "caption"
            | "thead"
            | "tbody"
            | "tfoot"
            | "tr"
            | "td"
            | "th"
            | "ul"
            | "ol"
            | "li"
            | "dl"
            | "dt"
            | "dd"
            | "form"
            | "fieldset"
            | "pre"
            | "hr"
            | "details"
            | "figure"
            | "figcaption"
            | "menu"
    )
}

fn boundary(tag: &str) -> bool {
    matches!(
        tag,
        "img" | "button" | "select" | "option" | "textarea" | "canvas" | "video" | "audio"
    )
}

fn space(out: &mut String) {
    if !out.is_empty() && !out.ends_with(' ') {
        out.push(' ');
    }
}

pub(crate) fn rich_text(root: ElementRef<'_>) -> Option<String> {
    let mut out = String::new();
    let mut node = *root;
    // Walk both ends of each element iteratively. Deep markup must not
    // recurse on the Android thread's stack.
    loop {
        let element = ElementRef::wrap(node);
        if let Some(el) = element {
            let tag = el.value().name();
            if block(tag)
                || tag == "br"
                || (boundary(tag) && el.text().any(|s| !s.trim().is_empty()))
            {
                space(&mut out);
            }
            if !matches!(tag, "script" | "style") {
                if let Some(child) = node.first_child() {
                    node = child;
                    continue;
                }
            }
        } else if let Some(raw) = node.value().as_text() {
            if node
                .ancestors()
                .take(6)
                .filter_map(ElementRef::wrap)
                .any(|el| matches!(el.value().name(), "pre" | "textarea" | "title"))
            {
                out.push_str(raw);
            } else {
                for ch in raw.chars() {
                    match ch {
                        '\u{200b}' | '\u{ad}' => (),
                        ' ' | '\r' | '\n' | '\t' | '\u{c}' | '\u{a0}' => space(&mut out),
                        _ => out.push(ch),
                    }
                }
            }
        }
        loop {
            if node == *root {
                let trimmed = out.trim();
                return Some(if trimmed.len() == out.len() {
                    out
                } else {
                    trimmed.to_owned()
                });
            }
            if let Some(next) = node.next_sibling() {
                if let Some(el) = ElementRef::wrap(node) {
                    let tag = el.value().name();
                    if (block(tag)
                        || boundary(tag)
                        || el.child_elements().any(|c| block(c.value().name())))
                        && (next.value().is_text()
                            || ElementRef::wrap(next).is_some_and(|e| !block(e.value().name())))
                    {
                        space(&mut out);
                    }
                }
                node = next;
                break;
            }
            node = node.parent()?;
        }
    }
}

/// Raw text with explicit line breaks for Jsoup wholeText() descriptions.
pub(crate) fn whole_text(root: ElementRef<'_>) -> Option<String> {
    let mut out = String::new();
    for node in root.descendants() {
        if let Some(raw) = node.value().as_text() {
            let parent = ElementRef::wrap(node.parent()?)?;
            if !matches!(parent.value().name(), "script" | "style") {
                out.push_str(raw);
            }
        } else if ElementRef::wrap(node).is_some_and(|e| e.value().name() == "br") {
            out.push('\n');
        }
    }
    Some(out)
}

/// First complete JavaScript delimited region, ignoring quoted delimiters and escapes.
pub(crate) fn balanced(
    source: &str,
    open: impl Into<char>,
    close: impl Into<char>,
) -> Option<&str> {
    let (open, close) = (open.into(), close.into());
    let start = source.find(open)?;
    let mut depth = 0_usize;
    let mut quote = None;
    let mut escaped = false;
    for (i, c) in source[start..].char_indices() {
        if let Some(q) = quote {
            if escaped {
                escaped = false;
            } else if c == '\\' {
                escaped = true;
            } else if c == q {
                quote = None;
            }
        } else if matches!(c, '"' | '\'' | '`') {
            quote = Some(c);
        } else if c == open {
            depth += 1;
        } else if c == close {
            depth = depth.checked_sub(1)?;
            if depth == 0 {
                return source.get(start..start + i + c.len_utf8());
            }
        }
    }
    None
}

#[test]
fn inline_labels_preserve_punctuation_and_raw_description_breaks() {
    let doc = document("<div> 原&nbsp; 作：<a><span>小</span>明</a>、<i></i>乙<br>A  B<b>!</b><script>ignored()</script><em>C</em></div>").unwrap();
    let el = doc
        .select(&scraper::Selector::parse("div").unwrap())
        .next()
        .unwrap();
    assert_eq!(rich_text(el).as_deref(), Some("原 作：小明、乙 A B! C"));
    assert_eq!(
        whole_text(el).as_deref(),
        Some(" 原\u{a0} 作：小明、乙\nA  B!C")
    );
}
