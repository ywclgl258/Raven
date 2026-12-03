package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.sites.video.IwaraPayloadParser.num
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal object IwaraFeed {
    const val PAGE_LIMIT: Int = 20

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
        val current = (root.num("page", (request.page - 1).toLong()).toInt() + 1).coerceAtLeast(1)
        val limit = root.num("limit", PAGE_LIMIT.toLong()).coerceAtLeast(1L)
        val count = root.num("count", 0L).coerceAtLeast(0L)
        val totalPages = ((count + limit - 1L) / limit).coerceAtMost(Int.MAX_VALUE.toLong()).toInt().coerceAtLeast(current)
        val items = results.mapNotNull { (it as? JsonObject)?.let(parseItem) }.distinctBy { it.id }
        val hasMore = current < totalPages
        return FeedPage(
            items = items,
            nextPage = if (hasMore) current + 1 else null,
            hasMore = hasMore,
            totalCount = count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            totalPages = totalPages,
            title = request.query?.takeIf { it.isNotBlank() },
            fromCache = fromCache,
        )
    }

    fun resolveDateParam(filters: AdvancedSearchFilters): String? {
        val year = filters.year?.takeIf { it in 1900..2200 } ?: return null
        val month = filters.month?.takeIf { it in 1..12 }
        return if (month != null) "%04d-%02d".format(Locale.ROOT, year, month) else year.toString()
    }

    fun resolveSort(request: FeedRequest, isSearch: Boolean): String? = when {
        request.section == "popular" -> "popularity"
        request.section == "liked" || request.section == "image-likes" -> "likes"
        request.section == "trending" -> "trending"
        request.section == "views" -> "views"
        isSearch && (request.sort == FeedSort.RELEVANCE || request.sort == FeedSort.DEFAULT) -> null
        else -> when (request.sort) {
            FeedSort.TRENDING -> "trending"
            FeedSort.POPULAR -> "popularity"
            FeedSort.VIEWS -> "views"
            FeedSort.LIKES, FeedSort.RATING -> "likes"
            else -> "date"
        }
    }
}
