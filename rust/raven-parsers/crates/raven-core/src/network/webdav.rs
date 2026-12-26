//! WebDAV Depth: 0 probes, strong validators and conditional writes.
use crate::{put_int, put_text, wire::Reader};
use quick_xml::{escape::resolve_xml_entity, events::Event, name::ResolveResult, NsReader};
use reqwest::Url;

fn strong(tag: &str) -> bool {
    matches!(tag.as_bytes(), [b'"', inner @ .., b'"'] if inner.iter().all(|b| matches!(b, b'!' | b'#'..=b'~')))
}

fn status(line: &str) -> Option<i32> {
    let mut words = line.split_ascii_whitespace();
    words.next()?.strip_prefix("HTTP/")?;
    words
        .next()?
        .parse()
        .ok()
        .filter(|n| (100..600).contains(n))
}

// A getetag belongs only to its successful propstat on this exact resource.
// Never use a server-provided href as a request destination.
fn depth_zero(xml: &str, target: &Url, directory: bool) -> Option<(i32, String)> {
    if xml.len() > 256 * 1024 || target.scheme() != "https" {
        return None;
    }
    let mut reader = NsReader::from_str(xml);
    reader.config_mut().expand_empty_elements = true;
    let mut path = Vec::new();
    let mut root = false;
    let mut response = false;
    let mut href = false;
    let mut text = String::new();
    let mut code = None;
    let mut prop_code = None;
    let mut prop_tag = None;
    let mut success = false;
    let mut failure = None;
    let mut tag = None;
    loop {
        let (ns, event) = reader.read_resolved_event().ok()?;
        match event {
            Event::DocType(_) => return None,
            Event::Start(node) => {
                if path.len() >= 32 || matches!(ns, ResolveResult::Unknown(_)) {
                    return None;
                }
                let name = match ns {
                    ResolveResult::Bound(n) if n.as_ref() != "DAV:" => "",
                    _ => match node.local_name().as_ref() {
                        "multistatus" => "multistatus",
                        "response" => "response",
                        "href" => "href",
                        "status" => "status",
                        "propstat" => "propstat",
                        "prop" => "prop",
                        "getetag" => "getetag",
                        _ => "",
                    },
                };
                match path.as_slice() {
                    [] if root || name != "multistatus" => return None,
                    [] => root = true,
                    ["multistatus"] if name == "response" => {
                        if response {
                            return None;
                        }
                        response = true;
                    }
                    [.., "href" | "status" | "getetag"] => return None,
                    _ => {}
                }
                path.push(name);
                text.clear();
            }
            Event::End(_) => {
                let value = text.trim();
                match path.as_slice() {
                    ["multistatus", "response", "href"] => {
                        let url = target.join(value).ok()?;
                        if href
                            || value.is_empty()
                            || url.origin() != target.origin()
                            || !url.username().is_empty()
                            || url.password().is_some()
                            || url.fragment().is_some()
                            || url.query().is_some() && url.query() != target.query()
                            || url.path() != target.path()
                                && !(directory
                                    && url.path().trim_end_matches('/')
                                        == target.path().trim_end_matches('/'))
                        {
                            return None;
                        }
                        href = true;
                    }
                    ["multistatus", "response", "status"] => {
                        if code.replace(status(value)?).is_some() {
                            return None;
                        }
                    }
                    ["multistatus", "response", "propstat", "status"] => {
                        if prop_code.replace(status(value)?).is_some() {
                            return None;
                        }
                    }
                    ["multistatus", "response", "propstat", "prop", "getetag"] => {
                        if prop_tag.replace(value.to_owned()).is_some() {
                            return None;
                        }
                    }
                    ["multistatus", "response", "propstat"] => {
                        let result = prop_code.take()?;
                        if (200..300).contains(&result) {
                            success = true;
                            if let Some(value) = prop_tag.take() {
                                if tag.replace(value).is_some() {
                                    return None;
                                }
                            }
                        } else {
                            failure = Some(result);
                            prop_tag = None;
                        }
                    }
                    _ => {}
                }
                path.pop()?;
                text.clear();
            }
            Event::Eof => {
                if !root || !path.is_empty() {
                    return None;
                }
                // Lightweight servers sometimes return an empty multistatus on a connectivity probe.
                if directory && !response {
                    return Some((207, String::new()));
                }
                if !href || code.is_some() && (success || failure.is_some()) {
                    return None;
                }
                let result = if success { 200 } else { code.or(failure)? };
                return Some((result, tag.filter(|s| strong(s)).unwrap_or_default()));
            }
            event => {
                let mut buf = [0; 4];
                let part: &str = match &event {
                    Event::Text(t) => t,
                    Event::CData(t) => t,
                    Event::GeneralRef(r) => match r.resolve_char_ref().ok()? {
                        Some(c) => c.encode_utf8(&mut buf),
                        None => resolve_xml_entity(r)?,
                    },
                    _ => continue,
                };
                if path.is_empty() && !part.trim().is_empty() {
                    return None;
                }
                text.push_str(part);
            }
        }
    }
}

