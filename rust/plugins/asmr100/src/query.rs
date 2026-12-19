use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::FeedRequest;

use crate::constants::{
    API_BASE, CIRCLE_PREFIX, PAGE_SIZE, SECTION_ALL_AGES, SECTION_BINAURAL, SECTION_CHINESE,
    SECTION_EAR_CLEANING, SECTION_POPULAR, SECTION_R15, SECTION_R18, SECTION_RANDOM,
    SECTION_RECENT, SECTION_RECOMMEND, SECTION_RECOMMENDER, SECTION_SUBTITLED, SECTION_TOP_RATED,
    SECTION_WHISPER, VA_PREFIX,
};
use crate::transport::json_escape;

pub enum FeedPlan {
    Empty,
    WorksGet(String),
    PopularPost(String),
    RecommendForUserPost(String),
    SearchPost {
        body: String,
        author_circle_fallback_body: Option<String>,
    },
}

pub fn order_sort_for(sort: &str, section: &str) -> (&'static str, &'static str) {
    match sort.to_ascii_lowercase().as_str() {
        "popular" | "views" | "views_today" | "views_week" | "views_month" => ("dl_count", "desc"),
        "rating" => ("rate_average_2dp", "desc"),
        "trending" => ("rate_count", "desc"),
        "likes" => ("review_count", "desc"),
        "duration" => ("duration", "desc"),
        "oldest" => ("release", "asc"),
        "random" => ("betterRandom", "desc"),
        "" | "default" => match section {
            SECTION_RECENT => ("create_date", "desc"),
            SECTION_POPULAR | SECTION_ALL_AGES | SECTION_R15 | SECTION_BINAURAL
            | SECTION_EAR_CLEANING | SECTION_WHISPER => ("dl_count", "desc"),
            SECTION_TOP_RATED => ("rate_average_2dp", "desc"),
            SECTION_RANDOM => ("betterRandom", "desc"),
            SECTION_RECOMMENDER | SECTION_RECOMMEND => ("rate_count", "desc"),
            _ => ("release", "desc"),
        },
        _ => {
            if section == SECTION_RECENT {
                ("create_date", "desc")
            } else {
                ("release", "desc")
            }
        }
    }
}

pub fn sanitize_dsl_value(raw: &str) -> Option<String> {
    let cleaned = host_kit::clean_text(raw).replace('$', "");
    let trimmed = cleaned.trim();
    if trimmed.is_empty() {
        None
    } else {
        Some(trimmed.to_string())
    }
}

fn filter_value<'a>(req: &'a FeedRequest, key: &str) -> Option<&'a str> {
    req.filters
        .iter()
        .find(|kv| kv.key.eq_ignore_ascii_case(key))
        .map(|kv| kv.value.trim())
        .filter(|v| !v.is_empty())
}

fn is_empty_dsl_query(query: &str) -> bool {
    let Some(_) = sanitize_dsl_value(query) else {
        return true;
    };
    if !query.ends_with('$') {
        return false;
    }
    let lower = query.to_ascii_lowercase();
    for prefix in ["$tag:", "$va:", "$circle:"] {
        if lower.starts_with(prefix) && query.len() > prefix.len() {
            let inner = &query[prefix.len()..query.len() - 1];
            if !inner.contains('$') && sanitize_dsl_value(inner).is_none() {
                return true;
            }
        }
    }
    false
}

fn build_scope_tokens(raw_query: &str, scope: &str) -> (Option<String>, Option<String>) {
    let trimmed = raw_query.trim();
    if trimmed.is_empty() {
        return (None, None);
    }
    match scope.to_ascii_lowercase().as_str() {
        "tag" => {
            let lower = trimmed.to_ascii_lowercase();
            let candidate = if lower.starts_with("$tag:") && trimmed.ends_with('$') && trimmed.len() > 6 {
                &trimmed[5..trimmed.len() - 1]
            } else {
                trimmed
            };
            (sanitize_dsl_value(candidate).map(|v| format!("$tag:{v}$")), None)
        }
        "author" => {
            let lower = trimmed.to_ascii_lowercase();
            if (lower.starts_with("$va:") || lower.starts_with("$circle:")) && trimmed.ends_with('$') {
                (Some(trimmed.to_string()), None)
            } else if lower.starts_with(VA_PREFIX) {
                (
                    sanitize_dsl_value(&trimmed[VA_PREFIX.len()..]).map(|v| format!("$va:{v}$")),
                    None,
                )
            } else if lower.starts_with(CIRCLE_PREFIX) {
                (
                    sanitize_dsl_value(&trimmed[CIRCLE_PREFIX.len()..])
                        .map(|v| format!("$circle:{v}$")),
                    None,
                )
            } else {
                match sanitize_dsl_value(trimmed) {
                    Some(clean) => (Some(format!("$va:{clean}$")), Some(format!("$circle:{clean}$"))),
                    None => (None, None),
                }
            }
        }
        _ => {
            if is_empty_dsl_query(trimmed) {
                (None, None)
            } else {
                (Some(trimmed.to_string()), None)
            }
        }
    }
}

