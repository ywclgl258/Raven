package com.raven.app.sites.gallery

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.MediaTransportHook
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource

/**
 * Cosplaytele (`https://cosplaytele.com`) DUAL-MEDIA photo & embedded video plugin built
 * declaratively on [WordPressPhotoEngine].
 *
 * Key protocol invariants:
 * - Strict `#gallery-1` image isolation prevents trailing `.crp_related` recommendation thumbnails
 *   from leaking into the active photo set, while `.crp_related` populates `related` cleanly.
 * - Listing feeds prefer `<main>` when present so Flatsome header/footer slider widgets do not
 *   pollute category feeds.
 * - Articles may embed `https://cossora.stream/embed/<uuid>` HLS videos encrypted with AES-256-CBC
 *   ([CossoraAesProtocol]). Embedded videos stay strictly separate from gallery pages: they are
 *   surfaced via `GalleryDetail.embeddedVideos` AND playable via this plugin's [VideoSource].
 *
 * Configuration lives in `CosplayteleConfig.kt`, parser helpers in `CosplayteleParsers.kt`, and
 * embedded-video resolution in `CosplayteleVideoApi.kt`.
 */
class CosplayteleSitePlugin(
    internal val httpClient: HttpClientAdapter,
) : SitePlugin {

    internal val engine: WordPressPhotoEngine = WordPressPhotoEngine(
        config = buildCosplayteleConfig(),
        httpClient = httpClient,
    )

    override val descriptor: SiteDescriptor = engine.descriptor
    override val directorySource: DirectorySource = PhotoArchiveDirectory(httpClient, descriptor)
    override val feedSource: FeedSource = engine
    override suspend fun workFeatures() = mixedAlbumFeatures
    override val gallerySource: GallerySource = engine
    override val searchSource: SearchSource = engine

    override val videoSource: VideoSource = object : VideoSource {
        override suspend fun loadVideoDetail(url: String): VideoDetail =
            this@CosplayteleSitePlugin.resolveEmbeddedVideo(url)
    }

    override val linkResolver: LinkResolver = CosplayteleLinkResolver(engine)

    override val mediaTransportHook: MediaTransportHook = object : MediaTransportHook {
        override fun extraMediaHeaders(url: String): Map<String, String> {
            val host = UrlSanitizer.extractHost(url) ?: return emptyMap()
            return if (UrlSanitizer.hostMatchesDomain(host, "cossora.stream")) {
                mapOf("Referer" to "https://cossora.stream/")
            } else {
                emptyMap()
            }
        }
    }

    companion object {
        val DESCRIPTOR: SiteDescriptor get() = COSPLAYTELE_DESCRIPTOR
    }
}
