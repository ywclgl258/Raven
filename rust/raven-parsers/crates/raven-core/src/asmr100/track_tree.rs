//! Raw public track trees. Android revalidates every selected URL with
//! UrlSanitizer before publishing either playable or downloadable streams.
use super::{clean, select_tracks};
use crate::{put_int, put_text, MAX_BYTES};
use serde_json::Value;
use std::collections::{HashMap, HashSet};

struct Audio<'a> {
    title: String,
    stem: String,
    folder: String,
    group: String,
    stream: &'a str,
    download: &'a str,
    extension: String,
    native_ext: String,
    duration: i32,
    size: Option<i64>,
}

struct Caption<'a> {
    folder: String,
    group: String,
    ext: String,
    url: &'a str,
    title: String,
    format: String,
}

#[derive(Default)]
struct Tree<'a> {
    audio: Vec<Audio<'a>>,
    captions: HashMap<String, Vec<Caption<'a>>>,
    subtitles: i32,
    scripts: i32,
    images: i32,
    expanded: usize,
}

fn extension(raw: &str) -> String {
    raw.rsplit_once('.')
        .map(|(_, ext)| ext.to_lowercase())
        .filter(|ext| {
            (1..=5).contains(&ext.encode_utf16().count()) && ext.chars().all(char::is_alphanumeric)
        })
        .unwrap_or_default()
}

fn url_ext(url: &str, fallback: &str) -> String {
    let path = url.trim().split(['?', '#']).next().unwrap_or_default();
    let name = path
        .split_once("://")
        .and_then(|(_, rest)| rest.rsplit_once('/'))
        .map(|(_, name)| name)
        .unwrap_or_default();
    let ext = extension(name);
    if ext.is_empty() {
        fallback.to_owned()
    } else {
        ext
    }
}

fn mime(ext: &str, native: bool) -> &'static str {
    match ext {
        "mp3" => "audio/mpeg",
        "wav" => "audio/wav",
        "flac" => "audio/flac",
        "aac" if native => "audio/aac",
        "opus" if native => "audio/opus",
        "m4a" | "aac" => "audio/mp4",
        "ogg" | "opus" => "audio/ogg",
        _ => "",
    }
}

fn group(folder: &str) -> String {
    let mut parts: Vec<_> = folder
        .split('/')
        .map(str::trim)
        .filter(|p| !p.is_empty())
        .collect();
    if let Some(last) = parts.last() {
        let lower = last.to_lowercase();
        if !mime(&lower, false).is_empty()
            || matches!(lower.as_str(), "audio" | "lossless" | "mp3版" | "wav版")
        {
            parts.pop();
        }
    }
    parts.join("/")
}

fn candidate(value: &Value, allow_http: bool) -> Option<&str> {
    let url = value.as_str()?;
    let raw = url.trim();
    let (scheme, rest) = raw.split_once("://")?;
    let authority = rest.split(['/', '?', '#']).next()?;
    if !(scheme.eq_ignore_ascii_case("https") || allow_http && scheme.eq_ignore_ascii_case("http"))
        || authority.is_empty()
        || authority.contains('@')
        || raw.contains(['\\', '<', '>', '"'])
        || raw.chars().any(|c| c.is_control() || c.is_whitespace())
        || raw.encode_utf16().count() > 4096
    {
        return None;
    }
    Some(url)
}

impl<'a> Tree<'a> {
    fn collect(&mut self, node: &'a Value, folder: &str) -> Option<()> {
        let kind = node["type"].as_str().unwrap_or("").to_ascii_lowercase();
        let title = clean(node["title"].as_str().unwrap_or_default());
        match kind.as_str() {
            "folder" => {
                if let Some(children) = node["children"].as_array() {
                    let path = if folder.is_empty() {
                        title
                    } else {
                        format!("{folder}/{title}")
                    };
                    for child in children {
                        self.collect(child, &path)?;
                    }
                }
            }
            "image" => self.images += 1,
            "audio" | "text" | "subtitle" | "other" => {
                // Repeated copies of a long folder prefix must also fit the JNI memory budget.
                self.expanded = self
                    .expanded
                    .checked_add(folder.len() * 2 + title.len() * 2 + size_of::<Audio>())?;
                if self.expanded > MAX_BYTES {
                    return None;
                }
                if kind == "audio" {
                    self.audio(node, title, folder);
                } else if !self.caption(node, &title, folder)
                    && (kind == "text"
                        || matches!(extension(&title).as_str(), "txt" | "pdf" | "md" | "rtf"))
                {
                    self.scripts += 1;
                }
            }
            _ => {}
        }
        Some(())
    }

