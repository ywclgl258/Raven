//! Rewrite HLS references into authenticated, registration-scoped capabilities.
//! The player never supplies an upstream URL. A new registration owns a new table.

use std::collections::HashMap;
use std::sync::Mutex;

use raven_net::same_origin;
use sha2::{Digest, Sha256};
use url::{Host, Url};

use crate::auth::ProxyToken;

pub(crate) const MIME: &str = "application/vnd.apple.mpegurl";
pub(crate) const MAX_INPUT: usize = 2 * 1024 * 1024;
const MAX_OUTPUT: usize = 8 * 1024 * 1024;
const MAX_URL: usize = 8192;
const MAX_LINKS: usize = 16_384;

#[derive(Clone, Copy, PartialEq, Eq)]
pub(crate) enum Kind {
    Playlist,
    Media,
    Key,
}

#[derive(Clone)]
pub(crate) struct Target {
    pub url: Url,
    pub kind: Kind,
}

pub(crate) struct Routes {
    pub scope: String,
    targets: Mutex<HashMap<String, Target>>,
}

pub(crate) struct Manifest {
    pub text: String,
    pub master: bool,
}

#[derive(Debug, PartialEq, Eq)]
pub(crate) enum Error {
    Invalid,
    TooLarge,
}

impl Routes {
    pub fn new() -> Self {
        Self {
            scope: ProxyToken::generate().as_str().to_owned(),
            targets: Mutex::new(HashMap::new()),
        }
    }

    pub fn lookup(&self, key: &str) -> Option<Target> {
        self.targets
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .get(key)
            .cloned()
    }

    pub fn rewrite(
        &self,
        text: &str,
        root: &Url,
        base: &Url,
        port: u16,
        token: &ProxyToken,
    ) -> Result<Manifest, Error> {
        if text.len() > MAX_INPUT {
            return Err(Error::TooLarge);
        }
        let mut output = String::with_capacity(text.len());
        let mut targets = HashMap::new();
        let mut total = 0;
        let mut link = |raw: &str, kind: Kind| -> Result<String, Error> {
            if raw.is_empty() || raw.contains("{$") || raw.contains(['\\', '"']) {
                return Err(Error::Invalid);
            }
            if raw.len() > MAX_URL {
                return Err(Error::TooLarge);
            }
            let mut url = base.join(raw).map_err(|_| Error::Invalid)?;
            url.set_fragment(None);
            if !allowed(root, &url) || !allowed(base, &url) {
                return Err(Error::Invalid);
            }
            let suffix = match kind {
                Kind::Playlist => "m3u8",
                Kind::Key => "key",
                Kind::Media => match url.path().rsplit('.').next().unwrap_or_default() {
                    ext @ ("aac" | "m4s" | "mp4" | "ts" | "vtt" | "webvtt" | "ac3" | "m4a"
                    | "mp3" | "m3u8") => ext,
                    _ => "ts",
                },
            };
            let key = format!(
                "{}.{}",
                hex::encode(Sha256::digest(url.as_str().as_bytes())),
                suffix
            );
            if !targets.contains_key(&key) {
                total += url.as_str().len();
                if targets.len() >= MAX_LINKS || total > MAX_OUTPUT {
                    return Err(Error::TooLarge);
                }
                targets.insert(key.clone(), Target { url, kind });
            }
            Ok(format!(
                "http://127.0.0.1:{port}/hls/{}/{key}?token={}",
                self.scope,
                token.as_str()
            ))
        };

        let mut master = false;
        let mut variant = false;
        let mut lines = text.trim_start_matches('\u{feff}').lines();
        if lines.next().map(str::trim) != Some("#EXTM3U") {
            return Err(Error::Invalid);
        }
        output.push_str("#EXTM3U\n");
        for raw in lines {
            if raw.chars().any(|c| c.is_control() && c != '\t') {
                return Err(Error::Invalid);
            }
            let line = raw.trim();
            // Refuse malformed mixed-case directives instead of letting a more
            // permissive player interpret them as a direct connection.
            if line.starts_with('#')
                && !line.starts_with("#EXT-X-")
                && line
                    .get(..7)
                    .is_some_and(|s| s.eq_ignore_ascii_case("#EXT-X-"))
            {
                return Err(Error::Invalid);
            }
            if let Some(tag) = line.strip_prefix("#EXT-X-") {
                let (name, values) = tag.split_once(':').unwrap_or((tag, ""));
                // A steering manifest can give the player fresh, unmapped CDN addresses.
                // Play the declared variants directly through this proxy instead.
                if name == "CONTENT-STEERING" {
                    continue;
                }
                let kind = match name {
                    "STREAM-INF" => {
                        master = true;
                        variant = true;
                        Kind::Playlist
                    }
                    "MEDIA" | "I-FRAME-STREAM-INF" | "IMAGE-STREAM-INF" => {
                        master = true;
                        Kind::Playlist
                    }
                    "RENDITION-REPORT" => Kind::Playlist,
                    "KEY" | "SESSION-KEY" => Kind::Key,
                    _ => Kind::Media,
                };
                if values.to_ascii_uppercase().contains("URI") {
                    output.push_str(&line[..line.len() - values.len()]);
                    rewrite_attributes(values, &mut output, |uri| link(uri, kind))?;
                } else {
                    output.push_str(line);
                }
            } else if line.starts_with('#') || line.is_empty() {
                output.push_str(line);
            } else {
                let kind = if variant { Kind::Playlist } else { Kind::Media };
                output.push_str(&link(line, kind)?);
                variant = false;
            }
            output.push('\n');
            if output.len() > MAX_OUTPUT {
                return Err(Error::TooLarge);
            }
        }
        if variant {
            return Err(Error::Invalid);
        }
        // Publish atomically after validating *all* references. Bound live-window growth;
        // keep playlist links so an ongoing rendition reload survives window rotation.
        let mut active = self.targets.lock().unwrap_or_else(|p| p.into_inner());
        let active_bytes: usize = active.values().map(|t| t.url.as_str().len()).sum();
        if active.len() + targets.len() > MAX_LINKS * 2 || active_bytes + total > MAX_OUTPUT * 2 {
            active.retain(|_, target| target.kind == Kind::Playlist);
            if active.len() > MAX_LINKS
                || active.values().map(|t| t.url.as_str().len()).sum::<usize>() > MAX_OUTPUT
            {
                active.clear();
            }
        }
        active.extend(targets);
        Ok(Manifest {
            text: output,
            master,
        })
    }
}