fn push_unique(tokens: &mut Vec<String>, token: String) {
    if !tokens.iter().any(|t| t == &token) {
        tokens.push(token);
    }
}

fn build_filter_tokens(req: &FeedRequest, allow_exclusions: bool) -> (Vec<String>, bool) {
    let mut tokens: Vec<String> = Vec::new();
    let category = filter_value(req, "category").unwrap_or(req.section_id.as_str());
    let subtitle_only = category == SECTION_SUBTITLED || req.section_id == SECTION_SUBTITLED;

    match category {
        SECTION_CHINESE => push_unique(&mut tokens, "$lang:CHI$".to_string()),
        SECTION_ALL_AGES => push_unique(&mut tokens, "$age:general$".to_string()),
        SECTION_R15 => push_unique(&mut tokens, "$age:r15$".to_string()),
        SECTION_R18 => push_unique(&mut tokens, "$age:adult$".to_string()),
        SECTION_BINAURAL => push_unique(&mut tokens, "$tag:バイノーラル/ダミヘ$".to_string()),
        SECTION_EAR_CLEANING => push_unique(&mut tokens, "$tag:耳かき$".to_string()),
        SECTION_WHISPER => push_unique(&mut tokens, "$tag:ささやき$".to_string()),
        _ => {}
    }

    let lang = req.language.trim().to_ascii_lowercase();
    if !lang.is_empty() && lang != "all" {
        tokens.retain(|t| !t.to_ascii_lowercase().starts_with("$lang:"));
        match lang.as_str() {
            "zh" | "zh-cn" | "zh-tw" | "chinese" | "chi" => {
                push_unique(&mut tokens, "$lang:CHI$".to_string());
            }
            "ja" | "jp" | "japanese" | "jpn" => {
                push_unique(&mut tokens, "$lang:JPN$".to_string());
            }
            "zh_ja" | "chinese_and_japanese" => {
                push_unique(&mut tokens, "$-lang:ENG$".to_string());
            }
            _ => {}
        }
    }

    if let Some(tags) = filter_value(req, "include_tags") {
        for raw in tags.split(',') {
            if let Some(clean) = sanitize_dsl_value(raw) {
                push_unique(&mut tokens, format!("$tag:{clean}$"));
            }
        }
    }
    if allow_exclusions {
        if let Some(tags) = filter_value(req, "exclude_tags") {
            for raw in tags.split(',') {
                if let Some(clean) = sanitize_dsl_value(raw.trim().strip_prefix('-').unwrap_or(raw))
                {
                    push_unique(&mut tokens, format!("$-tag:{clean}$"));
                }
            }
        }
    }
    if let Some(brand) = filter_value(req, "brand").and_then(sanitize_dsl_value) {
        push_unique(&mut tokens, format!("$circle:{brand}$"));
    }
    if let Some(mins) = filter_value(req, "min_duration_minutes")
        .and_then(|s| s.parse::<u32>().ok())
        .filter(|&m| m > 0)
    {
        push_unique(&mut tokens, format!("$duration:{mins}m$"));
    }
    if let Some(mins) = filter_value(req, "max_duration_minutes")
        .and_then(|s| s.parse::<u32>().ok())
        .filter(|&m| m > 0)
    {
        push_unique(&mut tokens, format!("$-duration:{mins}m$"));
    }
    if let Some(rating) = filter_value(req, "min_rating")
        .and_then(|s| s.parse::<u32>().ok())
        .filter(|&r| (1..=5).contains(&r))
    {
        push_unique(&mut tokens, format!("$rate:{rating}$"));
    }
    (tokens, subtitle_only)
}

pub fn search_request_body(
    keyword: &str,
    page: u32,
    order: &str,
    sort: &str,
    subtitle_only: bool,
    page_size: u32,
    random_seed: Option<u32>,
) -> String {
    let safe_page = page.max(1);
    let safe_size = page_size.clamp(1, 100);
    let subtitle_json = if subtitle_only { "1" } else { "null" };
    let seed_part = match (order, random_seed) {
        ("betterRandom", Some(seed)) => format!(",\"seed\":{}", seed.clamp(1, 999_999)),
        _ => String::new(),
    };
    format!(
        "{{\"keyword\":{},\"order\":{},\"sort\":{},\"page\":{},\"pageSize\":{},\"subtitle\":{},\"localSubtitledWorks\":[],\"includeTranslationWorks\":true,\"withPlaylistStatus\":false{}}}",
        json_escape(keyword),
        json_escape(order),
        json_escape(sort),
        safe_page,
        safe_size,
        subtitle_json,
        seed_part
    )
}

