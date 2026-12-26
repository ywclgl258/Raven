use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::{SubtitleTrack, VideoStream};

use crate::transport::default_media_headers;

const FORMAT_FOLDER_NAMES: &[&str] = &[
    "mp3", "wav", "flac", "m4a", "ogg", "opus", "aac", "audio", "lossless", "mp3版", "wav版",
];
const SCRIPT_EXTENSIONS: &[&str] = &["txt", "pdf", "md", "rtf"];
const STREAM_EXT_PRIORITY: &[&str] = &["mp3", "m4a", "ogg", "opus", "flac", "wav", "aac"];
const DOWNLOAD_EXT_PRIORITY: &[&str] = &["flac", "wav", "mp3", "m4a", "ogg", "opus", "aac"];
const SUBTITLE_FORMATS: &[&str] = &["vtt", "lrc", "srt", "ass"];
const AUDIO_EXTENSIONS: &[&str] = &["mp3", "wav", "flac", "m4a", "ogg", "opus", "aac"];
const SUBTITLE_LANGUAGES: &[&str] = &[
    "zh", "zh-cn", "zh-tw", "zh-hans", "zh-hant", "chs", "cht", "ja", "en",
];

pub struct TrackSummary {
    pub streams: Vec<VideoStream>,
    pub download_streams: Vec<VideoStream>,
    pub subtitles: Vec<SubtitleTrack>,
    pub subtitle_count: u32,
    pub script_count: u32,
    pub image_count: u32,
    pub total_duration_seconds: u32,
}

struct RawAudioTrack {
    title: String,
    folder_path: String,
    folder_group: String,
    stem: String,
    stream_url: String,
    download_url: String,
    extension: String,
    site_download_extension: Option<String>,
    duration_seconds: u32,
    order: usize,
}

struct SidecarSubtitle {
    stem_lower: String,
    folder: String,
    group: String,
    audio_extension: Option<String>,
    track: SubtitleTrack,
}

struct Collector {
    audio: Vec<RawAudioTrack>,
    sidecars: Vec<SidecarSubtitle>,
    subtitle_count: u32,
    script_count: u32,
    image_count: u32,
    next_order: usize,
}

impl Collector {
    fn new() -> Self {
        Self {
            audio: Vec::new(),
            sidecars: Vec::new(),
            subtitle_count: 0,
            script_count: 0,
            image_count: 0,
            next_order: 0,
        }
    }

    fn alloc_order(&mut self) -> usize {
        let out = self.next_order;
        self.next_order += 1;
        out
    }
}