/// Split on commas outside quoted values. Replacing a substring with a regex would
/// misinterpret both commas in signed URLs and optional attributes after the URI.
fn rewrite_attributes(
    values: &str,
    output: &mut String,
    mut link: impl FnMut(&str) -> Result<String, Error>,
) -> Result<(), Error> {
    let mut start = 0;
    let mut quoted = false;
    for (i, byte) in values.bytes().chain([b',']).enumerate() {
        if byte == b'"' {
            quoted = !quoted;
        } else if !quoted && byte == b',' {
            let attr = &values[start..i];
            let (name, value) = attr.split_once('=').ok_or(Error::Invalid)?;
            if name.trim().to_ascii_uppercase().ends_with("URI") {
                let uri = value
                    .trim()
                    .strip_prefix('"')
                    .and_then(|v| v.strip_suffix('"'))
                    .ok_or(Error::Invalid)?;
                output.push_str(name.trim());
                output.push_str("=\"");
                output.push_str(&link(uri)?);
                output.push('"');
            } else {
                if attr.to_ascii_uppercase().contains("URI=") {
                    return Err(Error::Invalid);
                }
                output.push_str(attr);
            }
            if i < values.len() {
                output.push(',');
            }
            if output.len() > MAX_OUTPUT {
                return Err(Error::TooLarge);
            }
            start = i + 1;
        }
    }
    if quoted {
        return Err(Error::Invalid);
    }
    Ok(())
}

/// Apply the same policy both when reading a manifest and before every HTTP hop.
/// A local origin explicitly registered by the host may reference its own port only.
pub fn allowed(root: &Url, target: &Url) -> bool {
    if !matches!(target.scheme(), "http" | "https")
        || (root.scheme() == "https" && target.scheme() != "https")
        || target.as_str().len() > MAX_URL
        || !target.username().is_empty()
        || target.password().is_some()
        || target.port() == Some(0)
    {
        return false;
    }
    match target.host() {
        Some(Host::Domain(host)) => {
            let name = host.strip_suffix('.').unwrap_or(host);
            name.len() <= 253
                && name.split('.').all(|label| {
                    !label.is_empty()
                        && label.len() <= 63
                        && label
                            .as_bytes()
                            .iter()
                            .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_'))
                })
                && name.contains('.')
                && ![
                    "localhost",
                    "local",
                    "internal",
                    "home.arpa",
                    "lan",
                    "localdomain",
                ]
                .iter()
                .any(|suffix| name == *suffix || name.ends_with(&format!(".{suffix}")))
        }
        Some(Host::Ipv4(ip)) => {
            (ip.is_loopback() && same_origin(root, target))
                || raven_net::is_public_media_ip(ip.into())
        }
        Some(Host::Ipv6(ip)) => {
            (ip.is_loopback() && same_origin(root, target))
                || raven_net::is_public_media_ip(ip.into())
        }
        None => false,
    }
}

/// Recognize an HLS manifest from either the requested path or its declared MIME type.
pub fn is_playlist(url: &str, content_type: Option<&str>) -> bool {
    url.split(['?', '#'])
        .next()
        .is_some_and(|s| s.to_ascii_lowercase().ends_with(".m3u8"))
        || content_type.is_some_and(|ct| ct.to_ascii_lowercase().contains("mpegurl"))
}

pub(crate) fn has_header(data: &[u8]) -> bool {
    data.strip_prefix(b"\xef\xbb\xbf")
        .unwrap_or(data)
        .starts_with(b"#EXTM3U")
}
