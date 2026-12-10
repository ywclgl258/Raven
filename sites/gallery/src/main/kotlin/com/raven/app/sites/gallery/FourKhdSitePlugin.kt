package com.raven.app.sites.gallery

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin

/**
 * 4KHD (`https://www.4khd.com`) photo-set archive plugin built declaratively on [WordPressPhotoEngine].
 *
 * Key protocol invariants:
 * - Post path `/content/<yearBucket>/<slug>.html[/<page>]`: stable post ID is `<slug>` (never `<yearBucket>`).
 * - Listings/categories paginate via `?query-3-page=N`; search uses `/search/<q>/page/N`.
 * - Content pages flatten via stateless `#flatIndex-contentPage-offset` addressing.
 * - Images are filtered to `pic.4khd.com` / `/4KHD-beautifulGirls` (Jetpack CDN `i0.wp.com/pic.4khd.com/...`).
 * - Passive Cloudflare JS detection script does not trigger challenge false-positives.
 */
class FourKhdSitePlugin(
    httpClient: HttpClientAdapter,
) : SitePlugin {

    internal val engine: WordPressPhotoEngine = WordPressPhotoEngine(
        config = buildFourKhdConfig(),
        httpClient = httpClient,
    )

    override val descriptor: SiteDescriptor = engine.descriptor
    override val feedSource: FeedSource = engine
    override val gallerySource: GallerySource = engine
    override val searchSource: SearchSource = engine
    override val linkResolver: LinkResolver = engine

}
