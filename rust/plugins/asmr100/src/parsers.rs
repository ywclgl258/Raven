use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::{
    DirectoryEntry, DirectoryPage, FeedPage, KvPair, MediaCard, MediaKind, ResolvedLink,
};

use crate::constants::{
    matches_web_host, API_BASE, BASE_URL, CIRCLE_PREFIX, DIRECTORY_PAGE_SIZE, DIR_CIRCLES,
    DIR_TAGS, DIR_VAS, PAGE_SIZE, SITE_ID, VA_PREFIX,
};
use crate::parsers_tracks::TrackSummary;
use crate::transport::extract_host;

pub fn is_work_id_code(raw: &str) -> bool {
    let bytes = raw.as_bytes();
    if bytes.len() < 3 {
        return false;
    }
    let prefix_ok = matches!(bytes[0].to_ascii_uppercase(), b'R' | b'B' | b'V')
        && bytes[1].to_ascii_uppercase() == b'J';
    prefix_ok && bytes[2..].iter().all(|b| b.is_ascii_digit())
}

pub fn extract_work_id(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    if is_work_id_code(trimmed) {
        return Some(trimmed.to_ascii_uppercase());
    }
    let candidate = if trimmed.starts_with('/') {
        format!("{BASE_URL}{trimmed}")
    } else {
        trimmed.to_string()
    };
    let host = extract_host(&candidate)?;
    if !matches_web_host(host) {
        return None;
    }
    let without_scheme = candidate
        .strip_prefix("https://")
        .or_else(|| candidate.strip_prefix("http://"))?;
    let path_and_more = without_scheme.split_once('/').map(|(_, p)| p).unwrap_or("");
    let path = path_and_more.split(['?', '#']).next().unwrap_or("");
    let segments: Vec<&str> = path.split('/').filter(|s| !s.is_empty()).collect();
    for pair in segments.windows(2) {
        if pair[0].eq_ignore_ascii_case("work") && is_work_id_code(pair[1]) {
            return Some(pair[1].to_ascii_uppercase());
        }
    }
    if let Some(last) = segments.last() {
        if is_work_id_code(last) {
            return Some((*last).to_ascii_uppercase());
        }
    }
    None
}

pub fn resolve_share_link(raw_url: &str) -> Option<ResolvedLink> {
    let trimmed = raw_url.trim();
    if is_work_id_code(trimmed) {
        let work_id = trimmed.to_ascii_uppercase();
        return Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Audio,
            canonical_url: format!("{BASE_URL}/work/{work_id}"),
            target_id: work_id,
        });
    }
    let work_id = extract_work_id(trimmed)?;
    Some(ResolvedLink {
        site_id: SITE_ID.to_string(),
        kind: MediaKind::Audio,
        canonical_url: format!("{BASE_URL}/work/{work_id}"),
        target_id: work_id,
    })
}

pub fn directory_work_url(token: &str) -> String {
    let encoded = host_kit::encode_query_param(token);
    format!("{BASE_URL}/works?keyword={encoded}")
}

fn default_cover_url(numeric_id: i64, cover_type: &str) -> String {
    format!("{API_BASE}/api/cover/{numeric_id}.jpg?type={cover_type}")
}

fn normalize_work_id(source_id: Option<&str>, numeric_id: i64) -> String {
    let trimmed = source_id.unwrap_or("").trim();
    if trimmed.is_empty() {
        format!("RJ{numeric_id}")
    } else if is_work_id_code(trimmed) {
        trimmed.to_ascii_uppercase()
    } else {
        trimmed.to_string()
    }
}

fn i18n_name(node: &str, locale: &str) -> Option<String> {
    let path = format!("i18n.{locale}.name");
    host_kit::json_get_string(node, &path)
        .map(|s| host_kit::clean_text(&s))
        .filter(|s| !s.is_empty())
}