pub fn popular_request_body(page: u32, keyword: &str, subtitle_only: bool, page_size: u32) -> String {
    let kw = if keyword.trim().is_empty() {
        " "
    } else {
        keyword
    };
    let subtitle = if subtitle_only { 1 } else { 0 };
    format!(
        "{{\"keyword\":{},\"page\":{},\"pageSize\":{},\"subtitle\":{},\"localSubtitledWorks\":[],\"withPlaylistStatus\":[]}}",
        json_escape(kw),
        page.max(1),
        page_size.clamp(1, 100),
        subtitle
    )
}

pub fn recommend_for_user_body(
    recommender_uuid: &str,
    page: u32,
    keyword: &str,
    subtitle_only: bool,
    page_size: u32,
) -> String {
    let kw = if keyword.trim().is_empty() {
        " "
    } else {
        keyword
    };
    let subtitle = if subtitle_only { 1 } else { 0 };
    format!(
        "{{\"keyword\":{},\"recommenderUuid\":{},\"page\":{},\"pageSize\":{},\"subtitle\":{},\"localSubtitledWorks\":[],\"withPlaylistStatus\":[]}}",
        json_escape(kw),
        json_escape(recommender_uuid),
        page.max(1),
        page_size.clamp(1, 100),
        subtitle
    )
}

pub fn build_feed_plan(req: &FeedRequest, recommender_uuid: &str) -> FeedPlan {
    let page = req.page.max(1);
    let raw_query = req.query.as_deref().unwrap_or("").trim();
    let scope = filter_value(req, "scope").unwrap_or("all");
    let is_recommendation =
        req.section_id == SECTION_RECOMMENDER || req.section_id == SECTION_RECOMMEND;
    let (extra_tokens, subtitle_only) = build_filter_tokens(req, !is_recommendation);
    let (primary_query, fallback_circle) = build_scope_tokens(raw_query, scope);

    if !raw_query.is_empty() && primary_query.is_none() {
        return FeedPlan::Empty;
    }

    if is_recommendation {
        let mut combined = Vec::new();
        if let Some(q) = primary_query {
            combined.push(q);
        }
        combined.extend(extra_tokens);
        let keyword = if combined.is_empty() {
            " ".to_string()
        } else {
            combined.join(" ")
        };
        return if req.section_id == SECTION_RECOMMENDER {
            FeedPlan::PopularPost(popular_request_body(page, &keyword, subtitle_only, PAGE_SIZE))
        } else {
            FeedPlan::RecommendForUserPost(recommend_for_user_body(
                recommender_uuid,
                page,
                &keyword,
                subtitle_only,
                PAGE_SIZE,
            ))
        };
    }

    let (order, sort) = order_sort_for(&req.sort, &req.section_id);
    if raw_query.is_empty() && extra_tokens.is_empty() {
        let mut url = format!(
            "{API_BASE}/api/works?order={order}&sort={sort}&page={page}&pageSize={PAGE_SIZE}"
        );
        if subtitle_only {
            url.push_str("&subtitle=1");
        }
        if order == "betterRandom" {
            url.push_str("&seed=42");
        }
        return FeedPlan::WorksGet(url);
    }

    let mut primary_tokens = Vec::new();
    if let Some(q) = primary_query {
        primary_tokens.push(q);
    }
    primary_tokens.extend(extra_tokens.iter().cloned());
    let primary_keyword = if primary_tokens.is_empty() {
        " ".to_string()
    } else {
        primary_tokens.join(" ")
    };
    let seed = (order == "betterRandom").then_some(42);
    let body = search_request_body(&primary_keyword, page, order, sort, subtitle_only, PAGE_SIZE, seed);

    let author_circle_fallback_body = fallback_circle.map(|circle_token| {
        let mut fallback_tokens = vec![circle_token];
        fallback_tokens.extend(extra_tokens);
        search_request_body(
            &fallback_tokens.join(" "),
            page,
            order,
            sort,
            subtitle_only,
            PAGE_SIZE,
            seed,
        )
    });

    FeedPlan::SearchPost {
        body,
        author_circle_fallback_body,
    }
}