pub(super) fn run(op: i32, mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    match op {
        638 => {
            let directory = super::flag(&mut r)?;
            let url = Url::parse(r.text()?).ok()?;
            let xml = r.bytes()?;
            let (code, tag) = std::str::from_utf8(xml)
                .ok()
                .and_then(|s| depth_zero(s, &url, directory))
                .unwrap_or_default();
            put_int(&mut out, code);
            put_text(&mut out, &tag);
        }
        639 => {
            let tag = r.text()?;
            let previous = r.text()?;
            let resource = r.text()?;
            let acknowledged = r.text()?;
            let valid = strong(tag);
            put_int(&mut out, i32::from(valid));
            put_int(
                &mut out,
                i32::from(
                    valid && tag == previous && !resource.is_empty() && resource == acknowledged,
                ),
            );
        }
        640 => {
            let conditional = super::flag(&mut r)?;
            let status = r.int()?;
            put_int(
                &mut out,
                i32::from(conditional && matches!(status, 409 | 412)),
            );
        }
        _ => return None,
    }
    r.finish()?;
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn webdav_probes_bind_the_successful_propstat_to_the_target() {
        let target = Url::parse("https://dav.example/vault/a").unwrap();
        let xml = r#"<d:multistatus xmlns:d="DAV:"><d:response><d:href>/vault/a</d:href>
          <d:propstat><d:prop><d:getetag>"bad"</d:getetag></d:prop><d:status>HTTP/1.1 404 Missing</d:status></d:propstat>
          <d:propstat><d:prop><d:getetag>&quot;abc&#34;</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
          </d:response></d:multistatus>"#;
        assert_eq!(
            depth_zero(xml, &target, false),
            Some((200, "\"abc\"".into()))
        );
        for invalid in [
            xml.replace("/vault/a", "https://other.example/vault/a"),
            xml.replace("/vault/a", "/vault/b"),
            xml.replace("DAV:", "other:"),
            xml.replace("abc", "&undeclared;"),
            format!("<!DOCTYPE x>{xml}"),
            format!("{xml}{xml}"),
            xml[..xml.len() - 1].to_owned(),
        ] {
            assert!(depth_zero(&invalid, &target, false).is_none());
        }
        let weak = xml.replace("&quot;", "W/&quot;");
        assert_eq!(
            depth_zero(&weak, &target, false),
            Some((200, String::new()))
        );
    }

    #[test]
    fn webdav_revisions_require_both_a_strong_tag_and_the_same_resource() {
        for (tag, resource, expected) in [
            ("\"r1\"", "a", 1),
            ("\"r1\"", "b", 0),
            ("\"r2\"", "a", 0),
            ("W/\"r1\"", "a", 0),
        ] {
            let mut packet = Vec::new();
            for field in [tag, "\"r1\"", resource, "a"] {
                put_text(&mut packet, field);
            }
            let result = run(639, Reader(&packet)).unwrap();
            assert_eq!(Reader(&result[4..]).int(), Some(expected));
            packet.push(0);
            assert!(run(639, Reader(&packet)).is_none());
        }
        for bad in ["*", "\"a b\"", "\"a\nb\"", "\"a\",\"b\"", "W/\"a\""] {
            assert!(!strong(bad));
        }
        for (conditional, status, conflict) in [(1, 409, 1), (1, 412, 1), (1, 500, 0), (0, 409, 0)]
        {
            let mut packet = Vec::new();
            put_int(&mut packet, conditional);
            put_int(&mut packet, status);
            assert_eq!(
                Reader(&run(640, Reader(&packet)).unwrap()).int(),
                Some(conflict)
            );
        }
    }
}