fn choose_display_label(
    raw_name: Option<&str>,
    zh_cn: Option<&str>,
    zh_tw: Option<&str>,
    ja_jp: Option<&str>,
    en_us: Option<&str>,
) -> Option<String> {
    if let Some(zh) = zh_cn {
        if !ja_jp.is_some_and(|ja| zh.eq_ignore_ascii_case(ja)) {
            return Some(zh.to_string());
        }
    }
    if let Some(tw) = zh_tw {
        if !ja_jp.is_some_and(|ja| tw.eq_ignore_ascii_case(ja)) {
            return Some(tw.to_string());
        }
    }
    if let Some(raw) = raw_name {
        return Some(raw.to_string());
    }
    zh_cn
        .or(zh_tw)
        .or(en_us)
        .or(ja_jp)
        .map(|s| s.to_string())
}

pub fn parse_work_tags(work_json: &str) -> Vec<String> {
    let mut tags = Vec::new();
    for tag_node in host_kit::json_get_array(work_json, "tags") {
        let raw_name = host_kit::json_get_string(&tag_node, "name")
            .map(|s| host_kit::clean_text(&s))
            .filter(|s| !s.is_empty());
        let zh_cn = i18n_name(&tag_node, "zh-cn");
        let zh_tw = i18n_name(&tag_node, "zh-tw");
        let ja_jp = i18n_name(&tag_node, "ja-jp");
        let en_us = i18n_name(&tag_node, "en-us");
        let label = choose_display_label(
            raw_name.as_deref(),
            zh_cn.as_deref(),
            zh_tw.as_deref(),
            ja_jp.as_deref(),
            en_us.as_deref(),
        );
        if let Some(label) = label {
            if !tags.iter().any(|existing: &String| existing.eq_ignore_ascii_case(&label)) {
                tags.push(label);
            }
        }
    }
    tags
}

pub fn voice_actors_from(work_json: &str) -> Vec<String> {
    let mut vas = Vec::new();
    for va_node in host_kit::json_get_array(work_json, "vas") {
        if let Some(name) = host_kit::json_get_string(&va_node, "name")
            .map(|s| host_kit::clean_text(&s))
            .filter(|s| !s.is_empty())
        {
            if !vas.iter().any(|existing: &String| existing.eq_ignore_ascii_case(&name)) {
                vas.push(name);
            }
        }
    }
    vas
}

fn resolve_language_code(node: &str) -> Option<String> {
    if let Some(lang) = host_kit::json_get_string(node, "translation_info.lang") {
        let trimmed = lang.trim().to_ascii_uppercase();
        if !trimmed.is_empty() {
            return Some(trimmed);
        }
    }
    let attrs = host_kit::json_get_string(node, "work_attributes").unwrap_or_default();
    if attrs.contains("CHI_HANS") {
        Some("CHI_HANS".to_string())
    } else if attrs.contains("CHI_HANT") {
        Some("CHI_HANT".to_string())
    } else if attrs.contains("ENG") {
        Some("ENG".to_string())
    } else if attrs.contains("JPN") {
        Some("JPN".to_string())
    } else {
        None
    }
}

fn language_label_for_code(code: &str) -> Option<&'static str> {
    match code.to_ascii_uppercase().as_str() {
        "CHI_HANS" => Some("简体中文"),
        "CHI_HANT" => Some("繁体中文"),
        "CHI" => Some("中文"),
        "JPN" => Some("日本語"),
        "ENG" => Some("English"),
        "KO_KR" | "KOR" => Some("한국어"),
        _ => None,
    }
}

fn resolve_language_label(node: &str) -> Option<&'static str> {
    resolve_language_code(node).and_then(|c| language_label_for_code(&c))
}