pub fn parse_track_tree(root_nodes: &[String]) -> TrackSummary {
    let mut collector = Collector::new();
    for node in root_nodes {
        walk_track_node(node, "", &mut collector);
    }

    // Group tracks by (folder_group, stem) preserving first-seen group order.
    let mut groups: Vec<(String, String, Vec<usize>)> = Vec::new();
    for (idx, track) in collector.audio.iter().enumerate() {
        if let Some((_, _, indices)) = groups
            .iter_mut()
            .find(|(g, s, _)| g == &track.folder_group && s == &track.stem)
        {
            indices.push(idx);
        } else {
            groups.push((track.folder_group.clone(), track.stem.clone(), vec![idx]));
        }
    }

    let mut stream_best: Vec<usize> = groups
        .iter()
        .filter_map(|(_, _, indices)| {
            indices
                .iter()
                .copied()
                .min_by_key(|&i| ext_rank(&collector.audio[i].extension, STREAM_EXT_PRIORITY))
        })
        .collect();
    stream_best.sort_by_key(|&i| collector.audio[i].order);

    let mut download_indices: Vec<usize> = Vec::new();
    for (_, _, indices) in &groups {
        let mut native: Vec<usize> = indices
            .iter()
            .copied()
            .filter(|&i| collector.audio[i].site_download_extension.is_some())
            .collect();
        if native.is_empty() {
            if let Some(best) = indices
                .iter()
                .copied()
                .min_by_key(|&i| ext_rank(&collector.audio[i].extension, DOWNLOAD_EXT_PRIORITY))
            {
                download_indices.push(best);
            }
        } else {
            native.sort_by_key(|&i| {
                let ext = collector.audio[i]
                    .site_download_extension
                    .as_deref()
                    .unwrap_or("");
                ext_rank(ext, DOWNLOAD_EXT_PRIORITY)
            });
            download_indices.extend(native);
        }
    }

    let headers = default_media_headers();
    let mut matched_subtitles: Vec<SubtitleTrack> = Vec::new();
    let mut streams: Vec<VideoStream> = Vec::with_capacity(stream_best.len());
    let mut total_duration_seconds: u32 = 0;

    for idx in stream_best {
        let track = &collector.audio[idx];
        let stem_lower = track.stem.to_lowercase();
        let group_count = groups
            .iter()
            .filter(|(_, s, _)| s.to_lowercase() == stem_lower)
            .count();
        let track_subs = match_subtitles(
            &collector.sidecars,
            &stem_lower,
            &track.folder_path,
            &track.folder_group,
            &track.extension,
            group_count == 1,
        );
        let has_sub = !track_subs.is_empty();
        for sub in track_subs {
            if !matched_subtitles.iter().any(|existing| existing.url == sub.url) {
                matched_subtitles.push(sub);
            }
        }
        total_duration_seconds = total_duration_seconds.saturating_add(track.duration_seconds);
        streams.push(VideoStream {
            label: format_track_label(track, has_sub),
            url: track.stream_url.clone(),
            quality_height: None,
            mime_type: audio_mime_hint(&track.extension).map(|m| m.to_string()),
            is_hls: false,
            headers: headers.clone(),
        });
    }

    // Also include any unmatched sidecar subtitles so callers never lose valid subtitle URLs.
    for sidecar in &collector.sidecars {
        if !matched_subtitles
            .iter()
            .any(|existing| existing.url == sidecar.track.url)
        {
            matched_subtitles.push(sidecar.track.clone());
        }
    }

    let download_streams: Vec<VideoStream> = download_indices
        .into_iter()
        .map(|idx| {
            let track = &collector.audio[idx];
            let native_ext = track.site_download_extension.as_deref();
            let ext = native_ext.unwrap_or(&track.extension);
            let mime = match native_ext {
                Some("aac") => Some("audio/aac".to_string()),
                Some("opus") => Some("audio/opus".to_string()),
                _ => audio_mime_hint(ext).map(|m| m.to_string()),
            };
            let label = if native_ext.is_some() {
                track_label(track, &track.stem)
            } else {
                format_track_label(track, false)
            };
            VideoStream {
                label,
                url: track.download_url.clone(),
                quality_height: None,
                mime_type: mime,
                is_hls: false,
                headers: headers.clone(),
            }
        })
        .collect();

    TrackSummary {
        streams,
        download_streams,
        subtitles: matched_subtitles,
        subtitle_count: collector.subtitle_count,
        script_count: collector.script_count,
        image_count: collector.image_count,
        total_duration_seconds,
    }
}

fn walk_track_node(node: &str, folder_path: &str, collector: &mut Collector) {
    let node_type = host_kit::json_get_string(node, "type")
        .unwrap_or_default()
        .to_lowercase();
    let title = host_kit::json_get_string(node, "title")
        .map(|t| host_kit::clean_text(&t))
        .unwrap_or_default();

    match node_type.as_str() {
        "folder" => {
            let children = host_kit::json_get_array(node, "children");
            let next_path = if folder_path.is_empty() {
                title
            } else if title.is_empty() {
                folder_path.to_string()
            } else {
                format!("{folder_path}/{title}")
            };
            for child in children {
                walk_track_node(&child, &next_path, collector);
            }
        }
        "audio" => collect_audio_node(node, &title, folder_path, collector),
        "text" | "other" | "subtitle" => {
            collect_text_or_subtitle_node(node, &node_type, &title, folder_path, collector);
        }
        "image" => {
            collector.image_count = collector.image_count.saturating_add(1);
        }
        _ => {}
    }
}

