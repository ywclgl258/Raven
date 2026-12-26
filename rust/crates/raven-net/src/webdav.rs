use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use bytes::Bytes;
use quick_xml::events::Event;
use quick_xml::Reader;
use reqwest::header::{AUTHORIZATION, CONTENT_TYPE, ETAG, IF_MATCH};
use reqwest::{Client, Method, StatusCode};
use url::Url;

use crate::client::{ClientProfile, RavenHttpPool};
use crate::error::NetError;

const PROPFIND_BODY: &str = r#"<?xml version="1.0" encoding="utf-8" ?>
<d:propfind xmlns:d="DAV:">
  <d:prop>
    <d:getetag/>
    <d:getcontentlength/>
    <d:getlastmodified/>
    <d:resourcetype/>
  </d:prop>
</d:propfind>"#;

/// WebDAV connection config mirroring v1 `WebDavCredentialStore`.
///
/// Strictly enforces `https://` unless `allow_insecure_http_for_loopback` is explicitly enabled
/// for loopback hosts in local integration tests.
#[derive(Debug, Clone)]
pub struct WebDavConfig {
    pub endpoint_url: String,
    pub username: String,
    pub password: String,
    pub allow_insecure_http_for_loopback: bool,
}

impl WebDavConfig {
    pub fn new(
        endpoint_url: impl Into<String>,
        username: impl Into<String>,
        password: impl Into<String>,
    ) -> Self {
        Self {
            endpoint_url: endpoint_url.into(),
            username: username.into(),
            password: password.into(),
            allow_insecure_http_for_loopback: false,
        }
    }

    /// Validates endpoint scheme, credentials, and normalizes the base URL.
    pub fn validate(&self) -> Result<Url, NetError> {
        let trimmed = self.endpoint_url.trim();
        let parsed = Url::parse(trimmed)?;
        let scheme = parsed.scheme();
        if scheme.eq_ignore_ascii_case("https") {
            // OK
        } else if scheme.eq_ignore_ascii_case("http")
            && self.allow_insecure_http_for_loopback
            && is_loopback_host(parsed.host_str())
        {
            // Explicitly permitted loopback test endpoint
        } else {
            return Err(NetError::InvalidConfig(
                "WebDAV endpoint must use HTTPS".into(),
            ));
        }
        if self.username.trim().is_empty() {
            return Err(NetError::InvalidConfig(
                "WebDAV username must not be empty".into(),
            ));
        }
        if self.password.is_empty() {
            return Err(NetError::InvalidConfig(
                "WebDAV password must not be empty".into(),
            ));
        }
        Ok(parsed)
    }

    /// Encodes HTTP Basic Authorization header value.
    pub fn basic_auth_header(&self) -> String {
        let raw = format!("{}:{}", self.username.trim(), self.password);
        format!("Basic {}", STANDARD.encode(raw.as_bytes()))
    }
}

fn is_loopback_host(host: Option<&str>) -> bool {
    matches!(
        host.map(|h| h.trim_matches(['[', ']'])),
        Some("127.0.0.1" | "::1" | "localhost")
    )
}

/// Joins a relative WebDAV path onto `base` without dropping base path segments or doubling `/`.
pub fn join_dav_url(base: &Url, rel_path: &str) -> Result<Url, NetError> {
    let trimmed = rel_path.trim();
    if trimmed.is_empty() || trimmed == "/" {
        return Ok(base.clone());
    }
    let clean_rel = trimmed.trim_start_matches('/');
    for seg in clean_rel.split('/') {
        if seg == ".." {
            return Err(NetError::InvalidConfig(
                "WebDAV path must not contain '..' traversal segments".into(),
            ));
        }
    }
    let mut joined = base.clone();
    let base_path = base.path().trim_end_matches('/');
    let full_path = if base_path.is_empty() {
        format!("/{clean_rel}")
    } else {
        format!("{base_path}/{clean_rel}")
    };
    joined.set_path(&full_path);
    Ok(joined)
}

/// Parsed resource entry from a WebDAV `PROPFIND` multistatus XML response.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct WebDavResource {
    pub href: String,
    pub etag: Option<String>,
    pub content_length: Option<u64>,
    pub last_modified: Option<String>,
    pub is_collection: bool,
}

/// Object returned by [`WebDavClient::get`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WebDavObject {
    pub bytes: Bytes,
    pub etag: Option<String>,
}

/// WebDAV client strictly bound to `ClientProfile::ExternalApi` from [`RavenHttpPool`]
/// (zero site cookie leakage, no-redirect to prevent leaking Basic Auth cross-host).
#[derive(Clone)]
pub struct WebDavClient {
    client: Client,
    base_url: Url,
    auth_header: String,
}

