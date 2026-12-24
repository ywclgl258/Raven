use super::{LazyLock, Reader, Regex};
use crate::{dom, put_int, put_text};
use scraper::{Html, Selector};
use serde_json::Value;

pub(super) fn redirect(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let search = r.text()?;
    let key = r.text()?;
    let html = r.text()?;
    r.finish()?;
    let doc = dom::document(html)?;
    let mut out = Vec::new();
    if let Some(url) = target(&doc, search, key) {
        put_int(&mut out, 1);
        put_text(&mut out, &url);
    } else {
        put_int(&mut out, 0);
    }
    Some(out)
}

fn config(script: &str) -> Option<Value> {
    let m = pattern!(r"\bwindow\.cfg\s*=\s*\{").find(script)?;
    let raw = dom::balanced(&script[m.end() - 1..], b'{', b'}')?.replace('\'', "\"");
    // Consume quoted strings whole so key-like text inside values stays untouched.
    let fields = pattern!(r#""(?:\\.|[^"\\])*"|([,{]\s*)([a-zA-Z_$][a-zA-Z0-9_$]*)(\s*:)"#);
    let json = fields.replace_all(&raw, |caps: &regex::Captures<'_>| {
        if caps.get(2).is_some() {
            format!("{}\"{}\"{}", &caps[1], &caps[2], &caps[3])
        } else {
            caps[0].to_owned()
        }
    });
    serde_json::from_str::<Value>(&json)
        .ok()
        .filter(Value::is_object)
}

fn target(doc: &Html, search: &str, key: &str) -> Option<String> {
    let scripts = Selector::parse("script:not([src])").ok()?;
    let cfg = doc
        .select(&scripts)
        .find_map(|el| config(&el.text().collect::<String>()))?;
    if cfg["base"].as_str() != Some(search) || cfg["rtype"].as_str() != Some(key) {
        return None;
    }
    let cid = cfg["cid"].as_str().filter(|id| !id.is_empty())?;
    let carrier = doc
        .select(&Selector::parse("[id]").ok()?)
        .find(|el| el.attr("id") == Some(cid))?;
    let [a, b, c] = cfg["keys"].as_array()?.as_slice() else {
        return None;
    };
    if a == b || b == c || a == c {
        return None;
    }
    let mut combined = String::new();
    for field in [a, b, c] {
        // Numeric and boolean primitives can never have the required data- prefix.
        let name = field.as_str()?;
        if !pattern!(r"^data-[a-zA-Z0-9_-]{1,64}$").is_match(name) {
            return None;
        }
        let part = carrier.attr(&name.to_ascii_lowercase())?;
        if !pattern!(r"^[a-zA-Z0-9]{1,256}$").is_match(part) {
            return None;
        }
        combined.push_str(part);
    }
    let reversed = combined.chars().rev().collect::<String>();
    Some(format!("{search}?{key}r={reversed}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    const SEARCH: &str = "https://jav.guru/searcho/";
    const PAGE: &str = r#"<div id="box" data-a="A1" data-b="b2" data-c="C3"></div>
        <script>window.cfg = {cid:'box',base:'https://jav.guru/searcho/',rtype:'sb',
        keys:['data-a','data-b','data-c']};</script>"#;

    fn request(html: &str) -> Vec<u8> {
        let mut input = Vec::new();
        for field in [SEARCH, "sb", html] {
            put_text(&mut input, field);
        }
        input
    }

    fn check(html: &str, expected: Option<&str>) {
        let output = crate::video::run(426, &request(html)).expect("valid response frame");
        let mut r = Reader(&output);
        assert_eq!(r.int(), Some(i32::from(expected.is_some())), "{html}");
        if let Some(url) = expected {
            assert_eq!(r.text(), Some(url));
        }
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn reverses_all_parts_in_config_order() {
        let url = Some("https://jav.guru/searcho/?sbr=3C2b1A");
        check(PAGE, url);
        check(&PAGE.replace("box", "x:#.,[id]"), url);
        check(&PAGE.replace("'data-a'", "'data-A'"), url);
        let json = r#"<script>window.cfg={"cid":"box","base":"https://jav.guru/searcho/",
            "rtype":"sb","keys":["data-c","data-a","data-b"]}</script>"#;
        check(
            &format!("{json}{PAGE}"),
            Some("https://jav.guru/searcho/?sbr=2b1A3C"),
        );
        let tricky = PAGE.replace("box", "x,{cid:foo}");
        check(&tricky, url);
    }

    #[test]
    fn rejects_invalid_fields_and_tokens() {
        for (from, to) in [
            ("'data-b'", "'data-a'"),
            ("'data-b'", "'data-b!'"),
            ("'data-b'", "true"),
            ("'data-b',", ""),
            ("'data-b'", "'data-b','data-d'"),
            ("data-b=", "data-d="),
            ("b2", "b-2"),
            ("A1", ""),
            ("searcho/", "other/"),
            ("'sb'", "'other'"),
            ("'box'", "'missing'"),
            ("box", ""),
        ] {
            check(&PAGE.replace(from, to), None);
        }
        check(&PAGE.replace("A1", &"A".repeat(257)), None);
        check(
            &PAGE.replace("data-a", &format!("data-{}", "a".repeat(65))),
            None,
        );
    }

    #[test]
    fn only_validates_first_parsed_inline_object() {
        check("", None);
        check("<script>window.cfg={cid:</script>", None);
        check(&PAGE.replace("<script>", "<script src='x'>"), None);
        check(&PAGE.replace("window.cfg", "mywindow.cfg"), None);
        check(&format!("<script>window.cfg={{}}</script>{PAGE}"), None);
        check(
            &format!("<script>window.cfg={{bad:}}</script>{PAGE}"),
            Some("https://jav.guru/searcho/?sbr=3C2b1A"),
        );
    }

    #[test]
    fn invalid_frames_and_oversized_documents_have_no_response() {
        let mut input = request(PAGE);
        input.push(0);
        assert_eq!(redirect(Reader(&input)), None);
        assert_eq!(redirect(Reader(&[])), None);
        assert_eq!(redirect(Reader(&request(&"<".repeat(80_001)))), None);
    }
}