fn collect_audio_node(node: &str, title: &str, folder_path: &str, collector: &mut Collector) {
    let provided_download = host_kit::json_get_string(node, "mediaDownloadUrl")
        .filter(|u| is_safe_http_url(u));
    let stream_url = host_kit::json_get_string(node, "mediaStreamUrl")
        .filter(|u| is_safe_http_url(u))
        .or_else(|| provided_download.clone());
    let Some(stream_url) = stream_url else {
        return;
    };

    let title_ext = extract_extension(title);
    let url_ext = extract_url_extension(&stream_url);
    let extension = if url_ext.is_empty() {
        title_ext.clone()
    } else {
        url_ext
    };
    let site_download_extension = provided_download
        .as_deref()
        .filter(|u| is_https_url(u))
        .and_then(|u| {
            let ext = extract_url_extension(u);
            let candidate = if ext.is_empty() { &title_ext } else { &ext };
            if audio_mime_hint(candidate).is_some() {
                Some(candidate.to_string())
            } else {
                None
            }
        });
    let stem = if audio_mime_hint(&title_ext).is_some() && title.len() > title_ext.len() + 1 {
        title[..title.len() - title_ext.len() - 1].to_string()
    } else {
        title.to_string()
    };
    let duration_seconds = host_kit::json_get_string(node, "duration")
        .and_then(|s| s.parse::<f64>().ok())
        .map(|d| d.max(0.0).round() as u32)
        .unwrap_or(0);
    let order = collector.alloc_order();
    collector.audio.push(RawAudioTrack {
        title: title.to_string(),
        folder_path: folder_path.to_string(),
        folder_group: normalize_folder_group(folder_path),
        stem,
        download_url: provided_download.unwrap_or_else(|| stream_url.clone()),
        stream_url,
        extension,
        site_download_extension,
        duration_seconds,
        order,
    });
}

fn collect_text_or_subtitle_node(
    node: &str,
    node_type: &str,
    title: &str,
    folder_path: &str,
    collector: &mut Collector,
) {
    if add_sidecar_subtitle(node, title, folder_path, &normalize_folder_group(folder_path), collector)
    {
        return;
    }
    let ext = extract_extension(title);
    if SCRIPT_EXTENSIONS.iter().any(|s| *s == ext) || node_type == "text" {
        collector.script_count = collector.script_count.saturating_add(1);
    }
}

fn add_sidecar_subtitle(
    node: &str,
    title: &str,
    folder: &str,
    group: &str,
    collector: &mut Collector,
) -> bool {
    let format = title
        .rsplit_once('.')
        .map(|(_, ext)| ext.to_ascii_lowercase())
        .unwrap_or_default();
    if !SUBTITLE_FORMATS.iter().any(|f| *f == format) {
        return false;
    }
    let url = host_kit::json_get_string(node, "mediaStreamUrl")
        .filter(|u| is_https_url(u))
        .or_else(|| host_kit::json_get_string(node, "mediaDownloadUrl").filter(|u| is_https_url(u)));
    let Some(url) = url else {
        return false;
    };

    // Examples: "Track01.mp3.vtt", "Track01.lrc", "Track01.wav.zh-CN.srt".
    let mut stem = title
        .rsplit_once('.')
        .map(|(head, _)| head.trim().to_lowercase())
        .unwrap_or_default();
    let mut language = String::new();
    if let Some((head, tail)) = stem.rsplit_once('.') {
        if SUBTITLE_LANGUAGES.iter().any(|l| *l == tail) {
            language = tail.to_string();
            stem = head.to_string();
        }
    }
    let mut audio_extension: Option<String> = None;
    if let Some((head, tail)) = stem.rsplit_once('.') {
        if AUDIO_EXTENSIONS.iter().any(|e| *e == tail) {
            audio_extension = Some(tail.to_string());
            stem = head.to_string();
        }
    }
    if stem.trim().is_empty() {
        return false;
    }
    let mime_type = subtitle_mime_hint(&format).map(|m| m.to_string());
    let track_language = if language.is_empty() {
        "und".to_string()
    } else {
        language
    };
    collector.sidecars.push(SidecarSubtitle {
        stem_lower: stem,
        folder: folder.to_string(),
        group: group.to_string(),
        audio_extension,
        track: SubtitleTrack {
            label: title.to_string(),
            language: track_language,
            url,
            mime_type,
        },
    });
    collector.subtitle_count = collector.subtitle_count.saturating_add(1);
    true
}

