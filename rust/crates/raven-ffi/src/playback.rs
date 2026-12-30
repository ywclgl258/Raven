//! Prepare a single playback request while the complete guest response stays in Rust.
use crate::{
    library::{allowed_resource, secure_work_page, work_link},
    models::wit_media_kind_label,
    CoreFfiError, FfiAudioOffer, RavenCoreEngine,
};
use raven_download::sha256_hex;
use raven_media_proxy::{allowed_media_target, is_hls_playlist};
use raven_navigation::stream::{select, Quality};
use raven_plugin_host::{
    raven::plugin::types::{KvPair, VideoStream},
    SiteDescriptor, VideoDetail, WitMediaKind,
};
use std::{collections::HashMap, sync::Arc};
use url::{Host, Url};

#[derive(uniffi::Record)]
pub struct FfiPlaybackSubtitle {
    pub id: String,
    pub label: String,
    pub language: String,
    pub mime_type: String,
    pub url: String,
}

#[derive(uniffi::Record)]
pub struct FfiPlaybackRequest {
    pub stream_id: String,
    pub site_id: String,
    pub title: String,
    pub stream_url: String,
    pub headers: HashMap<String, String>,
    pub is_hls: bool,
    pub incognito: bool,
    pub subtitles: Vec<FfiPlaybackSubtitle>,
    pub audio_offer: Option<Arc<FfiAudioOffer>>,
}

fn unavailable() -> CoreFfiError {
    CoreFfiError::InvalidInput {
        detail: "作品没有可用的播放地址".into(),
    }
}

fn media_url(site: &SiteDescriptor, raw: &str, video: bool) -> Option<Url> {
    let url = work_link(raw).ok()?;
    if url.scheme() != "https" || url.port().is_some() || !raw.starts_with("https://") {
        return None;
    }
    // Video guests can return a signed link on a rotating CDN outside the
    // site's HTTP permission list. Never turn that CDN into a trusted origin.
    if !matches!(url.host(), Some(Host::Domain(_)))
        || !allowed_media_target(&url, &url)
        || (!video && !allowed_resource(site, &url, true))
    {
        return None;
    }
    Some(url)
}

/// Preserve public navigation context only. A guest's request headers must not
/// transfer cookies, credentials or a private page query to another origin.
fn media_headers(site: &SiteDescriptor, fields: &[KvPair]) -> Option<HashMap<String, String>> {
    let mut headers = HashMap::new();
    for pair in fields {
        let name = if pair.key.eq_ignore_ascii_case("referer") {
            "Referer"
        } else if pair.key.eq_ignore_ascii_case("origin") {
            "Origin"
        } else {
            return None;
        };
        if headers.contains_key(name) || pair.value.contains(',') {
            return None;
        }
        let mut source = work_link(&pair.value).ok()?;
        source.set_query(None);
        source.set_fragment(None);
        if !allowed_resource(site, &source, false) {
            return None;
        }
        let mut value = source.origin().ascii_serialization();
        if name == "Referer" {
            value.push('/');
        }
        headers.insert(name.to_owned(), value);
    }
    Some(headers)
}

fn playable(
    site: &SiteDescriptor,
    stream: VideoStream,
    video: bool,
) -> Option<(VideoStream, HashMap<String, String>)> {
    media_url(site, &stream.url, video)?;
    let headers = media_headers(site, &stream.headers)?;
    Some((stream, headers))
}

// A series card can resolve to a specific line and episode from its own directory.
fn active_episode(series: &str, detail: &VideoDetail) -> bool {
    let item = &detail.item;
    let Some((line, number)) = item
        .id
        .strip_prefix(series)
        .and_then(|tail| tail.strip_prefix(':'))
        .and_then(|tail| tail.split_once(':'))
    else {
        return false;
    };
    matches!(item.kind, WitMediaKind::Video)
        && !line.trim().is_empty()
        && number.parse::<u32>().is_ok_and(|n| n > 0)
        && detail.related.iter().any(|entry| {
            entry.site_id == item.site_id
                && entry.id == item.id
                && entry.url == item.url
                && matches!(entry.kind, WitMediaKind::Video)
                && entry
                    .extra
                    .iter()
                    .any(|kv| kv.key == "episode" && !kv.value.trim().is_empty())
        })
}

