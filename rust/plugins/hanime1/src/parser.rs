use std::collections::HashSet;

use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::raven_shared_engine::video::{
    extract_stream_urls_from_html_or_packed, parse_duration_seconds, parse_quality_height,
};
use raven_shared_kit::raven_shared_engine::{KitOps, ParsedCard, ParsedStream};
use raven_shared_kit::{
    into_wit_media_card, into_wit_video_stream, parse_error, CommentItem, MediaCard, MediaKind,
    PluginError, VideoDetail,
};

use crate::{default_headers, SITE_ID};

const VIDEO_ID_PATTERN: &str = r"[?&]v=(\d+)";
const PAGE_PARAM_PATTERN: &str = r"[?&]page=(\d+)";
const TRAILING_COUNT_PATTERN: &str = r"(?:\(\s*[\d,，]+\s*\)|（\s*[\d,，]+\s*）)$";
const EXPLICIT_HEIGHT_PATTERN: &str = r"(?i)(\d{3,4})\s*p";
const RESOLUTION_PAIR_PATTERN: &str = r"(?i)(\d{3,4})\s*[x×]\s*(\d{3,4})";
const MAX_COMMENTS: usize = 100;

pub(crate) fn is_challenge_html(html: &str) -> bool {
    let lower = html.to_ascii_lowercase();
    lower.contains("just a moment")
        || lower.contains("checking your browser")
        || lower.contains("cf-mitigated")
}

pub(crate) fn extract_video_id(kit: &dyn KitOps, url: &str) -> Option<String> {
    kit.regex_find(VIDEO_ID_PATTERN, url, 1)
}

pub(crate) fn parse_cards(kit: &dyn KitOps, html: &str, base_url: &str) -> Vec<MediaCard> {
    let containers = kit.html_select_html(html, "div.video-item-container");
    parse_card_list(kit, &containers, base_url, None)
}

fn parse_card_list(
    kit: &dyn KitOps,
    containers: &[String],
    base_url: &str,
    exclude_id: Option<&str>,
) -> Vec<MediaCard> {
    let mut seen = HashSet::new();
    let mut items = Vec::with_capacity(containers.len());
    for card_html in containers {
        let Some(card) = parse_card(kit, card_html, base_url) else {
            continue;
        };
        if exclude_id == Some(card.id.as_str()) {
            continue;
        }
        if seen.insert(card.id.clone()) {
            items.push(into_wit_media_card(card, MediaKind::Video));
        }
    }
    items
}

fn parse_card(kit: &dyn KitOps, card_html: &str, base_url: &str) -> Option<ParsedCard> {
    // Require a `watch?v=` link to filter out ad containers.
    let raw_href = kit
        .html_select_first_attr(card_html, "a.video-link[href*=watch]", "href")?
        .trim()
        .to_string();
    let id = extract_video_id(kit, &raw_href)?;

    let title = kit
        .html_select_first_text(card_html, ".title")
        .filter(|s| !s.is_empty())
        .or_else(|| {
            kit.html_select_first_attr(card_html, "div.video-item-container", "title")
                .map(|s| kit.clean_text(&s))
        })
        .unwrap_or_default();
    if title.is_empty() {
        return None;
    }

    let thumb_raw = kit
        .html_select_first_attr(card_html, "img.main-thumb, img", "src")
        .filter(|s| !s.trim().is_empty() && !s.trim().to_ascii_lowercase().starts_with("data:"))
        .or_else(|| {
            kit.html_select_first_attr(card_html, "img.main-thumb, img", "data-src")
                .filter(|s| {
                    !s.trim().is_empty() && !s.trim().to_ascii_lowercase().starts_with("data:")
                })
        });
    let cover_url = thumb_raw
        .as_deref()
        .and_then(|src| kit.resolve_url(base_url, src))
        .unwrap_or_default();

    let duration_seconds = kit
        .html_select_first_text(card_html, ".duration, .card-mobile-duration")
        .and_then(|d| parse_duration_seconds(&d));

    let stats = kit.html_select_text(card_html, ".stats-container .stat-item");
    let rating_label = stats.first().map(|s| s.trim()).unwrap_or("");
    let views_label = stats.get(1).map(|s| s.trim()).unwrap_or("");
    let author = kit
        .html_select_first_text(card_html, ".card-mobile-user, .video-author, .channel-name")
        .unwrap_or_default();
    let date_label = kit
        .html_select_first_text(card_html, ".card-mobile-date, .upload-date, time")
        .unwrap_or_default();

    let subtitle_parts: Vec<&str> = [author.as_str(), views_label, rating_label, date_label.as_str()]
        .into_iter()
        .filter(|s| !s.is_empty())
        .collect();
    let subtitle = if subtitle_parts.is_empty() {
        None
    } else {
        Some(subtitle_parts.join(" · "))
    };

    let url = if raw_href.starts_with("http://") || raw_href.starts_with("https://") {
        raw_href
    } else {
        format!("{}/watch?v={id}", base_url.trim_end_matches('/'))
    };

    Some(ParsedCard {
        site_id: SITE_ID.to_string(),
        id,
        title,
        url,
        cover_url,
        subtitle,
        duration_seconds,
        page_count: None,
        tags: Vec::new(),
    })
}

