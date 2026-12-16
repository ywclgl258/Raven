package com.raven.app.sites.gallery

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin

/**
 * GalleryEpic (`https://galleryepic.com`) Next.js cosplay archive plugin built declaratively
 * on [WordPressPhotoEngine].
 *
 * Key protocol invariants:
 * - Directory-style search (`SearchSource.isDirectorySearch == true`) & [DirectorySource]:
 *   exposes `cosers` (`/en/cosers/<page>[?coserName=<q>]`), `parodies` (`/en/parodies`),
 *   `characters` (`/en/characters/<page>`), and per-series characters (`/en/parody/<id>`).
 * - Full image list is extracted from Next.js RSC Flight payload UUID arrays (`"images":[...]`)
 *   mapped to `https://static.galleryepic.xyz/image/<uuid>` rather than truncated 12-preview HTML.
 * - Coser and character paginators strictly filter pager links to their active path prefix.
 * - Metadata (`Cosplayer`, `Character`, `Series`, `Contents`) is extracted from `<dl><dt>/<dd>`,
 *   and related cosplays on detail pages are extracted into `GalleryDetail.related`.
 *
 * Configuration lives in `GalleryEpicConfig.kt`, parsers in `GalleryEpicFeedParsers.kt`,
 * `GalleryEpicDirectory.kt`, and `GalleryEpicMetadata.kt`.
 */
class GalleryEpicSitePlugin(
    httpClient: HttpClientAdapter,
) : SitePlugin {

    internal val engine: WordPressPhotoEngine = WordPressPhotoEngine(
        config = buildGalleryEpicConfig(),
        httpClient = httpClient,
    )

    override val descriptor: SiteDescriptor = engine.descriptor
    override val feedSource: FeedSource = engine
    override suspend fun workFeatures() = slideshowFeatures
    override val gallerySource: GallerySource = engine
    override val searchSource: SearchSource = engine
    override val directorySource: DirectorySource = object : DirectorySource by requireNotNull(engine.optionalDirectorySource) {
        override fun loadedOnly(section: String): Boolean =
            buildDirectoryUrl(descriptor.baseUrl, section, page = 2, query = null) == null
    }
    override val linkResolver: LinkResolver = engine

    companion object {
        val DESCRIPTOR: SiteDescriptor get() = GALLERY_EPIC_DESCRIPTOR
    }
}