#[uniffi::export(async_runtime = "tokio")]
impl RavenCoreEngine {
    pub async fn resolve_playback(
        &self,
        site_id: String,
        media_id: String,
        title: String,
        kind: String,
        url: String,
    ) -> Result<FfiPlaybackRequest, CoreFfiError> {
        if !matches!(kind.as_str(), "VIDEO" | "AUDIO") {
            return Err(unavailable());
        }
        let url = secure_work_page(url)?;
        self.require_live_work(&site_id, &media_id, &kind, &url)?;
        let detail = self.video_detail(site_id.clone(), url.clone()).await?;
        self.require_live_work(&site_id, &media_id, &kind, &url)?;
        if detail.item.site_id != site_id || wit_media_kind_label(detail.item.kind) != kind {
            return Err(unavailable());
        }
        if detail.item.id != media_id {
            if !active_episode(&media_id, &detail) {
                return Err(unavailable());
            }
            self.require_live_work(&site_id, &detail.item.id, &kind, &detail.item.url)?;
        }
        let site = self.plugin_host.descriptor(&site_id)?;
        self.playback_request(&site, detail, title)
    }
}

impl RavenCoreEngine {
    fn playback_request(
        &self,
        site: &SiteDescriptor,
        mut detail: VideoDetail,
        fallback_title: String,
    ) -> Result<FfiPlaybackRequest, CoreFfiError> {
        let video = matches!(detail.item.kind, WitMediaKind::Video);
        let streams = std::mem::take(&mut detail.streams);
        let (stream, headers) = select(
            streams.into_iter().filter_map(|s| playable(site, s, video)),
            |(stream, _)| stream.quality_height.unwrap_or_default(),
            Quality::Highest,
        )
        .ok_or_else(unavailable)?;
        let audio_offer = self.audio_offer(&site.id, &detail);
        let subtitles = detail
            .subtitles
            .into_iter()
            .enumerate()
            .filter_map(|(index, track)| {
                let url = media_url(site, &track.url, video)?;
                let extension = url
                    .path()
                    .rsplit('.')
                    .next()
                    .unwrap_or_default()
                    .to_ascii_lowercase();
                let mime_type = match track.mime_type.as_deref() {
                    Some("text/vtt") => "text/vtt",
                    Some("text/x-ssa" | "text/x-ass") => "text/x-ssa",
                    Some("application/x-subrip") => "application/x-subrip",
                    _ if extension == "vtt" => "text/vtt",
                    _ if matches!(extension.as_str(), "ssa" | "ass") => "text/x-ssa",
                    _ => "application/x-subrip",
                };
                Some(FfiPlaybackSubtitle {
                    id: format!("sub-{index}"),
                    label: track.label,
                    language: track.language,
                    mime_type: mime_type.into(),
                    url: track.url,
                })
            })
            .collect();
        let title = if detail.item.title.trim().is_empty() {
            fallback_title
        } else {
            detail.item.title
        };
        let key = sha256_hex(&format!("{}\0{}\0{}", site.id, detail.item.id, stream.url));
        Ok(FfiPlaybackRequest {
            stream_id: format!("play-{key}"),
            site_id: site.id.clone(),
            title,
            is_hls: stream.is_hls || is_hls_playlist(&stream.url, stream.mime_type.as_deref()),
            stream_url: stream.url,
            headers,
            incognito: self.db.is_incognito(&site.id)?,
            subtitles,
            audio_offer,
        })
    }
}

#[cfg(test)]
mod tests;