pub(crate) fn parse_has_next(kit: &dyn KitOps, html: &str, current_page: u32) -> bool {
    let max_page = kit
        .html_select_attr(html, "ul.pagination a[href*=page]", "href")
        .into_iter()
        .filter_map(|href| kit.regex_find(PAGE_PARAM_PATTERN, &href, 1))
        .filter_map(|p| p.parse::<u32>().ok())
        .max();
    max_page.is_some_and(|last| current_page < last)
}

pub(crate) fn parse_detail(
    kit: &dyn KitOps,
    html: &str,
    fallback_url: &str,
    base_url: &str,
) -> Result<VideoDetail, PluginError> {
    let id = extract_video_id(kit, fallback_url)
        .ok_or_else(|| parse_error("详情页无法识别：缺少视频 ID"))?;
    let parsed_streams = parse_detail_streams(kit, html, base_url);
    if parsed_streams.is_empty() {
        return Err(parse_error(
            "详情页没有播放地址，可能需要登录或站点已改版",
        ));
    }

    let title = kit
        .html_select_first_text(html, "#shareBtn-title")
        .filter(|s| !s.is_empty())
        .or_else(|| kit.html_select_first_text(html, "h1").filter(|s| !s.is_empty()))
        .unwrap_or_else(|| format!("视频 {id}"));

    let cover_url = kit
        .html_select_first_attr(html, "video#player", "poster")
        .filter(|s| !s.trim().is_empty())
        .or_else(|| {
            kit.html_select_first_attr(html, r#"meta[property="og:image"]"#, "content")
                .filter(|s| !s.trim().is_empty())
        })
        .and_then(|src| kit.resolve_url(base_url, &src))
        .unwrap_or_default();

    let duration_seconds = kit
        .html_select_first_attr(html, r#"meta[property="og:video:duration"]"#, "content")
        .and_then(|raw| parse_duration_seconds(&raw));

    let description = kit
        .html_select_first_text(html, "div[class^=video-caption-text]")
        .unwrap_or_default();

    let authors = kit
        .html_select_first_text(html, "#video-artist-name")
        .filter(|s| !s.is_empty())
        .into_iter()
        .collect::<Vec<_>>();

    let tags = parse_tags(kit, html);

    let related_containers =
        kit.html_select_html(html, "#related-tabcontent div.video-item-container");
    let related = parse_card_list(kit, &related_containers, base_url, Some(&id));

    let headers = default_headers();
    let streams: Vec<_> = parsed_streams
        .iter()
        .cloned()
        .map(|s| into_wit_video_stream(s, headers.clone()))
        .collect();
    let download_streams = parsed_streams
        .into_iter()
        .filter(|s| !s.is_hls)
        .map(|s| into_wit_video_stream(s, headers.clone()))
        .collect();

    let item = into_wit_media_card(
        ParsedCard {
            site_id: SITE_ID.to_string(),
            id,
            title,
            url: fallback_url.to_string(),
            cover_url,
            subtitle: authors.first().cloned(),
            duration_seconds,
            page_count: None,
            tags,
        },
        MediaKind::Video,
    );

    Ok(VideoDetail {
        item,
        description,
        authors,
        streams,
        download_streams,
        subtitles: Vec::new(),
        related,
    })
}

fn parse_tags(kit: &dyn KitOps, html: &str) -> Vec<String> {
    let anchors = kit.html_select_html(html, "div.single-video-tag > a");
    let mut seen = HashSet::new();
    let mut tags = Vec::new();
    for anchor_html in anchors {
        let from_href = kit
            .html_select_first_attr(&anchor_html, "a", "href")
            .and_then(|href| {
                let clean = kit.strip_fragment(&href);
                let query = clean.split_once('?')?.1;
                query.split('&').find_map(|pair| {
                    let (k, v) = pair.split_once('=')?;
                    let dk = host_kit::decode_url_component(k);
                    if dk == "tags[]" {
                        let dv = kit.clean_text(&host_kit::decode_url_component(v));
                        (!dv.is_empty()).then_some(dv)
                    } else {
                        None
                    }
                })
            });
        let raw_name = from_href.unwrap_or_else(|| {
            let text = kit
                .html_select_first_text(&anchor_html, "a")
                .unwrap_or_default();
            host_kit::regex_replace_all(TRAILING_COUNT_PATTERN, &text, "")
                .trim_end()
                .to_string()
        });
        let trimmed = raw_name.trim();
        if trimmed.is_empty()
            || trimmed.eq_ignore_ascii_case("add")
            || trimmed.eq_ignore_ascii_case("remove")
        {
            continue;
        }
        if seen.insert(trimmed.to_string()) {
            tags.push(trimmed.to_string());
        }
    }
    tags
}

fn parse_detail_streams(kit: &dyn KitOps, html: &str, base_url: &str) -> Vec<ParsedStream> {
    let mut nodes = kit.html_select_html(
        html,
        "video#player source[src], video#player source[data-src], video source[src], video source[data-src]",
    );
    if nodes.is_empty() {
        nodes = kit.html_select_html(
            html,
            "video#player[src], video#player[data-src], video[src], video[data-src]",
        );
    }

    let mut seen_urls = HashSet::new();
    let mut parsed = Vec::new();
    for node_html in nodes {
        let Some(raw_src) = kit
            .html_select_first_attr(&node_html, "source, video", "src")
            .filter(|s| !s.trim().is_empty())
            .or_else(|| {
                kit.html_select_first_attr(&node_html, "source, video", "data-src")
                    .filter(|s| !s.trim().is_empty())
            })
        else {
            continue;
        };
        let Some(resolved) = kit.resolve_url(base_url, &raw_src) else {
            continue;
        };
        if !resolved.starts_with("http://") && !resolved.starts_with("https://") {
            continue;
        }
        if !seen_urls.insert(resolved.clone()) {
            continue;
        }

        let size_attr = kit
            .html_select_first_attr(&node_html, "source, video", "size")
            .unwrap_or_default();
        let type_attr = kit
            .html_select_first_attr(&node_html, "source, video", "type")
            .unwrap_or_default();
        let clean_path = resolved
            .split(['?', '#'])
            .next()
            .unwrap_or(&resolved);
        let lower_path = clean_path.to_ascii_lowercase();
        let is_hls = lower_path.ends_with(".m3u8")
            || type_attr.to_ascii_lowercase().contains("mpegurl");

        let filename = clean_path.rsplit('/').next().unwrap_or(clean_path);
        let quality_height = parse_quality_height(&size_attr)
            .or_else(|| parse_height_from_filename(kit, filename));

        let label = match quality_height {
            Some(h) => format!("{h}p"),
            None if is_hls => "自动".to_string(),
            None => "原画".to_string(),
        };
        let mime_type = resolve_mime_hint(&lower_path, &type_attr, is_hls);
        parsed.push(ParsedStream {
            label,
            url: resolved,
            quality_height,
            mime_type,
            is_hls,
        });
    }

    if parsed.is_empty() {
        parsed = extract_fallback_script_streams(kit, html, base_url);
    }

    let mut used_labels = HashSet::new();
    let mut disambiguated = Vec::with_capacity(parsed.len());
    for mut stream in parsed {
        if !used_labels.insert(stream.label.clone()) {
            let suffix = if stream.is_hls { " · HLS" } else { " · MP4" };
            let next_label = format!("{}{suffix}", stream.label);
            if used_labels.insert(next_label.clone()) {
                stream.label = next_label;
            } else {
                continue;
            }
        }
        disambiguated.push(stream);
    }

    disambiguated.sort_by(|a, b| b.quality_height.unwrap_or(0).cmp(&a.quality_height.unwrap_or(0)));
    disambiguated
}

fn parse_height_from_filename(kit: &dyn KitOps, filename: &str) -> Option<u32> {
    let lower = filename.to_ascii_lowercase();
    if lower.contains("4k") || lower.contains("uhd") {
        return Some(2160);
    }
    if lower.contains("2k") || lower.contains("qhd") {
        return Some(1440);
    }
    if let Some(h) = kit
        .regex_find(EXPLICIT_HEIGHT_PATTERN, filename, 1)
        .and_then(|s| s.parse::<u32>().ok())
        .filter(|h| (144..=4320).contains(h))
    {
        return Some(h);
    }
    let w = kit
        .regex_find(RESOLUTION_PAIR_PATTERN, filename, 1)
        .and_then(|s| s.parse::<u32>().ok())
        .unwrap_or(0);
    let h = kit
        .regex_find(RESOLUTION_PAIR_PATTERN, filename, 2)
        .and_then(|s| s.parse::<u32>().ok())
        .unwrap_or(0);
    if (144..=4320).contains(&h) {
        Some(h)
    } else if (144..=4320).contains(&w) {
        Some(w)
    } else {
        None
    }
}

fn extract_fallback_script_streams(
    kit: &dyn KitOps,
    html: &str,
    base_url: &str,
) -> Vec<ParsedStream> {
    let direct = kit.js_extract_string_var(html, "source");
    if let Some(url) = direct.filter(|u| u.starts_with("http://") || u.starts_with("https://")) {
        let clean_path = url.split(['?', '#']).next().unwrap_or(&url);
        let lower_path = clean_path.to_ascii_lowercase();
        let is_hls = lower_path.ends_with(".m3u8");
        return vec![ParsedStream {
            label: if is_hls { "自动" } else { "原画" }.to_string(),
            url,
            quality_height: None,
            mime_type: resolve_mime_hint(&lower_path, "", is_hls),
            is_hls,
        }];
    }
    extract_stream_urls_from_html_or_packed(kit, html, base_url)
}

fn resolve_mime_hint(lower_path: &str, type_attr: &str, is_hls: bool) -> Option<String> {
    if is_hls {
        return Some("application/vnd.apple.mpegurl".to_string());
    }
    let trimmed = type_attr.trim();
    if trimmed.to_ascii_lowercase().starts_with("video/") {
        return Some(
            trimmed
                .split(';')
                .next()
                .unwrap_or(trimmed)
                .trim()
                .to_ascii_lowercase(),
        );
    }
    if lower_path.ends_with(".mp4") {
        Some("video/mp4".to_string())
    } else if lower_path.ends_with(".webm") {
        Some("video/webm".to_string())
    } else {
        None
    }
}

pub(crate) fn parse_comments(kit: &dyn KitOps, html: &str) -> Vec<CommentItem> {
    let els = kit.html_select_html(
        html,
        "#comment-tabcontent .comment-item, #comment-tabcontent .video-comment, .comment-index-text, .comment-list .comment",
    );
    let mut items = Vec::new();
    for (idx, el_html) in els.into_iter().enumerate() {
        if items.len() >= MAX_COMMENTS {
            break;
        }
        let body = kit
            .html_select_first_text(&el_html, ".comment-body, .comment-text, .content, p")
            .unwrap_or_default();
        if body.is_empty() {
            continue;
        }
        let author = kit
            .html_select_first_text(
                &el_html,
                ".comment-author, .author, .username, a[href*=channel]",
            )
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| "用户".to_string());
        let created_label = kit
            .html_select_first_text(&el_html, ".comment-date, .date, time, .timestamp")
            .unwrap_or_default();
        let likes = kit
            .html_select_first_text(&el_html, ".comment-likes, .like-count, .likes")
            .and_then(|s| parse_simple_count(&s))
            .unwrap_or(0);
        let id = kit
            .html_select_first_attr(&el_html, "[data-comment-id]", "data-comment-id")
            .filter(|s| !s.trim().is_empty())
            .unwrap_or_else(|| format!("comment-{idx}"));

        items.push(CommentItem {
            id,
            author,
            body,
            created_label,
            likes,
            parent_id: None,
        });
    }
    items
}

fn parse_simple_count(raw: &str) -> Option<u32> {
    let digits: String = raw
        .chars()
        .filter(|c| c.is_ascii_digit())
        .collect();
    if digits.is_empty() {
        None
    } else {
        digits.parse::<u32>().ok()
    }
}
