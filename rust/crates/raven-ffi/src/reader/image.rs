use super::{invalid, CoreFfiError, FfiReadingTarget, RavenCoreEngine};
use crate::map_plugin_error;
use raven_media_utils::{
    unscramble_image, validate_image_bytes, OutputImageFormat, MAX_VALIDATED_IMAGE_BYTES,
};
use raven_net::{ClientProfile, SitePacingPolicy, DEFAULT_MAX_REDIRECTS};
use raven_plugin_host::{is_host_allowed, SiteDescriptor};
use std::{path::Path, sync::Arc, time::Duration};
use url::Url;

fn allowed(site: &SiteDescriptor, url: &Url) -> Result<(), CoreFfiError> {
    if url.scheme() != "https"
        || !url.username().is_empty()
        || url.password().is_some()
        || !is_host_allowed(url.as_str(), &site.allowed_hosts, &site.media_hosts)
    {
        return Err(invalid("正文图片地址不在站点许可范围内"));
    }
    Ok(())
}

fn failed() -> CoreFfiError {
    invalid("正文图片加载失败，请重试")
}

pub(crate) struct ResolvedPage {
    pub url: Url,
    referer: Option<String>,
    unscramble: Option<(i64, String)>,
}

impl RavenCoreEngine {
    fn check_image_access(&self, target: &FfiReadingTarget) -> Result<(), CoreFfiError> {
        self.require_browse_site(&target.site_id)?;
        self.check_reader(&target.site_id, &target.work_id, target.chapter_id())
    }

    pub(crate) async fn resolve_page(
        &self,
        site: &SiteDescriptor,
        page_url: String,
        prefer_original: bool,
        force_reload: bool,
    ) -> Result<ResolvedPage, CoreFfiError> {
        let page = Url::parse(&page_url).map_err(|_| failed())?;
        allowed(site, &page)?;
        let host = Arc::clone(&self.plugin_host);
        let id = site.id.clone();
        let info = tokio::task::spawn_blocking(move || {
            host.call_load_gallery_page(&id, &page_url, prefer_original, force_reload)
        })
        .await
        .map_err(|_| failed())??
        .map_err(map_plugin_error)?;
        let url = Url::parse(&info.image_url).map_err(|_| failed())?;
        allowed(site, &url)?;
        // The guest chooses the image. Only its public referrer origin may go to a CDN.
        let referer = info
            .headers
            .iter()
            .find(|h| h.key.eq_ignore_ascii_case("referer"))
            .and_then(|h| Url::parse(&h.value).ok())
            .filter(|r| allowed(site, r).is_ok())
            .map(|r| format!("{}/", r.origin().ascii_serialization()));
        let unscramble = if site.capabilities.image_unscramble {
            let chapter = page
                .path_segments()
                .and_then(|s| s.filter(|s| !s.is_empty()).next_back())
                .and_then(|s| s.parse::<i64>().ok())
                .ok_or_else(failed)?;
            let stem = Path::new(url.path())
                .file_stem()
                .and_then(|s| s.to_str())
                .ok_or_else(failed)?;
            Some((chapter, stem.to_string()))
        } else {
            None
        };
        Ok(ResolvedPage {
            url,
            referer,
            unscramble,
        })
    }

    async fn download_page(
        &self,
        target: &FfiReadingTarget,
        site: &SiteDescriptor,
        resolved: ResolvedPage,
    ) -> Result<Vec<u8>, CoreFfiError> {
        let client = self.http_pool.no_redirect_client(ClientProfile::Image);
        let mut url = resolved.url;
        let policy = SitePacingPolicy {
            min_interval: Duration::from_millis(site.pacing.image_interval_ms.min(60_000)),
            burst: site.pacing.burst.max(1),
            ..Default::default()
        };
        for hop in 0..=DEFAULT_MAX_REDIRECTS {
            if target.kind == "NOVEL" && !crate::library::allowed_resource(site, &url, true) {
                return Err(failed());
            }
            allowed(site, &url)?;
            let host = url.host_str().ok_or_else(failed)?;
            self.host_pacer.acquire(host, &policy).await;
            self.check_image_access(target)?;
            let mut request = client.get(url.clone());
            if let Some(r) = &resolved.referer {
                request = request.header("Referer", r);
            }
            let mut response = request.send().await.map_err(|_| failed())?;
            if response.status().is_redirection() && hop < DEFAULT_MAX_REDIRECTS {
                let location = response
                    .headers()
                    .get("location")
                    .and_then(|v| v.to_str().ok())
                    .ok_or_else(failed)?;
                url = url.join(location).map_err(|_| failed())?;
                continue;
            }
            if response.status().as_u16() == 429 {
                let after = response
                    .headers()
                    .get("retry-after")
                    .and_then(|v| v.to_str().ok());
                self.host_pacer
                    .record_rate_limit(host, after, &policy)
                    .await;
            }
            if !response.status().is_success() {
                return Err(failed());
            }
            if response
                .content_length()
                .is_some_and(|length| length > MAX_VALIDATED_IMAGE_BYTES)
            {
                return Err(invalid("正文图片过大"));
            }
            let mut bytes = Vec::new();
            while let Some(chunk) = response.chunk().await.map_err(|_| failed())? {
                if bytes.len().saturating_add(chunk.len()) > MAX_VALIDATED_IMAGE_BYTES as usize {
                    return Err(invalid("正文图片过大"));
                }
                bytes.extend_from_slice(&chunk);
            }
            validate_image_bytes(&bytes)?;
            if let Some((id, stem)) = resolved.unscramble {
                return tokio::task::spawn_blocking(move || {
                    unscramble_image(&bytes, id, &stem, OutputImageFormat::Png)
                })
                .await
                .map_err(|_| failed())?
                .map_err(Into::into);
            }
            return Ok(bytes);
        }
        Err(failed())
    }
}

#[uniffi::export(async_runtime = "tokio")]
impl RavenCoreEngine {
    pub async fn load_reader_image(
        &self,
        target: FfiReadingTarget,
        page_url: String,
        prefer_original: bool,
        force_reload: bool,
    ) -> Result<Vec<u8>, CoreFfiError> {
        target.validate()?;
        if target.kind == "NOVEL" && target.public_work_url.is_none() {
            return self.offline_illustration(&target, &page_url);
        }
        self.check_image_access(&target)?;
        let site = self.plugin_host.descriptor(&target.site_id)?;
        let page = if target.kind == "NOVEL" {
            let url = Url::parse(&page_url).map_err(|_| failed())?;
            if !site.capabilities.novel || !crate::library::allowed_resource(&site, &url, true) {
                return Err(failed());
            }
            let referer = target
                .public_work_url
                .as_ref()
                .and_then(|raw| Url::parse(raw).ok())
                .filter(|url| crate::library::allowed_resource(&site, url, false))
                .map(|url| format!("{}/", url.origin().ascii_serialization()));
            ResolvedPage {
                url,
                referer,
                unscramble: None,
            }
        } else {
            self.resolve_page(&site, page_url, prefer_original, force_reload)
                .await?
        };
        self.check_image_access(&target)?;
        let bytes = self.download_page(&target, &site, page).await?;
        self.check_image_access(&target)?;
        Ok(bytes)
    }
}
