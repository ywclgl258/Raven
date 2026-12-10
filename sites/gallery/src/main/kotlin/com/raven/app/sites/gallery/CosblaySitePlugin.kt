package com.raven.app.sites.gallery

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.SitePlugin

/**
 * CosBlay (`https://cosblay.com`) GeneratePress photo archive.
 *
 * Posts use `/<id>.html` with append-only content pages `/<id>.html/<page>` and a
 * `.post-page-numbers` pager inside `.entry-content`; images are served from the
 * `c1.cosblay.com` CDN. WordPress search is blocked by the origin, so only feed,
 * category archives, and link resolution are exposed.
 */
class CosblaySitePlugin(httpClient: HttpClientAdapter) : SitePlugin {
    internal val engine = WordPressPhotoEngine(buildCosblayConfig(), httpClient)

    override val descriptor: SiteDescriptor = engine.descriptor
    override val feedSource: FeedSource = engine
    override val gallerySource: GallerySource = engine
    override val linkResolver: LinkResolver = engine

}