pub fn work_item_from_json(node: &str, prefer_main_cover: bool) -> Option<(MediaCard, i64)> {
    let numeric_id = host_kit::json_get_i64(node, "id")?;
    let title = host_kit::json_get_string(node, "title")
        .map(|s| host_kit::clean_text(&s))
        .filter(|s| !s.is_empty())?;
    let source_id = host_kit::json_get_string(node, "source_id");
    let work_id = normalize_work_id(source_id.as_deref(), numeric_id);
    let circle_name = host_kit::json_get_string(node, "circle.name")
        .or_else(|| host_kit::json_get_string(node, "name"))
        .map(|s| host_kit::clean_text(&s))
        .filter(|s| !s.is_empty());
    let circle_id = host_kit::json_get_i64(node, "circle.id")
        .or_else(|| host_kit::json_get_i64(node, "circle_id"));

    let cover_url = if prefer_main_cover {
        host_kit::json_get_string(node, "mainCoverUrl")
            .or_else(|| host_kit::json_get_string(node, "thumbnailCoverUrl"))
            .unwrap_or_else(|| default_cover_url(numeric_id, "main"))
    } else {
        host_kit::json_get_string(node, "thumbnailCoverUrl")
            .or_else(|| host_kit::json_get_string(node, "mainCoverUrl"))
            .unwrap_or_else(|| default_cover_url(numeric_id, "240x240"))
    };

    let duration_seconds = host_kit::json_get_string(node, "duration")
        .and_then(|s| s.parse::<f64>().ok())
        .map(|d| d.round() as i64)
        .filter(|&d| d > 0)
        .map(|d| d as u32);
    let has_subtitle = host_kit::json_get_bool(node, "has_subtitle").unwrap_or(false);
    let age_rating = host_kit::json_get_string(node, "age_category_string")
        .map(|s| s.to_ascii_lowercase())
        .filter(|s| !s.is_empty())
        .or_else(|| {
            if host_kit::json_get_bool(node, "nsfw") == Some(false) {
                Some("general".to_string())
            } else {
                None
            }
        });
    let vas = voice_actors_from(node);
    let tags = parse_work_tags(node);

    let mut extra = vec![KvPair {
        key: "apiId".to_string(),
        value: numeric_id.to_string(),
    }];
    if has_subtitle {
        extra.push(KvPair {
            key: "hasSubtitle".to_string(),
            value: "true".to_string(),
        });
    }
    if let Some(age) = age_rating {
        extra.push(KvPair {
            key: "ageRating".to_string(),
            value: age,
        });
    }
    if let Some(cid) = circle_id.filter(|&c| c > 0) {
        extra.push(KvPair {
            key: "circleId".to_string(),
            value: cid.to_string(),
        });
    }
    if !vas.is_empty() {
        extra.push(KvPair {
            key: "vas".to_string(),
            value: vas.join(" / "),
        });
    }
    if let Some(lang) = resolve_language_label(node) {
        extra.push(KvPair {
            key: "language".to_string(),
            value: lang.to_string(),
        });
    }
    if let Some(release) = host_kit::json_get_string(node, "release").filter(|s| !s.is_empty()) {
        extra.push(KvPair {
            key: "release".to_string(),
            value: release,
        });
    }
    if let Some(dl) = host_kit::json_get_i64(node, "dl_count").filter(|&d| d > 0) {
        extra.push(KvPair {
            key: "dlCount".to_string(),
            value: dl.to_string(),
        });
    }
    if let Some(rate) = host_kit::json_get_string(node, "rate_average_2dp")
        .and_then(|s| s.parse::<f64>().ok())
        .filter(|&r| r > 0.0 && r <= 5.0)
    {
        extra.push(KvPair {
            key: "rating".to_string(),
            value: format!("{rate:.2}"),
        });
    }

    let card = MediaCard {
        site_id: SITE_ID.to_string(),
        id: work_id.clone(),
        title,
        url: format!("{BASE_URL}/work/{work_id}"),
        cover_url,
        kind: MediaKind::Audio,
        subtitle: circle_name,
        duration_seconds,
        page_count: None,
        tags,
        extra,
    };
    Some((card, numeric_id))
}

