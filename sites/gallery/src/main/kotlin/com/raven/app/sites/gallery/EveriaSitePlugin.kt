package com.raven.app.sites.gallery

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin

/**
 * Everia (`https://everia.club`) photo-set archive plugin built declaratively on [WordPressPhotoEngine].
 *
 * Key protocol invariants:
 * - Dated WordPress post paths `/YYYY/MM/DD/<slug>[/<page>]/` with multi-page `div.page-links`.
 * - Homepage and regional gallery pages (`/<region>-gallery/`) render `div.rt-holder` cards,
 *   while WordPress search (`/?s=...`), `/tag/...`, and `/category/...` render OceanWP
 *   `article.blog-entry` / `article.post` cards; both layouts are supported seamlessly.
 * - External image CDNs rotate per post (`fujibox.top`, `karubox.top`, `airibox.top`, etc.), so BOTH
 *   `SiteNetworkProfile.mediaDomains` and `allowedUrlSubstrings` stay intentionally empty;
 *   scoping images to `figure img` excludes site logos and author avatars cleanly.
 */
class EveriaSitePlugin(
    httpClient: HttpClientAdapter,
) : SitePlugin {

    internal val engine: WordPressPhotoEngine = WordPressPhotoEngine(
        config = buildEveriaConfig(),
        httpClient = httpClient,
    )

    override val requiresHostAdapter = true
    override val descriptor: SiteDescriptor = engine.descriptor
    override val feedSource: FeedSource = engine
    override suspend fun workFeatures() = photoEditFeatures
    override val gallerySource: GallerySource = engine
    override val searchSource: SearchSource = engine
    override val linkResolver: LinkResolver = engine

}
