//! Shared request header allowlist and hop-by-hop denylist for V1 and V2 transports.

pub(super) fn public_header(name: &str) -> bool {
    matches!(
        name,
        "accept"
            | "accept-language"
            | "accept-encoding"
            | "cache-control"
            | "pragma"
            | "if-none-match"
            | "if-modified-since"
            | "referer"
            | "origin"
            | "user-agent"
            | "sec-fetch-dest"
            | "sec-fetch-mode"
            | "sec-fetch-site"
            | "sec-fetch-user"
            | "sec-ch-ua"
            | "sec-ch-ua-mobile"
            | "sec-ch-ua-platform"
            | "upgrade-insecure-requests"
            | "x-requested-with"
            | "dnt"
            | "priority"
            | "range"
            | "if-range"
            | "sec-gpc"
    )
}

pub(super) fn forbidden_hop_header(name: &str) -> bool {
    matches!(
        name,
        "host"
            | "connection"
            | "keep-alive"
            | "proxy-authenticate"
            | "proxy-authorization"
            | "proxy-connection"
            | "te"
            | "trailer"
            | "transfer-encoding"
            | "upgrade"
            | "content-length"
    )
}