pub fn parse_feed_page(json: &str, page: u32) -> Result<FeedPage, &'static str> {
    let works = host_kit::json_get_array(json, "works");
    if works.is_empty() && !json.contains("\"works\"") {
        return Err("音声列表缺少 works 数组，API 可能已改版");
    }
    let mut items: Vec<MediaCard> = Vec::with_capacity(works.len());
    for node in works {
        if let Some((card, _)) = work_item_from_json(&node, false) {
            if !items.iter().any(|existing| existing.id == card.id) {
                items.push(card);
            }
        }
    }
    let total_count = host_kit::json_get_i64(json, "pagination.totalCount").unwrap_or(0);
    let page_size = host_kit::json_get_i64(json, "pagination.pageSize")
        .filter(|&s| s > 0)
        .unwrap_or(PAGE_SIZE as i64) as u32;
    let total_pages = if total_count <= 0 {
        page.max(1)
    } else {
        ((total_count as u64 + page_size as u64 - 1) / page_size as u64) as u32
    };
    let has_next = page < total_pages;
    Ok(FeedPage {
        items,
        page,
        has_next,
        next_cursor: None,
    })
}

pub fn parse_related_editions(work_json: &str, current_work_id: &str) -> Vec<MediaCard> {
    let circle_name = host_kit::json_get_string(work_json, "circle.name")
        .or_else(|| host_kit::json_get_string(work_json, "name"))
        .map(|s| host_kit::clean_text(&s))
        .filter(|s| !s.is_empty());
    let mut out = Vec::new();
    for node in host_kit::json_get_array(work_json, "other_language_editions_in_db") {
        let Some(numeric_id) = host_kit::json_get_i64(&node, "id") else {
            continue;
        };
        let source_id = host_kit::json_get_string(&node, "source_id");
        let work_id = normalize_work_id(source_id.as_deref(), numeric_id);
        if work_id.eq_ignore_ascii_case(current_work_id) {
            continue;
        }
        let Some(raw_title) = host_kit::json_get_string(&node, "title")
            .map(|s| host_kit::clean_text(&s))
            .filter(|s| !s.is_empty())
        else {
            continue;
        };
        let lang = host_kit::json_get_string(&node, "lang")
            .map(|s| host_kit::clean_text(&s))
            .filter(|s| !s.is_empty());
        let title = match lang {
            Some(ref l) if !raw_title.contains(l.as_str()) => format!("[{l}] {raw_title}"),
            _ => raw_title,
        };
        if !out.iter().any(|existing: &MediaCard| existing.id == work_id) {
            out.push(MediaCard {
                site_id: SITE_ID.to_string(),
                id: work_id.clone(),
                title,
                url: format!("{BASE_URL}/work/{work_id}"),
                cover_url: default_cover_url(numeric_id, "240x240"),
                kind: MediaKind::Audio,
                subtitle: circle_name.clone(),
                duration_seconds: None,
                page_count: None,
                tags: Vec::new(),
                extra: vec![KvPair {
                    key: "apiId".to_string(),
                    value: numeric_id.to_string(),
                }],
            });
        }
    }
    out
}

pub fn format_chinese_duration(seconds: u32) -> String {
    let hours = seconds / 3600;
    let mins = (seconds % 3600) / 60;
    let secs = seconds % 60;
    let mut out = String::new();
    if hours > 0 {
        out.push_str(&format!("{hours} 小时 "));
    }
    if mins > 0 || hours > 0 {
        out.push_str(&format!("{mins} 分 "));
    }
    out.push_str(&format!("{secs} 秒"));
    out.trim().to_string()
}

