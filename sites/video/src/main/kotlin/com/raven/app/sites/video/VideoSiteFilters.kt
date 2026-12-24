package com.raven.app.sites.video

import com.raven.app.core.common.MediaDateParser
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId

internal object VideoSiteFilters {
    fun validateFilters(filters: AdvancedSearchFilters, siteId: SiteId) {
        val year = filters.year
        if (year != null && year !in 1900..2200) {
            throw SiteException.Unsupported("年份应为 1900–2200", siteId = siteId)
        }
        val month = filters.month
        if (month != null && month !in 1..12) {
            throw SiteException.Unsupported("月份应为 1–12", siteId = siteId)
        }
        val minDur = filters.minDurationMinutes ?: 0
        val maxDur = filters.maxDurationMinutes ?: 0
        if (minDur < 0 || maxDur < 0 || (maxDur > 0 && minDur > maxDur)) {
            throw SiteException.Unsupported("时长范围无效", siteId = siteId)
        }
        val minRating = filters.minRating ?: 0
        if (minRating !in 0..5) {
            throw SiteException.Unsupported("最低评分应为 0–5 星", siteId = siteId)
        }
        if ((filters.brand?.length ?: 0) > 200 || (filters.category?.length ?: 0) > 200) {
            throw SiteException.Unsupported("筛选参数过长", siteId = siteId)
        }
    }

    fun applyLocalFilters(
        items: List<MediaItem>,
        filters: AdvancedSearchFilters,
        filterDuration: Boolean = true,
        filterRating: Boolean = true,
        filterDateRange: Boolean = true,
    ): List<MediaItem> {
        val minSec = if (filterDuration) (filters.minDurationMinutes ?: 0) * 60 else 0
        val maxSec = if (filterDuration) (filters.maxDurationMinutes ?: 0) * 60 else 0
        val minRating = if (filterRating) (filters.minRating ?: 0) else 0
        val checkDateRange = filterDateRange &&
            (!filters.publishedFrom.isNullOrBlank() || !filters.publishedTo.isNullOrBlank())
        if (minSec <= 0 && maxSec <= 0 && minRating <= 0 && !checkDateRange) return items
        val now = MediaDateParser.currentUtcEpochDay()
        nativeLocalFilters(
            items, minSec, maxSec, minRating,
            filters.publishedFrom.takeIf { checkDateRange }, filters.publishedTo.takeIf { checkDateRange }, now,
        )?.let { return it }
        return items.filter { item ->
            val dur = item.durationSeconds ?: 0
            val durOk = (minSec <= 0 || dur >= minSec) && (maxSec <= 0 || dur in 1..maxSec)
            val ratingOk = minRating <= 0 || (item.rating ?: 0f) >= minRating.toFloat()
            val dateOk = !checkDateRange || MediaDateParser.matchesDateRange(
                dateLabel = item.dateLabel,
                publishedFrom = filters.publishedFrom,
                publishedTo = filters.publishedTo,
                nowEpochDay = now,
            )
            durOk && ratingOk && dateOk
        }
    }

    internal fun nativeLocalFilters(
        items: List<MediaItem>,
        minSeconds: Int,
        maxSeconds: Int,
        minRating: Int,
        from: String?,
        to: String?,
        nowEpochDay: Long,
    ): List<MediaItem>? = RustParsers.request(149, {
        int(minSeconds)
        int(maxSeconds)
        int(minRating)
        long(nowEpochDay)
        text(from.orEmpty())
        text(to.orEmpty())
        val includeDates = !from.isNullOrEmpty() || !to.isNullOrEmpty()
        int(items.size)
        for (item in items) {
            int(item.durationSeconds ?: 0)
            int((item.rating ?: 0f).toRawBits())
            if (includeDates) text(item.dateLabel.orEmpty())
        }
    }) { indices(items.size).map(items::get) }

    fun buildHomeFeed(
        siteId: SiteId,
        primaryTitle: String,
        primaryPage: FeedPage,
        primarySeeAll: FeedRequest,
        rankedTitle: String? = null,
        rankedPage: FeedPage? = null,
        rankedSeeAll: FeedRequest? = null,
    ): HomeFeed {
        val sections = buildList {
            if (rankedPage != null && rankedPage.items.isNotEmpty() && rankedTitle != null) {
                add(
                    FeedSection(
                        id = "top-ranked",
                        title = rankedTitle,
                        items = rankedPage.items.take(10),
                        seeAllRequest = rankedSeeAll,
                        isRanked = true,
                    ),
                )
            }
            if (primaryPage.items.isNotEmpty()) {
                add(
                    FeedSection(
                        id = "latest",
                        title = primaryTitle,
                        items = primaryPage.items,
                        seeAllRequest = primarySeeAll,
                        isRanked = false,
                    ),
                )
            }
        }
        val heroPool = rankedPage?.items.orEmpty() + primaryPage.items
        val heroes = checkNotNull(RustParsers.request(106, { strings(heroPool.map { it.id }) }) {
            indices(heroPool.size).map(heroPool::get)
        }) { "Rust op 106 unavailable" }
        return HomeFeed(
            siteId = siteId,
            heroItems = heroes,
            sections = sections,
            primaryFeedPage = primaryPage,
            fromCache = primaryPage.fromCache,
        )
    }

    fun hostOrigin(url: String, fallbackBase: String): String {
        val uri = UrlSanitizer.parseUriOrNull(url) ?: return fallbackBase.trimEnd('/')
        val host = uri.host ?: return fallbackBase.trimEnd('/')
        val scheme = uri.scheme?.lowercase() ?: "https"
        val port = if (uri.port > 0 && uri.port != 443 && uri.port != 80) ":${uri.port}" else ""
        return "$scheme://$host$port"
    }
}