impl WebDavClient {
    pub fn new(pool: &RavenHttpPool, config: WebDavConfig) -> Result<Self, NetError> {
        let base_url = config.validate()?;
        let auth_header = config.basic_auth_header();
        let client = pool.no_redirect_client(ClientProfile::ExternalApi).clone();
        Ok(Self {
            client,
            base_url,
            auth_header,
        })
    }

    pub fn base_url(&self) -> &Url {
        &self.base_url
    }

    /// Executes HTTP `PROPFIND` at `path` with `Depth: <depth>` and parses the multistatus XML.
    pub async fn propfind(
        &self,
        path: &str,
        depth: &str,
    ) -> Result<Vec<WebDavResource>, NetError> {
        let url = join_dav_url(&self.base_url, path)?;
        let method = Method::from_bytes(b"PROPFIND")
            .map_err(|e| NetError::InvalidConfig(e.to_string()))?;
        let resp = self
            .client
            .request(method, url.clone())
            .header(AUTHORIZATION, &self.auth_header)
            .header("Depth", depth)
            .header(CONTENT_TYPE, "application/xml; charset=utf-8")
            .body(PROPFIND_BODY)
            .send()
            .await?;

        let status = resp.status();
        if status != StatusCode::MULTI_STATUS && !status.is_success() {
            return Err(NetError::HttpStatus {
                status: status.as_u16(),
                url: url.to_string(),
                message: format!("PROPFIND failed with HTTP {}", status.as_u16()),
            });
        }
        let xml = resp.text().await?;
        parse_propfind_xml(&xml)
    }

    /// Executes HTTP `GET` at `path` and returns response bytes alongside optional `ETag`.
    pub async fn get(&self, path: &str) -> Result<WebDavObject, NetError> {
        let url = join_dav_url(&self.base_url, path)?;
        let resp = self
            .client
            .get(url.clone())
            .header(AUTHORIZATION, &self.auth_header)
            .send()
            .await?;

        let status = resp.status();
        if !status.is_success() {
            return Err(NetError::HttpStatus {
                status: status.as_u16(),
                url: url.to_string(),
                message: format!("GET failed with HTTP {}", status.as_u16()),
            });
        }
        let etag = extract_etag(resp.headers());
        let bytes = resp.bytes().await?;
        Ok(WebDavObject { bytes, etag })
    }

    /// Executes HTTP `PUT` at `path` with optional `If-Match` optimistic locking.
    /// Returns `Err(NetError::Conflict)` on HTTP 412 Precondition Failed.
    pub async fn put(
        &self,
        path: &str,
        body: Bytes,
        if_match_etag: Option<&str>,
    ) -> Result<Option<String>, NetError> {
        let url = join_dav_url(&self.base_url, path)?;
        let mut req = self
            .client
            .put(url.clone())
            .header(AUTHORIZATION, &self.auth_header)
            .header(CONTENT_TYPE, "application/octet-stream")
            .body(body);

        if let Some(etag) = if_match_etag.map(str::trim).filter(|s| !s.is_empty()) {
            req = req.header(IF_MATCH, etag);
        }

        let resp = req.send().await?;
        let status = resp.status();
        let remote_etag = extract_etag(resp.headers());

        if status == StatusCode::PRECONDITION_FAILED {
            return Err(NetError::Conflict {
                status: status.as_u16(),
                remote_etag,
                message: format!("ETag mismatch while updating {url}"),
            });
        }
        if !status.is_success() {
            return Err(NetError::HttpStatus {
                status: status.as_u16(),
                url: url.to_string(),
                message: format!("PUT failed with HTTP {}", status.as_u16()),
            });
        }
        Ok(remote_etag)
    }

    /// Executes HTTP `MKCOL` to create a remote directory collection.
    pub async fn mkcol(&self, path: &str) -> Result<(), NetError> {
        let url = join_dav_url(&self.base_url, path)?;
        let method =
            Method::from_bytes(b"MKCOL").map_err(|e| NetError::InvalidConfig(e.to_string()))?;
        let resp = self
            .client
            .request(method, url.clone())
            .header(AUTHORIZATION, &self.auth_header)
            .send()
            .await?;

        let status = resp.status();
        if status.is_success() {
            return Ok(());
        }
        Err(NetError::HttpStatus {
            status: status.as_u16(),
            url: url.to_string(),
            message: format!("MKCOL failed with HTTP {}", status.as_u16()),
        })
    }
}

