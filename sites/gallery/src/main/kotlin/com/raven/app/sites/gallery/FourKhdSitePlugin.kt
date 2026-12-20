package com.raven.app.sites.gallery

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.flow.last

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
    override val feedSource: FeedSource = object : FeedSource by engine {
        override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()

        override fun homeUpdates(
            language: ComicLanguage,
            mediaKind: com.raven.app.core.model.MediaKind?,
        ): kotlinx.coroutines.flow.Flow<HomeFeed> {
            val request = FeedRequest(descriptor.id, section = "popular", sort = FeedSort.POPULAR, language = language)
            return com.raven.app.core.sitespi.progressiveHomeFeed(
                concurrent = false,
                loadPrimary = { engine.loadHome(language) },
                loadSecondary = {
                    suspendRunCatching { engine.loadFeed(request) }
                        .onFailure { RavenLog.w(PHOTO_ENGINE_LOG_TAG, "4KHD 热门写真暂不可用 (${it.javaClass.simpleName})") }
                        .getOrNull()
                        ?.takeIf { it.items.isNotEmpty() }
                },
                assemble = { home, popular ->
                    if (popular == null) home
                    else home.copy(sections = listOf(FeedSection("popular", "热门写真", items = popular.items, seeAllRequest = request)) + home.sections)
                },
            )
        }
    }
    override suspend fun workFeatures() = photoEditFeatures
    override val gallerySource: GallerySource = engine
    override val searchSource: SearchSource = engine
    override val linkResolver: LinkResolver = engine

}