pub fn build_work_description(work_json: &str, work_id: &str, summary: &TrackSummary) -> String {
    let mut lines: Vec<String> = Vec::new();

    let mut badges = vec![format!("作品号：{work_id}")];
    match host_kit::json_get_string(work_json, "age_category_string")
        .map(|s| s.to_ascii_lowercase())
        .as_deref()
    {
        Some("general") => badges.push("全年龄".to_string()),
        Some("r15") => badges.push("R15".to_string()),
        Some("adult") => badges.push("R18".to_string()),
        _ => {}
    }
    if let Some(lang) = resolve_language_label(work_json) {
        badges.push(lang.to_string());
    }
    if host_kit::json_get_bool(work_json, "has_subtitle").unwrap_or(false)
        || summary.subtitle_count > 0
    {
        badges.push("含字幕".to_string());
    }
    lines.push(badges.join(" · "));

    let mut creators = Vec::new();
    if let Some(circle) = host_kit::json_get_string(work_json, "circle.name")
        .or_else(|| host_kit::json_get_string(work_json, "name"))
        .map(|s| host_kit::clean_text(&s))
        .filter(|s| !s.is_empty())
    {
        creators.push(format!("社团：{circle}"));
    }
    let vas = voice_actors_from(work_json);
    if !vas.is_empty() {
        creators.push(format!("声优：{}", vas.join(" / ")));
    }
    if !creators.is_empty() {
        lines.push(creators.join(" · "));
    }

    let release = host_kit::json_get_string(work_json, "release").filter(|s| !s.is_empty());
    let create_date = host_kit::json_get_string(work_json, "create_date")
        .filter(|s| !s.is_empty() && release.as_deref() != Some(s.as_str()));
    let duration_sec = host_kit::json_get_string(work_json, "duration")
        .and_then(|s| s.parse::<f64>().ok())
        .map(|d| d.round() as u32)
        .filter(|&d| d > 0)
        .or_else(|| (summary.total_duration_seconds > 0).then_some(summary.total_duration_seconds));
    let mut time_parts = Vec::new();
    if let Some(r) = release {
        time_parts.push(format!("发售：{r}"));
    }
    if let Some(c) = create_date {
        time_parts.push(format!("收录：{c}"));
    }
    if let Some(d) = duration_sec {
        time_parts.push(format!("时长：{}", format_chinese_duration(d)));
    }
    if !time_parts.is_empty() {
        lines.push(time_parts.join(" · "));
    }

    let mut stats = Vec::new();
    if let Some(dl) = host_kit::json_get_i64(work_json, "dl_count").filter(|&d| d > 0) {
        stats.push(format!("销量：{dl}"));
    }
    if let Some(rate) = host_kit::json_get_string(work_json, "rate_average_2dp")
        .and_then(|s| s.parse::<f64>().ok())
        .filter(|&r| r > 0.0 && r <= 5.0)
    {
        let rate_count = host_kit::json_get_i64(work_json, "rate_count").filter(|&c| c > 0);
        if let Some(count) = rate_count {
            stats.push(format!("评分：{rate:.2} ★ ({count} 评)"));
        } else {
            stats.push(format!("评分：{rate:.2} ★"));
        }
    }
    if let Some(reviews) = host_kit::json_get_i64(work_json, "review_count").filter(|&c| c > 0) {
        stats.push(format!("评论：{reviews}"));
    }
    if let Some(price) = host_kit::json_get_i64(work_json, "price").filter(|&p| p > 0) {
        stats.push(format!("售价：¥{price}"));
    }
    if !stats.is_empty() {
        lines.push(stats.join(" · "));
    }

    let mut assets = Vec::new();
    if !summary.streams.is_empty() {
        assets.push(format!("{} 条音轨", summary.streams.len()));
    }
    if summary.subtitle_count > 0 {
        assets.push(format!("{} 份字幕", summary.subtitle_count));
    }
    if summary.script_count > 0 {
        assets.push(format!("{} 份台本", summary.script_count));
    }
    if summary.image_count > 0 {
        assets.push(format!("{} 张特典图", summary.image_count));
    }
    if !assets.is_empty() {
        lines.push(format!("内容：{}", assets.join(" · ")));
    }

    lines.join("\n")
}

