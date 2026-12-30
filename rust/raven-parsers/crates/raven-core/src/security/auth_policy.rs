//! Site account WebView/Cookie auth policy and validation rules (op 783).
use crate::{
    put_int, put_text,
    wire::{flag, Reader},
};
use std::collections::{HashMap, HashSet};

fn is_safe_cookie_value(value: &str) -> bool {
    !value.is_empty()
        && value.encode_utf16().count() <= 4096
        && value.chars().all(|c| ('!'..='~').contains(&c) && c != ';')
}

fn session_alternatives<'a>(required: &[&'a str], optional: &[&'a str]) -> Vec<&'a str> {
    if required.len() != 1 || !required[0].ends_with("_session") {
        return Vec::new();
    }
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    for &name in optional {
        if matches!(name, "PHPSESSID" | "laravel_session") && seen.insert(name) {
            out.push(name);
        }
    }
    out
}

fn eval_main_frame_nav(phase: &str, is_target_url: bool, accepts_page: bool) -> Option<i32> {
    match phase {
        "LOADING_TARGET" => Some(if is_target_url { 0 } else { 2 }),
        "FORUM" => Some(if accepts_page { 0 } else { 1 }),
        "TARGET_READY" => Some(if is_target_url { 0 } else { 1 }),
        "RESETTING" | "COPYING_IDENTITY" | "TARGET_FAILED" | "VERIFYING" => Some(1),
        _ => None,
    }
}

fn is_hcaptcha_host(host: &str) -> bool {
    host == "hcaptcha.com" || host.ends_with(".hcaptcha.com")
}

fn build_auth_document_policy(
    allow_challenge: bool,
    allows_form: bool,
    media_hosts: &[&str],
    allow_hcaptcha: bool,
) -> String {
    let captcha = if allow_hcaptcha {
        " https://hcaptcha.com https://*.hcaptcha.com"
    } else {
        ""
    };
    let challenge_source = format!(
        "{}{}",
        if allow_challenge {
            " https://challenges.cloudflare.com"
        } else {
            ""
        },
        captcha
    );
    let form_source = if allows_form { "'self'" } else { "'none'" };
    let media_source: String = media_hosts
        .iter()
        .map(|h| format!(" https://{h}"))
        .collect();
    format!(
        "default-src 'self'; base-uri 'self'; object-src 'none'; script-src 'self' 'unsafe-inline' 'unsafe-eval'{challenge_source}; style-src 'self' 'unsafe-inline'{captcha}; frame-src 'self'{challenge_source}; connect-src 'self'{challenge_source}; worker-src blob:; img-src 'self' data: blob:{media_source}; font-src 'self' data:; form-action {form_source}"
    )
}

fn put_strings(out: &mut Vec<u8>, values: &[&str]) {
    put_int(out, values.len() as i32);
    for &value in values {
        put_text(out, value);
    }
}

pub(super) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    match r.text()? {
        "SESSION_ALTERNATIVES" => {
            let required = r.strings()?;
            let optional = r.strings()?;
            r.finish()?;
            let alts = session_alternatives(&required, &optional);
            put_strings(&mut out, &alts);
        }
        "MAIN_FRAME_NAV" => {
            let phase = r.text()?;
            let is_target_url = flag(&mut r)?;
            let accepts_page = flag(&mut r)?;
            r.finish()?;
            put_int(
                &mut out,
                eval_main_frame_nav(phase, is_target_url, accepts_page)?,
            );
        }
        "ALLOWS_MAIN_FRAME_REQUEST" => {
            let phase = r.text()?;
            let method = r.text()?;
            let is_target_url = flag(&mut r)?;
            let accepts_page = flag(&mut r)?;
            let is_login_host = flag(&mut r)?;
            r.finish()?;
            let nav_ok = eval_main_frame_nav(phase, is_target_url, accepts_page)? == 0;
            let allowed = nav_ok
                && match method.to_ascii_uppercase().as_str() {
                    "GET" | "HEAD" => true,
                    "POST" => phase == "FORUM" && is_login_host,
                    _ => false,
                };
            put_int(&mut out, i32::from(allowed));
        }
        "SHOULD_AUTO_ADVANCE" => {
            let has_identity = flag(&mut r)?;
            let same_host_login = flag(&mut r)?;
            let login_path = r.text()?;
            let current_path = r.text()?;
            r.finish()?;
            let allowed = has_identity
                && (!same_host_login || login_path.is_empty() || current_path != login_path);
            put_int(&mut out, i32::from(allowed));
        }
        "HANDLES_MAIN_FRAME_ERROR" => {
            let phase = r.text()?;
            let accepts_page = flag(&mut r)?;
            let target_visit_started = flag(&mut r)?;
            let is_allowed_url = flag(&mut r)?;
            r.finish()?;
            let handled = match phase {
                "LOADING_TARGET" => accepts_page || target_visit_started || !is_allowed_url,
                "FORUM" => accepts_page,
                "TARGET_READY" | "RESETTING" | "COPYING_IDENTITY" | "TARGET_FAILED"
                | "VERIFYING" => false,
                _ => return None,
            };
            put_int(&mut out, i32::from(handled));
        }
        "HANDLES_SSL_ERROR" => {
            let phase = r.text()?;
            let accepts_page = flag(&mut r)?;
            let target_visit_started = flag(&mut r)?;
            let error_url = r.text()?;
            let has_current_url = flag(&mut r)?;
            let current_url = r.text()?;
            let login_url = r.text()?;
            r.finish()?;
            let handled = match phase {
                "LOADING_TARGET" => {
                    accepts_page
                        || (target_visit_started && has_current_url && error_url == current_url)
                }
                "FORUM" => {
                    accepts_page
                        && ((has_current_url && error_url == current_url)
                            || !has_current_url
                            || current_url.trim().is_empty()
                            || error_url == login_url)
                }
                "TARGET_READY" | "RESETTING" | "COPYING_IDENTITY" | "TARGET_FAILED"
                | "VERIFYING" => false,
                _ => return None,
            };
            put_int(&mut out, i32::from(handled));
        }
        "IS_SAFE_COOKIE_VALUE" => {
            let value = r.text()?;
            r.finish()?;
            put_int(&mut out, i32::from(is_safe_cookie_value(value)));
        }
        "PARSE_FILTER_COOKIES" => {
            let raw_inputs = r.strings()?;
            let allowed_names: HashSet<&str> = r.strings()?.into_iter().collect();
            r.finish()?;
            let mut entries: Vec<(&str, &str)> = Vec::new();
            let mut positions: HashMap<&str, usize> = HashMap::new();
            for raw in raw_inputs {
                if raw.trim().is_empty() {
                    continue;
                }
                let stripped = raw.trim();
                let stripped = stripped.strip_prefix("Cookie:").unwrap_or(stripped);
                let stripped = stripped.strip_prefix("cookie:").unwrap_or(stripped).trim();
                for token in stripped.split([';', '\n', '\r']) {
                    let trimmed = token.trim();
                    if trimmed.is_empty() {
                        continue;
                    }
                    let Some(eq_idx) = trimmed.find('=') else {
                        continue;
                    };
                    if eq_idx == 0 {
                        continue;
                    }
                    let name = trimmed[..eq_idx].trim();
                    let value = trimmed[eq_idx + 1..].trim();
                    if allowed_names.contains(name) && is_safe_cookie_value(value) {
                        if let Some(&pos) = positions.get(name) {
                            entries[pos].1 = value;
                        } else {
                            let pos = entries.len();
                            positions.insert(name, pos);
                            entries.push((name, value));
                        }
                    }
                }
            }
            put_int(&mut out, entries.len() as i32);
            for (k, v) in entries {
                put_text(&mut out, k);
                put_text(&mut out, v);
            }
        }
        "VALIDATE_REQUIRED_COOKIES" => {
            let cookie_count = r.count()?;
            let mut cookies: HashMap<&str, &str> = HashMap::with_capacity(cookie_count);
            for _ in 0..cookie_count {
                let name = r.text()?;
                let value = r.text()?;
                cookies.insert(name, value);
            }
            let required = r.strings()?;
            let optional = r.strings()?;
            r.finish()?;
            let alternatives = session_alternatives(&required, &optional);
            let mut issues: Vec<String> = Vec::new();
            if !alternatives.is_empty() {
                let mut seen = HashSet::new();
                let mut names = Vec::new();
                for &n in required.iter().chain(alternatives.iter()) {
                    if seen.insert(n) {
                        names.push(n);
                    }
                }
                if !names
                    .iter()
                    .any(|n| cookies.get(n).is_some_and(|v| !v.trim().is_empty()))
                {
                    issues.push(format!("请至少提供一种会话 Cookie：{}", names.join("、")));
                }
            } else {
                for &name in &required {
                    let value = cookies.get(name).map(|v| v.trim()).unwrap_or("");
                    if value.is_empty() {
                        issues.push(format!("缺少必需 Cookie：{name}"));
                        continue;
                    }
                    match name {
                        "ipb_member_id" => {
                            if value.parse::<i64>().ok().filter(|&n| n > 0).is_none() {
                                issues.push("ipb_member_id 必须为正整数".to_owned());
                            }
                        }
                        "ipb_pass_hash" => {
                            let valid = (16..=128).contains(&value.len())
                                && value
                                    .bytes()
                                    .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-');
                            if !valid {
                                issues.push(
                                    "ipb_pass_hash 格式无效（需为 16–128 位字母/数字/下划线/连字符）"
                                        .to_owned(),
                                );
                            }
                        }
                        _ => {}
                    }
                }
            }
            put_int(&mut out, issues.len() as i32);
            for issue in issues {
                put_text(&mut out, &issue);
            }
        }
        "IS_HCAPTCHA_HOST" => {
            let host = r.text()?;
            r.finish()?;
            put_int(&mut out, i32::from(is_hcaptcha_host(host)));
        }
        "ALLOWS_AUTH_RESOURCE" => {
            let method = r.text()?;
            let url = r.text()?;
            let has_https_host = flag(&mut r)?;
            let https_host = r.text()?;
            let first_party_hosts: HashSet<&str> = r.strings()?.into_iter().collect();
            let allow_challenge = flag(&mut r)?;
            let media_hosts: HashSet<&str> = r.strings()?.into_iter().collect();
            let allow_hcaptcha = flag(&mut r)?;
            r.finish()?;
            let allowed = if allow_challenge && (url == "about:blank" || url == "about:srcdoc") {
                method.eq_ignore_ascii_case("GET")
            } else if !has_https_host {
                false
            } else if media_hosts.contains(https_host) {
                matches!(method.to_ascii_uppercase().as_str(), "GET" | "HEAD")
            } else if !first_party_hosts.contains(https_host)
                && !(allow_challenge && https_host == "challenges.cloudflare.com")
                && !(allow_hcaptcha && is_hcaptcha_host(https_host))
            {
                false
            } else {
                matches!(
                    method.to_ascii_uppercase().as_str(),
                    "GET" | "HEAD" | "POST" | "OPTIONS"
                )
            };
            put_int(&mut out, i32::from(allowed));
        }
        "AUTH_DOCUMENT_POLICIES" => {
            let first_party_hosts = r.strings()?;
            let allow_challenge = flag(&mut r)?;
            let form_hosts: HashSet<&str> = r.strings()?.into_iter().collect();
            let media_hosts = r.strings()?;
            let allow_hcaptcha = flag(&mut r)?;
            r.finish()?;
            let mut policies: Vec<(String, String)> = Vec::new();
            for host in first_party_hosts {
                let login = form_hosts.contains(host);
                policies.push((
                    format!("https://{host}"),
                    build_auth_document_policy(
                        allow_challenge,
                        login,
                        &media_hosts,
                        allow_hcaptcha && login,
                    ),
                ));
            }
            if allow_challenge {
                policies.push((
                    "https://challenges.cloudflare.com".to_owned(),
                    build_auth_document_policy(false, true, &[], false),
                ));
            }
            put_int(&mut out, policies.len() as i32);
            for (origin, csp) in policies {
                put_text(&mut out, &origin);
                put_text(&mut out, &csp);
            }
        }
        _ => return None,
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::security;

    fn packet(action: &str) -> Vec<u8> {
        let mut out = Vec::new();
        put_text(&mut out, action);
        out
    }

    fn push_strings(out: &mut Vec<u8>, items: &[&str]) {
        put_int(out, items.len() as i32);
        for &item in items {
            put_text(out, item);
        }
    }

    fn call_int(mut req: Vec<u8>) -> Option<i32> {
        let out = security::run(783, &mut req)?;
        assert!(
            req.iter().all(|&b| b == 0),
            "request buffer must be zeroized"
        );
        let mut r = Reader(&out);
        let value = r.int()?;
        r.finish()?;
        Some(value)
    }

    fn call_strings(mut req: Vec<u8>) -> Option<Vec<String>> {
        let out = security::run(783, &mut req)?;
        assert!(req.iter().all(|&b| b == 0));
        let mut r = Reader(&out);
        let count = r.count()?;
        let items = (0..count)
            .map(|_| Some(r.text()?.to_owned()))
            .collect::<Option<Vec<_>>>()?;
        r.finish()?;
        Some(items)
    }

    #[test]
    fn session_alternatives_and_main_frame_policies() {
        let mut req = packet("SESSION_ALTERNATIVES");
        push_strings(&mut req, &["hanime1_session"]);
        push_strings(
            &mut req,
            &["cf_clearance", "laravel_session", "PHPSESSID", "PHPSESSID"],
        );
        assert_eq!(
            call_strings(req),
            Some(vec!["laravel_session".to_owned(), "PHPSESSID".to_owned()])
        );

        let mut req_none = packet("SESSION_ALTERNATIVES");
        push_strings(&mut req_none, &["ipb_member_id", "ipb_pass_hash"]);
        push_strings(&mut req_none, &["PHPSESSID"]);
        assert_eq!(call_strings(req_none), Some(vec![]));

        let mut nav = packet("MAIN_FRAME_NAV");
        put_text(&mut nav, "LOADING_TARGET");
        put_int(&mut nav, 0);
        put_int(&mut nav, 0);
        assert_eq!(call_int(nav), Some(2)); // FAIL_TARGET

        let mut allow_post = packet("ALLOWS_MAIN_FRAME_REQUEST");
        put_text(&mut allow_post, "FORUM");
        put_text(&mut allow_post, "post");
        put_int(&mut allow_post, 0);
        put_int(&mut allow_post, 1);
        put_int(&mut allow_post, 1);
        assert_eq!(call_int(allow_post), Some(1));

        let mut deny_post = packet("ALLOWS_MAIN_FRAME_REQUEST");
        put_text(&mut deny_post, "LOADING_TARGET");
        put_text(&mut deny_post, "POST");
        put_int(&mut deny_post, 1);
        put_int(&mut deny_post, 1);
        put_int(&mut deny_post, 1);
        assert_eq!(call_int(deny_post), Some(0));

        let mut bad_phase = packet("MAIN_FRAME_NAV");
        put_text(&mut bad_phase, "BOGUS");
        put_int(&mut bad_phase, 1);
        put_int(&mut bad_phase, 1);
        assert_eq!(call_int(bad_phase), None);
    }

    #[test]
    fn auto_advance_and_error_handlers() {
        let mut adv = packet("SHOULD_AUTO_ADVANCE");
        put_int(&mut adv, 1);
        put_int(&mut adv, 1);
        put_text(&mut adv, "/login");
        put_text(&mut adv, "/login");
        assert_eq!(call_int(adv), Some(0));

        let mut adv_ok = packet("SHOULD_AUTO_ADVANCE");
        put_int(&mut adv_ok, 1);
        put_int(&mut adv_ok, 1);
        put_text(&mut adv_ok, "/login");
        put_text(&mut adv_ok, "/");
        assert_eq!(call_int(adv_ok), Some(1));

        let mut err = packet("HANDLES_MAIN_FRAME_ERROR");
        put_text(&mut err, "LOADING_TARGET");
        put_int(&mut err, 0);
        put_int(&mut err, 0);
        put_int(&mut err, 0);
        assert_eq!(call_int(err), Some(1));

        let mut ssl = packet("HANDLES_SSL_ERROR");
        put_text(&mut ssl, "FORUM");
        put_int(&mut ssl, 1);
        put_int(&mut ssl, 0);
        put_text(&mut ssl, "https://login.example/a");
        put_int(&mut ssl, 1);
        put_text(&mut ssl, "https://login.example/b");
        put_text(&mut ssl, "https://login.example/a");
        assert_eq!(call_int(ssl), Some(1));

        let mut ssl_off = packet("HANDLES_SSL_ERROR");
        put_text(&mut ssl_off, "VERIFYING");
        put_int(&mut ssl_off, 1);
        put_int(&mut ssl_off, 1);
        put_text(&mut ssl_off, "https://login.example/a");
        put_int(&mut ssl_off, 1);
        put_text(&mut ssl_off, "https://login.example/a");
        put_text(&mut ssl_off, "https://login.example/a");
        assert_eq!(call_int(ssl_off), Some(0));
    }

    #[test]
    fn cookie_safety_parsing_and_validation() {
        let mut safe = packet("IS_SAFE_COOKIE_VALUE");
        put_text(&mut safe, "abc_123");
        assert_eq!(call_int(safe), Some(1));
        let mut unsafe_val = packet("IS_SAFE_COOKIE_VALUE");
        put_text(&mut unsafe_val, "abc;def");
        assert_eq!(call_int(unsafe_val), Some(0));

        let mut parse = packet("PARSE_FILTER_COOKIES");
        push_strings(
            &mut parse,
            &[
                "Cookie: ipb_member_id=12; skip=1\nipb_pass_hash=bad;val",
                "ipb_pass_hash=0123456789abcdef",
            ],
        );
        push_strings(&mut parse, &["ipb_member_id", "ipb_pass_hash"]);
        let out = security::run(783, &mut parse).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(2));
        assert_eq!((r.text(), r.text()), (Some("ipb_member_id"), Some("12")));
        assert_eq!(
            (r.text(), r.text()),
            (Some("ipb_pass_hash"), Some("0123456789abcdef"))
        );
        r.finish().unwrap();

        let mut val_ok = packet("VALIDATE_REQUIRED_COOKIES");
        put_int(&mut val_ok, 1);
        put_text(&mut val_ok, "laravel_session");
        put_text(&mut val_ok, "token");
        push_strings(&mut val_ok, &["hanime1_session"]);
        push_strings(&mut val_ok, &["laravel_session"]);
        assert_eq!(call_strings(val_ok), Some(vec![]));

        let mut val_bad = packet("VALIDATE_REQUIRED_COOKIES");
        put_int(&mut val_bad, 2);
        put_text(&mut val_bad, "ipb_member_id");
        put_text(&mut val_bad, "0");
        put_text(&mut val_bad, "ipb_pass_hash");
        put_text(&mut val_bad, "short");
        push_strings(&mut val_bad, &["ipb_member_id", "ipb_pass_hash"]);
        push_strings(&mut val_bad, &[]);
        let issues = call_strings(val_bad).unwrap();
        assert_eq!(issues.len(), 2);
        assert!(issues[0].contains("ipb_member_id"));
        assert!(issues[1].contains("ipb_pass_hash"));
    }

    #[test]
    fn hcaptcha_resource_and_csp_policies_match_contract() {
        for (host, expected) in [
            ("hcaptcha.com", 1),
            ("js.hcaptcha.com", 1),
            ("evilhcaptcha.com", 0),
            ("hcaptcha.com.evil.test", 0),
        ] {
            let mut req = packet("IS_HCAPTCHA_HOST");
            put_text(&mut req, host);
            assert_eq!(call_int(req), Some(expected));
        }

        let allow_res = |method: &str, url: &str, host: Option<&str>, chal: bool, hcap: bool| {
            let mut req = packet("ALLOWS_AUTH_RESOURCE");
            put_text(&mut req, method);
            put_text(&mut req, url);
            put_int(&mut req, i32::from(host.is_some()));
            put_text(&mut req, host.unwrap_or(""));
            push_strings(&mut req, &["login.example"]);
            put_int(&mut req, i32::from(chal));
            push_strings(&mut req, &["img.example"]);
            put_int(&mut req, i32::from(hcap));
            call_int(req)
        };
        assert_eq!(allow_res("get", "about:srcdoc", None, true, false), Some(1));
        assert_eq!(
            allow_res("POST", "about:srcdoc", None, true, false),
            Some(0)
        );
        assert_eq!(
            allow_res(
                "GET",
                "https://img.example/a.png",
                Some("img.example"),
                false,
                false
            ),
            Some(1)
        );
        assert_eq!(
            allow_res(
                "POST",
                "https://img.example/a.png",
                Some("img.example"),
                false,
                false
            ),
            Some(0)
        );
        assert_eq!(
            allow_res(
                "POST",
                "https://api.hcaptcha.com/check",
                Some("api.hcaptcha.com"),
                true,
                true
            ),
            Some(1)
        );
        assert_eq!(
            allow_res(
                "GET",
                "https://cdn.example/x.js",
                Some("cdn.example"),
                true,
                true
            ),
            Some(0)
        );

        let mut csp = packet("AUTH_DOCUMENT_POLICIES");
        push_strings(&mut csp, &["login.example", "target.example"]);
        put_int(&mut csp, 1);
        push_strings(&mut csp, &["login.example"]);
        push_strings(&mut csp, &["img.example"]);
        put_int(&mut csp, 1);
        let out = security::run(783, &mut csp).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(3));
        assert_eq!(r.text(), Some("https://login.example"));
        let login_csp = r.text().unwrap();
        assert!(login_csp.contains("https://challenges.cloudflare.com"));
        assert!(login_csp.contains("https://*.hcaptcha.com"));
        assert!(login_csp.contains("https://img.example"));
        assert!(login_csp.contains("form-action 'self'"));
        assert_eq!(r.text(), Some("https://target.example"));
        let target_csp = r.text().unwrap();
        assert!(!target_csp.contains("hcaptcha.com"));
        assert!(target_csp.contains("form-action 'none'"));
        assert_eq!(r.text(), Some("https://challenges.cloudflare.com"));
        let chal_csp = r.text().unwrap();
        assert!(chal_csp.contains("form-action 'self'"));
        r.finish().unwrap();
    }
}