fn match_subtitles(
    sidecars: &[SidecarSubtitle],
    stem_lower: &str,
    folder: &str,
    group: &str,
    extension: &str,
    unique_group: bool,
) -> Vec<SubtitleTrack> {
    let candidates: Vec<&SidecarSubtitle> = sidecars
        .iter()
        .filter(|s| s.stem_lower == stem_lower)
        .collect();
    if candidates.is_empty() {
        return Vec::new();
    }
    let in_folder: Vec<&SidecarSubtitle> = candidates
        .iter()
        .copied()
        .filter(|s| s.folder.eq_ignore_ascii_case(folder))
        .collect();
    let in_group = if in_folder.is_empty() {
        candidates
            .iter()
            .copied()
            .filter(|s| s.group.eq_ignore_ascii_case(group))
            .collect()
    } else {
        in_folder
    };
    let mut matches = if in_group.is_empty() {
        if unique_group {
            candidates
        } else {
            Vec::new()
        }
    } else {
        in_group
    };
    matches.sort_by_key(|s| {
        if s.audio_extension.as_deref() == Some(extension) {
            0
        } else {
            1
        }
    });
    let mut out: Vec<SubtitleTrack> = Vec::new();
    for m in matches {
        if !out.iter().any(|existing| existing.url == m.track.url) {
            out.push(m.track.clone());
        }
    }
    out
}

fn ext_rank(ext: &str, priority: &[&str]) -> usize {
    priority
        .iter()
        .position(|p| p.eq_ignore_ascii_case(ext))
        .unwrap_or(priority.len())
}

fn normalize_folder_group(folder_path: &str) -> String {
    if folder_path.trim().is_empty() {
        return String::new();
    }
    let mut segments: Vec<&str> = folder_path
        .split('/')
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .collect();
    if let Some(last) = segments.last() {
        let lower = last.to_lowercase();
        if FORMAT_FOLDER_NAMES.iter().any(|f| *f == lower) {
            segments.pop();
        }
    }
    segments.join("/")
}

fn format_track_label(track: &RawAudioTrack, matched_subtitle: bool) -> String {
    let mut decorated = String::from(&track.title);
    if matched_subtitle {
        decorated.push_str(" [字幕]");
    }
    if track.duration_seconds > 0 {
        decorated.push_str(" (");
        decorated.push_str(&format_clock_duration(track.duration_seconds));
        decorated.push(')');
    }
    track_label(track, &decorated)
}

fn track_label(track: &RawAudioTrack, title: &str) -> String {
    if track.folder_path.is_empty() {
        title.to_string()
    } else {
        format!("{} · {}", track.folder_path, title)
    }
}

pub fn audio_mime_hint(ext: &str) -> Option<&'static str> {
    match ext.to_ascii_lowercase().as_str() {
        "mp3" => Some("audio/mpeg"),
        "wav" => Some("audio/wav"),
        "flac" => Some("audio/flac"),
        "m4a" | "aac" => Some("audio/mp4"),
        "ogg" | "opus" => Some("audio/ogg"),
        _ => None,
    }
}

fn subtitle_mime_hint(ext: &str) -> Option<&'static str> {
    match ext {
        "vtt" => Some("text/vtt"),
        "srt" => Some("application/x-subrip"),
        "lrc" => Some("text/plain"),
        "ass" => Some("text/x-ssa"),
        _ => None,
    }
}

pub fn format_clock_duration(seconds: u32) -> String {
    let hours = seconds / 3600;
    let mins = (seconds % 3600) / 60;
    let secs = seconds % 60;
    if hours > 0 {
        format!("{hours}:{mins:02}:{secs:02}")
    } else {
        format!("{mins:02}:{secs:02}")
    }
}

fn extract_url_extension(url: &str) -> String {
    let without_query = url.split(['?', '#']).next().unwrap_or(url);
    let last_seg = without_query.rsplit('/').next().unwrap_or(without_query);
    extract_extension(last_seg)
}

fn extract_extension(raw: &str) -> String {
    let Some((_, ext)) = raw.rsplit_once('.') else {
        return String::new();
    };
    let lower = ext.to_ascii_lowercase();
    if (1..=5).contains(&lower.len()) && lower.chars().all(|c| c.is_ascii_alphanumeric()) {
        lower
    } else {
        String::new()
    }
}

fn is_https_url(url: &str) -> bool {
    url.starts_with("https://")
}

fn is_safe_http_url(url: &str) -> bool {
    url.starts_with("https://") || url.starts_with("http://")
}