pub fn parse_directory_page(json: &str, scope: &str, page: u32) -> DirectoryPage {
    let items = host_kit::json_get_array(json, "");
    let mut entries: Vec<DirectoryEntry> = Vec::with_capacity(items.len());
    for node in items {
        let entry = match scope {
            DIR_TAGS => parse_tag_directory_entry(&node),
            DIR_VAS => parse_va_directory_entry(&node),
            DIR_CIRCLES => parse_circle_directory_entry(&node),
            _ => None,
        };
        if let Some(entry) = entry {
            entries.push(entry);
        }
    }
    entries.sort_by(|a, b| {
        b.count
            .unwrap_or(0)
            .cmp(&a.count.unwrap_or(0))
            .then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase()))
    });

    let safe_page = page.max(1);
    let page_size = DIRECTORY_PAGE_SIZE as usize;
    let start = (safe_page as usize - 1).saturating_mul(page_size);
    if start >= entries.len() {
        return DirectoryPage {
            entries: Vec::new(),
            page: safe_page,
            has_next: false,
        };
    }
    let end = (start + page_size).min(entries.len());
    let has_next = end < entries.len();
    DirectoryPage {
        entries: entries[start..end].to_vec(),
        page: safe_page,
        has_next,
    }
}

fn parse_tag_directory_entry(node: &str) -> Option<DirectoryEntry> {
    let raw_name = host_kit::json_get_string(node, "name")
        .map(|s| host_kit::clean_text(&s))
        .filter(|s| !s.is_empty());
    let zh_cn = i18n_name(node, "zh-cn");
    let zh_tw = i18n_name(node, "zh-tw");
    let ja_jp = i18n_name(node, "ja-jp");
    let en_us = i18n_name(node, "en-us");
    let primary_slug = raw_name
        .clone()
        .or_else(|| zh_cn.clone())
        .or_else(|| zh_tw.clone())
        .or_else(|| ja_jp.clone())
        .or_else(|| en_us.clone())?;
    let name = choose_display_label(
        raw_name.as_deref(),
        zh_cn.as_deref(),
        zh_tw.as_deref(),
        ja_jp.as_deref(),
        en_us.as_deref(),
    )
    .unwrap_or_else(|| primary_slug.clone());
    let count = host_kit::json_get_i64(node, "count")
        .filter(|&c| c >= 0)
        .map(|c| c as u32);
    Some(DirectoryEntry {
        id: primary_slug.clone(),
        name,
        url: directory_work_url(&format!("$tag:{primary_slug}$")),
        slug: primary_slug,
        count,
        cover_url: None,
    })
}

fn parse_va_directory_entry(node: &str) -> Option<DirectoryEntry> {
    let name = host_kit::json_get_string(node, "name")
        .map(|s| host_kit::clean_text(&s))
        .filter(|s| !s.is_empty())?;
    let count = host_kit::json_get_i64(node, "count")
        .filter(|&c| c >= 0)
        .map(|c| c as u32);
    Some(DirectoryEntry {
        id: format!("{VA_PREFIX}{name}"),
        url: directory_work_url(&format!("$va:{name}$")),
        slug: name.clone(),
        name,
        count,
        cover_url: None,
    })
}

fn parse_circle_directory_entry(node: &str) -> Option<DirectoryEntry> {
    let name = host_kit::json_get_string(node, "name")
        .map(|s| host_kit::clean_text(&s))
        .filter(|s| !s.is_empty())?;
    let count = host_kit::json_get_i64(node, "count")
        .filter(|&c| c >= 0)
        .map(|c| c as u32);
    Some(DirectoryEntry {
        id: format!("{CIRCLE_PREFIX}{name}"),
        url: directory_work_url(&format!("$circle:{name}$")),
        slug: name.clone(),
        name,
        count,
        cover_url: None,
    })
}
