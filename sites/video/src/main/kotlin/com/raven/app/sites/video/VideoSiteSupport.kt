package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.DiscussionLayout
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.readOnlyDiscussion
import java.net.URI

/**
 * Facade over the video-site HTTP, parsing, and filtering helpers. The implementation lives in
 * [VideoSiteResponse], [VideoSiteHttp], [VideoSiteParsing], and [VideoSiteFilters]; this object keeps
 * the stable call surface used across the site plugins and tests.
 */
internal object VideoSiteSupport {
    val embeddedDiscussion = readOnlyDiscussion(layout = WorkLayout(discussion = DiscussionLayout(previewCount = 2)))

    fun isChallengeHtml(body: String): Boolean = VideoSiteResponse.isChallengeHtml(body)

    fun isChallengeResponse(response: SiteHttpResponse, bodyText: String = response.bodyText()): Boolean =
        VideoSiteResponse.isChallengeResponse(response, bodyText)

    fun isRateLimitHtml(body: String): Boolean = VideoSiteResponse.isRateLimitHtml(body)

    fun ensureSuccess(
        response: SiteHttpResponse,
        siteId: SiteId,
        checkChallenge: Boolean = true,
        recognizesPage: ((String) -> Boolean)? = null,
    ): String = VideoSiteResponse.ensureSuccess(response, siteId, checkChallenge, recognizesPage)

    fun toSiteException(
        response: SiteHttpResponse,
        siteId: SiteId,
        bodyText: String = response.bodyText(),
    ): SiteException = VideoSiteResponse.toSiteException(response, siteId, bodyText)

    suspend fun fetchHtml(
        http: HttpClientAdapter,
        siteId: SiteId,
        url: String,
        headers: Map<String, String> = emptyMap(),
        allowCache: Boolean = true,
        rateLimitBackoffMs: Long = 1_000L,
        recognizesPage: ((String) -> Boolean)? = null,
        allowCookies: Boolean = true,
        authEpoch: Long? = null,
    ): Pair<SiteHttpResponse, String> = VideoSiteHttp.fetchHtml(
        http, siteId, url, headers, allowCache, rateLimitBackoffMs, recognizesPage, allowCookies, authEpoch,
    ).asText()

    suspend fun fetchHtmlWithMirror(
        http: HttpClientAdapter,
        router: HostRouter,
        siteId: SiteId,
        url: String,
        headers: Map<String, String> = emptyMap(),
        allowCache: Boolean = true,
        rateLimitBackoffMs: Long = 1_000L,
        recognizesPage: ((String) -> Boolean)? = null,
    ): Pair<SiteHttpResponse, String> = VideoSiteHttp.fetchHtmlWithMirror(
        http, router, siteId, url, headers, allowCache, rateLimitBackoffMs, recognizesPage,
    ).asText()

    suspend fun fetchApiText(
        http: HttpClientAdapter,
        siteId: SiteId,
        url: String,
        headers: Map<String, String> = emptyMap(),
        allowCache: Boolean = true,
        authEpoch: Long? = null,
        rateLimitBackoffMs: Long = 1_000L,
    ): Pair<SiteHttpResponse, String> = VideoSiteHttp.fetchApiText(
        http, siteId, url, headers, allowCache, authEpoch, rateLimitBackoffMs,
    )

    fun extractSetCookies(response: SiteHttpResponse): Map<String, String> =
        VideoSiteHttp.extractSetCookies(response)

    fun resolveAbsolute(baseUrl: String, raw: String?): String =
        VideoSiteParsing.resolveAbsolute(baseUrl, raw)

    fun parseQueryParams(uri: URI): Map<String, List<String>> = VideoSiteParsing.parseQueryParams(uri)

    fun queryParam(uri: URI, name: String): String? = VideoSiteParsing.queryParam(uri, name)

    fun pathSegments(uri: URI): List<String> = VideoSiteParsing.pathSegments(uri)

    fun parseDurationSeconds(raw: String?): Int? = VideoSiteParsing.parseDurationSeconds(raw)

    fun parseCount(raw: String?): Long? = VideoSiteParsing.parseCount(raw)

    fun parseRatingStars(raw: String?): Float? = VideoSiteParsing.parseRatingStars(raw)

    fun parseStreamHeightFromFilename(rawFilename: String): Int =
        VideoSiteParsing.parseStreamHeightFromFilename(rawFilename)

    fun parseStreamHeight(label: String): Int = VideoSiteParsing.parseStreamHeight(label)

    fun validateFilters(filters: AdvancedSearchFilters, siteId: SiteId) =
        VideoSiteFilters.validateFilters(filters, siteId)

    fun applyLocalFilters(
        items: List<MediaItem>,
        filters: AdvancedSearchFilters,
        filterDuration: Boolean = true,
        filterRating: Boolean = true,
        filterDateRange: Boolean = true,
    ): List<MediaItem> = VideoSiteFilters.applyLocalFilters(
        items, filters, filterDuration, filterRating, filterDateRange,
    )

    fun extractDateLabel(raw: String?): String? = VideoSiteParsing.extractDateLabel(raw)

    fun buildHomeFeed(
        siteId: SiteId,
        primaryTitle: String,
        primaryPage: FeedPage,
        primarySeeAll: FeedRequest,
        rankedTitle: String? = null,
        rankedPage: FeedPage? = null,
        rankedSeeAll: FeedRequest? = null,
    ): HomeFeed = VideoSiteFilters.buildHomeFeed(
        siteId, primaryTitle, primaryPage, primarySeeAll, rankedTitle, rankedPage, rankedSeeAll,
    )

    fun hostOrigin(url: String, fallbackBase: String): String =
        VideoSiteFilters.hostOrigin(url, fallbackBase)
}
