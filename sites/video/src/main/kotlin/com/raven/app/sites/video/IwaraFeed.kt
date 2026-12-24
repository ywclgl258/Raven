package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AccountFolders
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.numberedFeedPage
import com.raven.app.sites.video.IwaraPayloadParser.num
import com.raven.app.sites.video.IwaraSitePlugin.Companion.API_BASE
import com.raven.app.sites.video.IwaraSitePlugin.Companion.DESCRIPTOR
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal object IwaraFeed {
    private const val PAGE_LIMIT = 20
    private val accountEndpoints = mapOf(
        "subscriptions" to "subscriptions/videos", "subscriptions-images" to "subscriptions/images",
        "favorites" to "favorites/videos", "favorites-images" to "favorites/images",
    )
    private val gallerySections = setOf("images", "image-likes", "subscriptions-images", "favorites-images")
    private val sectionSorts = mapOf(
        "trending" to FeedSort.TRENDING,
        "popular" to FeedSort.POPULAR,
        "views" to FeedSort.VIEWS,
        "liked" to FeedSort.LIKES,
        "image-likes" to FeedSort.LIKES,
    )
    private val apiSorts = mapOf(
        FeedSort.TRENDING to "trending",
        FeedSort.POPULAR to "popularity",
        FeedSort.VIEWS to "views",
        FeedSort.LIKES to "likes",
        FeedSort.NEWEST to "date",
    )
    private val feedSortsByApi = apiSorts.entries.associate { (sort, value) -> value to sort }

    fun homeSections(kind: MediaKind) = when (kind) {
        MediaKind.VIDEO -> "latest" to "trending"
        MediaKind.PHOTO -> "images" to "image-likes"
        else -> throw SiteException.Unsupported("不支持该首页类型", siteId = SiteId.IWARA)
    }.let { (latest, ranked) ->
        DESCRIPTOR.sections.single { it.id == latest } to DESCRIPTOR.sections.single { it.id == ranked }
    }

    fun isGalleryRequest(request: FeedRequest): Boolean =
        request.mediaKind?.isGallery == true || request.section in gallerySections

    fun isAccountFeed(request: FeedRequest): Boolean = request.section in accountEndpoints

    fun supportedSorts(request: FeedRequest): List<FeedSort> {
        sectionSorts[request.section]?.let { return listOf(it) }
        if (isAccountFeed(request)) return listOf(FeedSort.NEWEST)
        val isSearch = request.scope == SearchScope.ALL && !request.query.isNullOrBlank()
        return DESCRIPTOR.feedSorts.filter { isSearch || it != FeedSort.RELEVANCE }
    }

    fun resolveFeedUrl(request: FeedRequest, apiBase: String = API_BASE): String {
        require(request.page > 0) { "页码必须大于零" }
        val page = request.page - 1
        val base = apiBase.trimEnd('/')
        accountEndpoints[request.section]?.let {
            return "$base/$it?page=$page&limit=$PAGE_LIMIT"
        }
        VideoFeedRoute.Iwara.url(request, base) {
            int(if (isGalleryRequest(request)) 1 else 0)
            int(PAGE_LIMIT)
        }?.let { return it }
        val query = request.query?.trim().orEmpty()
        val isSearch = request.scope == SearchScope.ALL && query.isNotEmpty()
        val mediaType = if (isGalleryRequest(request)) "images" else "videos"
        val endpoint = if (isSearch) "search" else mediaType
        val tags = buildList {
            if ((request.scope == SearchScope.TAG || request.scope == SearchScope.CHARACTER) && query.isNotEmpty()) {
                add(query)
            }
            request.advancedFilters.includeTags.map { it.trim() }.filter { it.isNotEmpty() }.forEach(::add)
        }.distinct()
        val params = buildList {
            add("page" to page.toString())
            add("limit" to PAGE_LIMIT.toString())
            if (isSearch) {
                add("type" to mediaType)
                add("query" to query)
            }
            if (tags.isNotEmpty()) add("tags" to tags.joinToString(","))
            if (request.scope == SearchScope.AUTHOR && query.isNotEmpty()) add("user" to query)
            resolveDateParam(request.advancedFilters)?.let { add("date" to it) }
            resolveSort(request, isSearch)?.let { add("sort" to it) }
        }
        val queryString = params.joinToString("&") { (key, value) ->
            "${HtmlUrlCleaner.encodeQueryParam(key)}=${HtmlUrlCleaner.encodeQueryParam(value)}"
        }
        return "$base/$endpoint?$queryString"
    }

    fun publicPage(text: String, request: FeedRequest, gallery: Boolean, cached: Boolean): FeedPage? {
        if (isAccountFeed(request) || request.section == AccountFolders.SECTION) return null
        return RustParsers.parseText(if (gallery) 178 else 177, text) {
            if (!gallery && !hasRemaining()) return@parseText NativeVideoResult.invalid(177)
            val current = int().takeUnless { it == -1 } ?: request.page
            val pages = int()
            val count = int()
            val items = buildList {
                while (hasRemaining()) add(IwaraPayloadParser.publicItem(this@parseText, gallery))
            }
            val page = numberedFeedPage(items, current, pages, request.query?.takeIf { it.isNotBlank() }, cached)
            NativeVideoResult(page.copy(totalCount = count))
        }?.value
    }

    fun parseVideoFeed(data: JsonElement, request: FeedRequest, fromCache: Boolean): FeedPage =
        parseFeed(data, request, fromCache, "Iwara 列表响应格式已变化", IwaraPayloadParser::parseVideoItem)

    fun parseImageFeed(data: JsonElement, request: FeedRequest, fromCache: Boolean): FeedPage =
        parseFeed(data, request, fromCache, "Iwara 图库列表响应格式已变化", IwaraPayloadParser::parseImageItem)

    private inline fun parseFeed(
        data: JsonElement,
        request: FeedRequest,
        fromCache: Boolean,
        invalidResponse: String,
        parseItem: (JsonObject) -> MediaItem?,
    ): FeedPage {
        val root = data as? JsonObject ?: throw SiteException.ParseError(invalidResponse, siteId = SiteId.IWARA)
        val results = root["results"] as? JsonArray ?: throw SiteException.ParseError(invalidResponse, siteId = SiteId.IWARA)
        val current = root.num("page", (request.page - 1).toLong()).toInt() + 1
        val limit = root.num("limit", PAGE_LIMIT.toLong()).coerceAtLeast(1L)
        val count = root.num("count", 0L).coerceAtLeast(0L)
        val totalPages = ((count + limit - 1L) / limit).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val nestedKey = if (isGalleryRequest(request)) "image" else "video"
        val items = results.mapNotNull {
            val row = it as? JsonObject ?: return@mapNotNull null
            parseItem(row[nestedKey] as? JsonObject ?: row)
        }.distinctBy { it.id }
        if ((isAccountFeed(request) || request.section == AccountFolders.SECTION) && (current != request.page || (items.isEmpty() && results.isNotEmpty()))) {
            throw SiteException.ParseError(invalidResponse, siteId = SiteId.IWARA)
        }
        return numberedFeedPage(
            items = items,
            page = current,
            lastPage = totalPages,
            title = request.query?.takeIf { it.isNotBlank() },
            fromCache = fromCache,
        ).copy(totalCount = count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    }

    fun parseApiSort(raw: String?): FeedSort = feedSortsByApi[raw?.lowercase()] ?: FeedSort.DEFAULT

    private fun resolveDateParam(filters: AdvancedSearchFilters): String? {
        val year = filters.year?.takeIf { it in 1900..2200 } ?: return null
        val month = filters.month?.takeIf { it in 1..12 }
        return if (month != null) "%04d-%02d".format(Locale.ROOT, year, month) else year.toString()
    }

    private fun resolveSort(request: FeedRequest, isSearch: Boolean): String? {
        val sort = sectionSorts[request.section] ?: request.sort
        if (isSearch && (sort == FeedSort.RELEVANCE || sort == FeedSort.DEFAULT)) return null
        return apiSorts[if (sort == FeedSort.RATING) FeedSort.LIKES else sort] ?: apiSorts.getValue(FeedSort.NEWEST)
    }
}
