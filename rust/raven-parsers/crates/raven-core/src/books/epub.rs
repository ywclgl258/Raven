//! EPUB container and OPF index (745). No network, DTD or filesystem resolver.
use super::local;
use crate::{
    media::archive_import::{safe_name, Archive, Result, EPUB_TOTAL},
    put_int, put_text,
};
use quick_xml::{escape::resolve_xml_entity, events::Event, Reader, XmlVersion};
use std::collections::HashMap;

const INVALID: &str = "EPUB 元数据 XML 无效";
const LIMIT: &str = "EPUB 解压体积或条目数超过上限";
const CONTAINER: &str = "META-INF/container.xml";

#[derive(Default)]
struct Metadata {
    opf: String,
    title: String,
    author: String,
    items: HashMap<String, String>,
    spine: Vec<String>,
    legacy_cover: String,
    cover: String,
}

fn relative(path: &str) -> Option<String> {
    let path = path.split(['#', '?']).next()?.replace('\\', "/");
    let path = path.trim_start_matches("./");
    safe_name(path).then(|| path.to_owned())
}

fn parse(bytes: &[u8], root: &str) -> Result<Metadata> {
    let xml = local::decode(bytes, true).ok_or(INVALID)?;
    let mut reader = Reader::from_str(&xml);
    reader.config_mut().expand_empty_elements = true;
    let mut metadata = Metadata::default();
    let mut depth = 0usize;
    let mut started = false;
    let mut capture = None;
    loop {
        match reader.read_event().map_err(|_| INVALID)? {
            Event::DocType(_) => return Err("EPUB 元数据包含不受支持的 DOCTYPE"),
            Event::Start(node) => {
                let local = node.local_name();
                let name = local.as_ref();
                if depth == 0 {
                    if started || name != root {
                        return Err(INVALID);
                    }
                    started = true;
                }
                depth += 1;
                if depth > 128 {
                    return Err(LIMIT);
                }
                let mut attrs = HashMap::new();
                for attr in node.attributes() {
                    let attr = attr.map_err(|_| INVALID)?;
                    if attrs.len() >= 128 {
                        return Err(LIMIT);
                    }
                    attrs.insert(
                        attr.key.0,
                        attr.normalized_value(XmlVersion::Implicit1_0)
                            .map_err(|_| INVALID)?,
                    );
                }
                let attr = |key: &str| attrs.get(key).map(|v| v.as_ref()).unwrap_or("");
                match name {
                    "rootfile" if metadata.opf.is_empty() => {
                        metadata.opf = relative(attr("full-path")).unwrap_or_default()
                    }
                    "title" if metadata.title.is_empty() => capture = Some((depth, true)),
                    "creator" if metadata.author.is_empty() => capture = Some((depth, false)),
                    "item" if !attr("id").is_empty() => {
                        if metadata.items.len() >= 10000 {
                            return Err(LIMIT);
                        }
                        if let Some(href) = relative(attr("href")) {
                            if attr("properties")
                                .split_whitespace()
                                .any(|s| s.eq_ignore_ascii_case("cover-image"))
                            {
                                metadata.cover = attr("id").to_owned();
                            }
                            metadata.items.insert(attr("id").to_owned(), href);
                        }
                    }
                    "meta" if attr("name").eq_ignore_ascii_case("cover") => {
                        metadata.legacy_cover = attr("content").to_owned()
                    }
                    "itemref" if !attr("idref").is_empty() => {
                        if metadata.spine.len() >= 10000 {
                            return Err(LIMIT);
                        }
                        metadata.spine.push(attr("idref").to_owned());
                    }
                    _ => {}
                }
            }
            Event::End(_) => {
                if capture.is_some_and(|(d, _)| d == depth) {
                    capture = None;
                }
                depth = depth.checked_sub(1).ok_or(INVALID)?;
            }
            Event::Eof if started && depth == 0 => return Ok(metadata),
            Event::Eof => return Err(INVALID),
            event => {
                let mut c = [0; 4];
                let text: &str = match &event {
                    Event::Text(t) => t,
                    Event::CData(t) => t,
                    Event::GeneralRef(r) => match r.resolve_char_ref().map_err(|_| INVALID)? {
                        Some(ch) => ch.encode_utf8(&mut c),
                        None => resolve_xml_entity(r).ok_or(INVALID)?,
                    },
                    _ => continue,
                };
                if depth == 0 && !text.trim().is_empty() {
                    return Err(INVALID);
                }
                if let Some((_, is_title)) = capture {
                    let target = if is_title {
                        &mut metadata.title
                    } else {
                        &mut metadata.author
                    };
                    if target.len() < 1024 {
                        target.extend(text.chars().take(160));
                    }
                }
            }
        }
    }
}

pub(crate) fn index(mut archive: Archive) -> Result<Vec<u8>> {
    let container = archive.read(CONTAINER, "EPUB 缺少 META-INF/container.xml")?;
    let opf_path = parse(&container, "container")?.opf;
    if opf_path.is_empty() {
        return Err("EPUB 未声明 OPF 包文件");
    }
    let mut budget = EPUB_TOTAL - container.len() as u64;
    drop(container);
    let opf = archive.read(&opf_path, "EPUB 缺少 OPF 包文件")?;
    budget -= opf.len() as u64;
    let metadata = parse(&opf, "package")?;
    drop(opf);
    let base = opf_path.rfind('/').map_or("", |idx| &opf_path[..=idx]);
    let lookup = |id: &String| {
        let href = metadata.items.get(id)?;
        archive.get(&format!("{base}{href}"))
    };
    let mut out = vec![0, 0, 0, 1];
    put_text(&mut out, metadata.title.trim());
    put_text(&mut out, metadata.author.trim());
    let cover = lookup(&metadata.legacy_cover).or_else(|| lookup(&metadata.cover));
    put_int(&mut out, i32::from(cover.is_some()));
    if let Some(entry) = cover {
        budget = budget.checked_sub(entry.size).ok_or(LIMIT)?;
        entry.encode(&mut out)?;
    }
    let chapters: Vec<_> = metadata
        .spine
        .iter()
        .filter_map(lookup)
        .take(5000)
        .collect();
    put_int(&mut out, chapters.len() as i32);
    for entry in chapters {
        // Repeated references to a single compressed chapter also consume budget.
        budget = budget.checked_sub(entry.size).ok_or(LIMIT)?;
        entry.encode(&mut out)?;
    }
    Ok(out)
}

pub(crate) fn paragraphs(bytes: &[u8]) -> Option<Vec<u8>> {
    local::html(bytes, true)
}

#[test]
fn rejects_unsafe_metadata_and_resolves_only_xml_entities() {
    for xml in [
        "<!DOCTYPE package><package/>",
        "<package>&external;</package>",
        "<package>",
        "<package/><package/>",
    ] {
        assert!(parse(xml.as_bytes(), "package").is_err());
    }
    let xml = r#"<package><dc:title>A&amp;B&#x21;</dc:title><item href="../bad" id="bad"/><item id="a" href="./a.xhtml#part"/></package>"#;
    let m = parse(xml.as_bytes(), "package").unwrap();
    assert_eq!(m.title, "A&B!");
    assert_eq!(m.items.len(), 1);
    assert_eq!(m.items["a"], "a.xhtml");
}