    fn audio(&mut self, node: &'a Value, title: String, folder: &str) {
        let provided = candidate(&node["mediaDownloadUrl"], true);
        let Some(stream) = candidate(&node["mediaStreamUrl"], true).or(provided) else {
            return;
        };
        let download = candidate(&node["mediaDownloadUrl"], false);
        let ext = extension(&title);
        let stem = if mime(&ext, false).is_empty() {
            &title
        } else {
            title.rsplit_once('.').map_or(&*title, |(name, _)| name)
        };
        let seconds = node["duration"]
            .as_f64()
            .or_else(|| node["duration"].as_str()?.parse().ok())
            .unwrap_or(0.0);
        let size = node["size"]
            .as_i64()
            .or_else(|| node["size"].as_str()?.parse().ok())
            .filter(|&n| n > 0);
        self.audio.push(Audio {
            stem: stem.to_owned(),
            title,
            folder: folder.to_owned(),
            group: group(folder),
            stream,
            download: download.unwrap_or(stream),
            extension: url_ext(stream, &ext),
            native_ext: download
                .map(|url| url_ext(url, &ext))
                .filter(|ext| !mime(ext, true).is_empty())
                .unwrap_or_default(),
            duration: seconds.round().max(0.0) as i32,
            size,
        });
    }

    fn caption(&mut self, node: &'a Value, title: &str, folder: &str) -> bool {
        let format = extension(title);
        if !matches!(format.as_str(), "vtt" | "lrc" | "srt" | "ass") {
            return false;
        }
        let Some(url) = candidate(&node["mediaStreamUrl"], false)
            .or_else(|| candidate(&node["mediaDownloadUrl"], false))
        else {
            return false;
        };
        let name = title
            .rsplit_once('.')
            .map(|(stem, _)| stem.trim().to_lowercase())
            .unwrap_or_default();
        let mut stem = name.as_str();
        if let Some((
            base,
            "zh" | "zh-cn" | "zh-tw" | "zh-hans" | "zh-hant" | "chs" | "cht" | "ja" | "en",
        )) = stem.rsplit_once('.')
        {
            stem = base;
        }
        let mut ext = "";
        if let Some((base, part)) = stem.rsplit_once('.') {
            if !mime(part, false).is_empty() {
                ext = part;
                stem = base;
            }
        }
        if stem.trim().is_empty() {
            return false;
        }
        self.captions
            .entry(stem.to_owned())
            .or_default()
            .push(Caption {
                folder: folder.to_lowercase(),
                group: group(folder).to_lowercase(),
                ext: ext.to_owned(),
                url,
                title: title.to_owned(),
                format,
            });
        self.subtitles += 1;
        true
    }

    fn subtitles(&self, row: &Audio, ext: &str, unique: bool) -> Vec<&Caption<'a>> {
        let Some(all) = self.captions.get(&row.stem.to_lowercase()) else {
            return vec![];
        };
        let folder = row.folder.to_lowercase();
        let group = row.group.to_lowercase();
        let exact = all.iter().any(|c| c.folder == folder);
        let same = !exact && all.iter().any(|c| c.group == group);
        let mut selected: Vec<_> = all
            .iter()
            .filter(|c| {
                if exact {
                    c.folder == folder
                } else if same {
                    c.group == group
                } else {
                    unique
                }
            })
            .collect();
        selected.sort_by_key(|c| c.ext.is_empty() || c.ext != ext);
        let mut urls = HashSet::new();
        selected.retain(|c| urls.insert(c.url));
        selected
    }

    fn write(&self, out: &mut Vec<u8>, row: &Audio, download: bool, unique: bool) -> Option<()> {
        let native = download && !row.native_ext.is_empty();
        let ext = if native {
            &row.native_ext
        } else {
            &row.extension
        };
        let subs = self.subtitles(row, ext, unique);
        let mut label = if row.folder.is_empty() {
            String::new()
        } else {
            format!("{} · ", row.folder)
        };
        if native {
            label.push_str(&row.stem);
        } else {
            label.push_str(&row.title);
            if !subs.is_empty() {
                label.push_str(" [字幕]");
            }
            let seconds = row.duration;
            if seconds > 0 {
                let (h, m, s) = (seconds / 3600, (seconds % 3600) / 60, seconds % 60);
                if h > 0 {
                    label.push_str(&format!(" ({h}:{m:02}:{s:02})"));
                } else {
                    label.push_str(&format!(" ({m:02}:{s:02})"));
                }
            }
        }
        put_text(
            out,
            &if ext.is_empty() {
                "AUDIO".to_string()
            } else {
                ext.to_uppercase()
            },
        );
        put_text(out, &label);
        put_text(out, if download { row.download } else { row.stream });
        put_text(out, mime(ext, native));
        put_int(out, i32::from(native));
        let bitrate = if download || row.duration <= 0 {
            None
        } else {
            row.size
                .map(|n| n.wrapping_mul(8) / i64::from(row.duration))
        };
        put_int(out, i32::from(bitrate.is_some()));
        if let Some(n) = bitrate {
            out.extend(n.to_be_bytes());
        }
        put_int(out, subs.len() as i32);
        for sub in subs {
            put_text(out, sub.url);
            put_text(out, &sub.title);
            put_text(out, &sub.format);
            if out.len() > MAX_BYTES {
                return None;
            }
        }
        (out.len() <= MAX_BYTES).then_some(())
    }
}

