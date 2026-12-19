use raven_shared_kit::raven::plugin::host_http;
use raven_shared_kit::{
    parse_error, session_get, HttpRequest, KvPair, PluginError, PluginErrorCode,
};

use crate::constants::{
    is_api_host, API_BASE, API_BASE_CANDIDATES, AUTH_LOGIN_PATH, DEFAULT_REFERER,
    SECRET_BEARER_TOKEN,
};

const EMPTY_SEARCH_RESPONSE: &str = r#"{"works":[],"pagination":{"totalCount":0}}"#;

pub fn looks_like_json(text: &str) -> bool {
    let trimmed = text.trim_start();
    trimmed.starts_with('{') || trimmed.starts_with('[')
}

pub fn extract_host(url: &str) -> Option<&str> {
    let rest = url
        .strip_prefix("https://")
        .or_else(|| url.strip_prefix("http://"))?;
    let authority = rest.split(['/', '?', '#']).next()?;
    let host_port = authority.rsplit('@').next().unwrap_or(authority);
    let host = if let Some(after) = host_port.strip_prefix('[') {
        after.split(']').next()?
    } else {
        host_port.split(':').next()?
    };
    if host.is_empty() {
        None
    } else {
        Some(host)
    }
}

pub fn json_escape(input: &str) -> String {
    let mut out = String::with_capacity(input.len() + 2);
    out.push('"');
    for ch in input.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => {
                out.push_str(&format!("\\u{:04x}", c as u32));
            }
            c => out.push(c),
        }
    }
    out.push('"');
    out
}

pub fn default_media_headers() -> Vec<KvPair> {
    vec![KvPair {
        key: "Referer".to_string(),
        value: DEFAULT_REFERER.to_string(),
    }]
}

fn build_api_headers(url: &str, is_post: bool, attach_auth: bool) -> Vec<KvPair> {
    let mut headers = Vec::with_capacity(3);
    headers.push(KvPair {
        key: "Referer".to_string(),
        value: DEFAULT_REFERER.to_string(),
    });
    if is_post {
        headers.push(KvPair {
            key: "Content-Type".to_string(),
            value: "application/json".to_string(),
        });
    }
    let is_login = is_post
        && url
            .split('?')
            .next()
            .is_some_and(|base| base.ends_with(AUTH_LOGIN_PATH));
    if attach_auth && !is_login {
        if let Some(host) = extract_host(url) {
            if is_api_host(host) {
                if let Some(token) = session_get(SECRET_BEARER_TOKEN) {
                    let trimmed = token.trim();
                    if !trimmed.is_empty() {
                        headers.push(KvPair {
                            key: "Authorization".to_string(),
                            value: format!("Bearer {trimmed}"),
                        });
                    }
                }
            }
        }
    }
    headers
}

fn status_to_error(status: u16, has_token: bool) -> PluginError {
    match status {
        401 => PluginError {
            code: PluginErrorCode::AuthRequired,
            detail: if has_token {
                "ASMR Online 登录状态已失效，请重新登录 (HTTP 401)".to_string()
            } else {
                "该接口需要登录 ASMR Online 账号后访问 (HTTP 401)".to_string()
            },
            retry_after_secs: None,
        },
        403 => PluginError {
            code: PluginErrorCode::ChallengeRequired,
            detail: "访问被拒绝 (HTTP 403)".to_string(),
            retry_after_secs: None,
        },
        404 => PluginError {
            code: PluginErrorCode::NotFound,
            detail: "目标内容不存在 (HTTP 404)".to_string(),
            retry_after_secs: None,
        },
        429 => PluginError {
            code: PluginErrorCode::RateLimited,
            detail: "音声 API 限流，请稍后重试 (HTTP 429)".to_string(),
            retry_after_secs: Some(2),
        },
        code => PluginError {
            code: PluginErrorCode::Network,
            detail: format!("音声 API 请求失败：HTTP {code}"),
            retry_after_secs: None,
        },
    }
}

fn has_bearer_token() -> bool {
    session_get(SECRET_BEARER_TOKEN).is_some_and(|t| !t.trim().is_empty())
}

pub fn get_api_json(url: &str) -> Result<String, PluginError> {
    let mut last_err: Option<PluginError> = None;
    for host in API_BASE_CANDIDATES {
        let target = if *host == API_BASE {
            url.to_string()
        } else {
            url.replacen(API_BASE, host, 1)
        };
        let req = HttpRequest {
            method: "GET".to_string(),
            url: target.clone(),
            headers: build_api_headers(&target, false, true),
            body: None,
            profile: "api".to_string(),
            timeout_ms: Some(15_000),
        };
        match host_http::send(&req) {
            Ok(resp) if (200..300).contains(&resp.status) => {
                let text = String::from_utf8_lossy(&resp.body).into_owned();
                if looks_like_json(&text) {
                    return Ok(text);
                }
                last_err = Some(parse_error(format!(
                    "音声 API 节点 {host} 返回了非 JSON 内容"
                )));
            }
            Ok(resp) => {
                let err = status_to_error(resp.status, has_bearer_token());
                if resp.status == 401 || resp.status == 404 {
                    return Err(err);
                }
                last_err = Some(err);
            }
            Err(err) => {
                if matches!(
                    err.code,
                    PluginErrorCode::AuthRequired | PluginErrorCode::NotFound
                ) {
                    return Err(err);
                }
                last_err = Some(err);
            }
        }
    }
    Err(last_err.unwrap_or_else(|| PluginError {
        code: PluginErrorCode::Network,
        detail: "音声 API 全部节点不可用".to_string(),
        retry_after_secs: None,
    }))
}

pub fn post_api_json(path: &str, body: &str, attach_auth: bool) -> Result<String, PluginError> {
    let is_search = path == "/api/search/";
    let mut last_err: Option<PluginError> = None;
    for host in API_BASE_CANDIDATES {
        let target = format!("{host}{path}");
        let req = HttpRequest {
            method: "POST".to_string(),
            url: target.clone(),
            headers: build_api_headers(&target, true, attach_auth),
            body: Some(body.as_bytes().to_vec()),
            profile: "api".to_string(),
            timeout_ms: Some(15_000),
        };
        match host_http::send(&req) {
            Ok(resp) if (200..300).contains(&resp.status) => {
                let text = String::from_utf8_lossy(&resp.body).into_owned();
                if looks_like_json(&text) {
                    return Ok(text);
                }
                last_err = Some(parse_error(format!(
                    "音声 API 节点 {host} 返回了非 JSON 内容"
                )));
            }
            Ok(resp) => {
                let err = status_to_error(resp.status, has_bearer_token());
                if resp.status == 401 {
                    return Err(err);
                }
                if resp.status == 404 && !is_search {
                    return Err(err);
                }
                last_err = Some(err);
            }
            Err(err) => {
                if err.code == PluginErrorCode::AuthRequired {
                    return Err(err);
                }
                if err.code == PluginErrorCode::NotFound && !is_search {
                    return Err(err);
                }
                last_err = Some(err);
            }
        }
    }
    if is_search
        && last_err
            .as_ref()
            .is_some_and(|e| e.code == PluginErrorCode::NotFound)
    {
        return Ok(EMPTY_SEARCH_RESPONSE.to_string());
    }
    Err(last_err.unwrap_or_else(|| PluginError {
        code: PluginErrorCode::Network,
        detail: "音声 API 全部节点不可用".to_string(),
        retry_after_secs: None,
    }))
}