fn extract_etag(headers: &reqwest::header::HeaderMap) -> Option<String> {
    headers
        .get(ETAG)
        .and_then(|v| v.to_str().ok())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_owned)
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum PropField {
    Href,
    Etag,
    ContentLength,
    LastModified,
}

/// Parses a WebDAV `PROPFIND` XML multistatus response regardless of namespace prefixes
/// (`d:`, `D:`, `lp1:`, or unprefixed).
pub fn parse_propfind_xml(xml: &str) -> Result<Vec<WebDavResource>, NetError> {
    let mut reader = Reader::from_str(xml);
    reader.config_mut().trim_text(true);

    let mut buf = Vec::new();
    let mut resources = Vec::new();
    let mut current: Option<WebDavResource> = None;
    let mut active_field: Option<PropField> = None;
    let mut in_resourcetype = false;

    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(e)) => {
                let local = e.local_name();
                let name = local.as_ref();
                if name.eq_ignore_ascii_case(b"response") {
                    current = Some(WebDavResource::default());
                } else if current.is_some() {
                    if name.eq_ignore_ascii_case(b"href") {
                        active_field = Some(PropField::Href);
                    } else if name.eq_ignore_ascii_case(b"getetag") {
                        active_field = Some(PropField::Etag);
                    } else if name.eq_ignore_ascii_case(b"getcontentlength") {
                        active_field = Some(PropField::ContentLength);
                    } else if name.eq_ignore_ascii_case(b"getlastmodified") {
                        active_field = Some(PropField::LastModified);
                    } else if name.eq_ignore_ascii_case(b"resourcetype") {
                        in_resourcetype = true;
                    } else if in_resourcetype && name.eq_ignore_ascii_case(b"collection") {
                        if let Some(res) = current.as_mut() {
                            res.is_collection = true;
                        }
                    }
                }
            }
            Ok(Event::Empty(e)) => {
                let local = e.local_name();
                if in_resourcetype && local.as_ref().eq_ignore_ascii_case(b"collection") {
                    if let Some(res) = current.as_mut() {
                        res.is_collection = true;
                    }
                }
            }
            Ok(Event::Text(e)) => {
                if let (Some(res), Some(field)) = (current.as_mut(), active_field) {
                    let text = e
                        .unescape()
                        .map_err(|err| NetError::XmlParse(err.to_string()))?;
                    apply_prop_text(res, field, text.trim());
                }
            }
            Ok(Event::CData(e)) => {
                if let (Some(res), Some(field)) = (current.as_mut(), active_field) {
                    let text = String::from_utf8_lossy(e.as_ref());
                    apply_prop_text(res, field, text.trim());
                }
            }
            Ok(Event::End(e)) => {
                let local = e.local_name();
                let name = local.as_ref();
                if name.eq_ignore_ascii_case(b"response") {
                    if let Some(res) = current.take() {
                        if !res.href.is_empty() {
                            resources.push(res);
                        }
                    }
                    active_field = None;
                    in_resourcetype = false;
                } else if name.eq_ignore_ascii_case(b"resourcetype") {
                    in_resourcetype = false;
                } else if matches!(active_field, Some(PropField::Href))
                    && name.eq_ignore_ascii_case(b"href")
                    || matches!(active_field, Some(PropField::Etag))
                        && name.eq_ignore_ascii_case(b"getetag")
                    || matches!(active_field, Some(PropField::ContentLength))
                        && name.eq_ignore_ascii_case(b"getcontentlength")
                    || matches!(active_field, Some(PropField::LastModified))
                        && name.eq_ignore_ascii_case(b"getlastmodified")
                {
                    active_field = None;
                }
            }
            Ok(Event::Eof) => break,
            Err(err) => return Err(NetError::XmlParse(err.to_string())),
            _ => {}
        }
        buf.clear();
    }

    Ok(resources)
}

fn apply_prop_text(res: &mut WebDavResource, field: PropField, text: &str) {
    if text.is_empty() {
        return;
    }
    match field {
        PropField::Href => res.href.push_str(text),
        PropField::Etag => {
            res.etag = Some(match res.etag.take() {
                Some(mut prev) => {
                    prev.push_str(text);
                    prev
                }
                None => text.to_owned(),
            });
        }
        PropField::ContentLength => {
            if let Ok(len) = text.parse::<u64>() {
                res.content_length = Some(len);
            }
        }
        PropField::LastModified => {
            res.last_modified = Some(match res.last_modified.take() {
                Some(mut prev) => {
                    prev.push_str(text);
                    prev
                }
                None => text.to_owned(),
            });
        }
    }
}