pub fn parse(input: &[u8]) -> Option<Vec<u8>> {
    let json = std::str::from_utf8(input).ok()?;
    let Ok(root) = serde_json::from_str::<Value>(json) else {
        return Some(super::response(false));
    };
    let nodes = match &root {
        Value::Array(rows) => rows.as_slice(),
        Value::Object(_) => std::slice::from_ref(&root),
        _ => return Some(super::response(false)),
    };
    let mut tree = Tree::default();
    let mut image_only = true;
    for node in nodes.iter().filter(|node| node.is_object()) {
        image_only &= node["type"].as_str() == Some("image");
        tree.collect(node, "")?;
    }
    let selected = select_tracks(tree.audio.iter().map(|a| {
        Some([
            a.group.as_str(),
            a.stem.as_str(),
            a.extension.as_str(),
            a.native_ext.as_str(),
        ])
    }))?;
    let duration = selected
        .stream
        .iter()
        .try_fold(0_i32, |t, &i| t.checked_add(tree.audio[i].duration))?;
    let mut out = super::response(true);
    for n in [
        i32::from(image_only && tree.images > 0),
        tree.subtitles,
        tree.scripts,
        tree.images,
        duration,
    ] {
        put_int(&mut out, n);
    }
    for (download, indices) in [(false, selected.stream), (true, selected.download)] {
        put_int(&mut out, indices.len() as i32);
        for index in indices {
            tree.write(
                &mut out,
                &tree.audio[index],
                download,
                selected.unique[index],
            )?;
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::parse;
    use crate::wire::Reader;

    #[test]
    fn mixed_encoding_transcript_and_download_priorities() {
        let data = br#"[
            {"type":"folder","title":"MP3","children":[
                {"type":"audio","title":"A.mp3","duration":2.5,"size":300,"mediaStreamUrl":"https://audio.test/listen"},
                {"type":"other","title":"A.mp3.zh-cn.vtt","mediaStreamUrl":"file:///wrong","mediaDownloadUrl":"https://audio.test/sub"}
            ]},
            {"type":"folder","title":"WAV","children":[
                {"type":"audio","title":"A.wav","mediaDownloadUrl":"https://audio.test/store.wav?download=1"}
            ]},
            {"type":"audio","title":"bad","mediaStreamUrl":"file:///bad"},
            {"type":"audio","title":"bad","mediaStreamUrl":"https://name@invalid.test/a"},
            {"type":"image"},{"type":"text","title":"transcript.pdf"}
        ]"#;
        let frame = parse(data).unwrap();
        let mut r = Reader(&frame);
        assert_eq!(r.int(), Some(1));
        assert_eq!(
            [r.int(), r.int(), r.int(), r.int(), r.int(), r.int()],
            [Some(0), Some(1), Some(1), Some(1), Some(3), Some(1)]
        );
        assert_eq!(
            (r.text(), r.text()),
            (Some("MP3"), Some("MP3 · A.mp3 [字幕] (00:03)"))
        );
        assert_eq!(
            (r.text(), r.text()),
            (Some("https://audio.test/listen"), Some("audio/mpeg"))
        );
        assert_eq!((r.int(), r.int(), r.long()), (Some(0), Some(1), Some(800)));
        for is_download in [false, true] {
            if is_download {
                assert_eq!(
                    (r.int(), r.text(), r.text()),
                    (Some(1), Some("WAV"), Some("WAV · A"))
                );
                assert_eq!(
                    (r.text(), r.text()),
                    (
                        Some("https://audio.test/store.wav?download=1"),
                        Some("audio/wav")
                    )
                );
                assert_eq!((r.int(), r.int()), (Some(1), Some(0)));
            }
            assert_eq!(
                (r.int(), r.text()),
                (Some(1), Some("https://audio.test/sub"))
            );
            assert_eq!((r.text(), r.text()), (Some("A.mp3.zh-cn.vtt"), Some("vtt")));
        }
        assert!(r.finish().is_some());
    }

    #[test]
    fn image_only_is_an_explicit_non_playable_result() {
        let frame = parse(br#"{"type":"image"}"#).unwrap();
        assert_eq!(
            frame,
            [1_i32, 1, 0, 0, 1, 0, 0, 0]
                .into_iter()
                .flat_map(i32::to_be_bytes)
                .collect::<Vec<_>>()
        );
        let mixed = parse(br#"[{"type":"image"},{"type":"folder"}]"#).unwrap();
        let mut r = Reader(&mixed);
        assert_eq!((r.int(), r.int()), (Some(1), Some(0)));
    }

    #[test]
    fn invalid_tree_is_distinct_from_an_empty_tree() {
        for json in ["", "bad json", "null", "42"] {
            assert_eq!(parse(json.as_bytes()), Some(vec![0; 4]));
        }
        assert_eq!(
            parse(b"[]"),
            Some([1_i32.to_be_bytes().as_slice(), &[0; 28]].concat())
        );
        assert_eq!(parse(&[255]), None);
    }
}
