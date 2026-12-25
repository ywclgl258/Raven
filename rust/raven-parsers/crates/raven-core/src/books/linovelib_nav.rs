//! Keep chapter continuation and the next book chapter separate. Only a numeric
//! subpage in the current chapter can schedule a subsequent HTTP read.
use super::*;

fn normalized(raw: &str) -> &str {
    let raw = raw.trim();
    let path = raw
        .strip_prefix("https://www.linovelib.com")
        .or_else(|| raw.strip_prefix("https://linovelib.com"))
        .unwrap_or(raw);
    if !path.starts_with('/') {
        return "";
    }
    path.split(['?', '#']).next().unwrap_or_default()
}

fn chapter(path: &str) -> Option<(&str, &str, bool)> {
    fn numeric(s: &str) -> bool {
        !s.is_empty() && s.bytes().all(|b| b.is_ascii_digit())
    }
    let (novel, name) = path
        .strip_prefix("/novel/")?
        .strip_suffix(".html")?
        .split_once('/')?;
    let (id, subpage) = match name.split_once('_') {
        Some((id, page)) if numeric(page) => (id, true),
        Some(_) => return None,
        None => (name, false),
    };
    (numeric(novel) && numeric(id)).then_some((novel, id, subpage))
}

pub(super) fn step(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let novel = r.text()?;
    let id = r.text()?;
    let first = r.int()?;
    if !matches!(first, 0 | 1) {
        return None;
    }
    let bytes = crate::linovelib::fragment(r.text()?.as_bytes())?;
    r.finish()?;
    let mut parsed = Reader(&bytes);
    let title = parsed.text()?;
    let previous = normalized(parsed.text()?);
    let next = normalized(parsed.text()?);
    let same = Some((novel, id, true));
    let previous = if first == 1 && chapter(previous) != same {
        previous
    } else {
        ""
    };
    let (next, continuation) = match chapter(next) {
        entry if entry == same => ("", next),
        Some(_) => (next, ""),
        None => ("", ""),
    };
    let mut out = Vec::with_capacity(bytes.len() + 4);
    for field in [title, previous, next, continuation] {
        put_text(&mut out, field);
    }
    out.extend_from_slice(parsed.0);
    Some(out)
}

#[test]
fn missing_content_still_schedules_the_next_subpage() {
    let mut packet = Vec::new();
    put_text(&mut packet, "2");
    put_text(&mut packet, "5");
    put_int(&mut packet, 1);
    put_text(
        &mut packet,
        r#"<h1>空页</h1><div class="mlfy_page"><a href="/novel/2/4.html">上一章</a>
        <a href="/novel/2/5_2.html?q">下一页</a></div>"#,
    );
    let bytes = super::run(332, &packet).unwrap();
    let mut r = Reader(&bytes);
    for expected in ["空页", "/novel/2/4.html", "", "/novel/2/5_2.html"] {
        assert_eq!(r.text(), Some(expected));
    }
    r.finish().unwrap();
}

#[test]
fn distinguishes_subpages_next_chapters_and_foreign_urls() {
    for (link, next, continuation) in [
        (
            "https://www.linovelib.com/novel/2/5_3.html?a#b",
            "",
            "/novel/2/5_3.html",
        ),
        ("/novel/2/6.html#chapter", "/novel/2/6.html", ""),
        ("https://linovelib.com.invalid/novel/2/5_3.html", "", ""),
        ("/novel/2/5_bad.html", "", ""),
    ] {
        let mut packet = Vec::new();
        put_text(&mut packet, "2");
        put_text(&mut packet, "5");
        put_int(&mut packet, 1);
        put_text(
            &mut packet,
            &format!(
                r#"<h1>title</h1><div id="TextContent"><p>body</p></div>
            <div class="mlfy_page"><a href="/novel/2/4.html">上一章</a><a href="{link}">下一页</a></div>"#
            ),
        );
        let bytes = super::run(332, &packet).unwrap();
        let mut r = Reader(&bytes);
        for expected in ["title", "/novel/2/4.html", next, continuation] {
            assert_eq!(r.text(), Some(expected));
        }
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("body"));
        r.finish().unwrap();
    }
}
