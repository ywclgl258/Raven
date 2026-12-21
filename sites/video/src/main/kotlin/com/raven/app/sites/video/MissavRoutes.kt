package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.appendPageQuery
import java.util.Locale

/**
 * MissAV feed/search/detail URL construction and canonicalization.
 */
internal object MissavRoutes {
    fun resolveFeedUrl(request: FeedRequest, baseUrl: String = MissavSitePlugin.BASE_URL): String {
        VideoFeedRoute.Missav.url(request, baseUrl)?.let { return it }
        val base = baseUrl.trimEnd('/')
        val page = request.page.coerceAtLeast(1)
        fun paged(url: String): String = appendPageQuery(url, page)

        val query = request.query?.trim().orEmpty()
        val category = request.category?.trim().orEmpty()
        val section = request.section?.trim().orEmpty()

        fun withSort(url: String, isSearch: Boolean): String {
            val sortParam = when (request.sort) {
                FeedSort.NEWEST -> if (isSearch) "released_at" else null
                FeedSort.VIEWS -> "views"
                FeedSort.VIEWS_TODAY -> "today_views"; FeedSort.VIEWS_WEEK -> "weekly_views"; FeedSort.VIEWS_MONTH -> "monthly_views"
                FeedSort.LIKES -> "saved"
                FeedSort.POPULAR -> if (isSearch) "today_views" else "monthly_views"
                else -> null
            }
            return if (sortParam != null) "$url?sort=$sortParam" else url
        }

        if (query.isNotEmpty()) {
            val encoded = HtmlUrlCleaner.encodePathSegment(query)
            val targetUrl = when (request.scope) {
                SearchScope.TAG -> withSort("$base/genres/$encoded", isSearch = false)
                SearchScope.AUTHOR -> withSort("$base/actresses/$encoded", isSearch = false)
                SearchScope.ALL, SearchScope.CHARACTER -> withSort("$base/search/$encoded", isSearch = true)
            }
            return paged(targetUrl)
        }
        if (category.isNotEmpty()) {
            val path = category.trim('/').split('/').joinToString("/") { HtmlUrlCleaner.encodePathSegment(it) }
            return paged(withSort("$base/$path", isSearch = false))
        }
        if (section == "popular") {
            return paged("$base/new?sort=monthly_views")
        }
        if (section in setOf("today-hot", "weekly-hot", "monthly-hot")) {
            return paged("$base/$section")
        }

        val path = section.ifBlank { "new" }.trim('/')
        return paged(withSort("$base/$path", isSearch = false))
    }

    fun feedTitle(request: FeedRequest): String {
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) {
            return when (request.scope) {
                SearchScope.TAG -> "类型 · $query"
                SearchScope.AUTHOR -> "女优 · $query"
                else -> query
            }
        }
        val cat = request.category?.trim().orEmpty()
        if (cat.isNotEmpty()) {
            return MissavSitePlugin.DESCRIPTOR.sections.firstOrNull { it.category == cat || it.id == cat }?.title ?: cat
        }
        val sec = request.section?.trim().orEmpty()
        return MissavSitePlugin.DESCRIPTOR.sections.firstOrNull { it.id == sec }?.title ?: "最近更新"
    }

    /**
     * Normalizes any MissAV primary/mirror video URL (stripping language prefixes & query params)
     * to `https://missav.ws/<code>`.
     */
    fun canonicalVideoUrl(
        raw: String,
        baseUrl: String = MissavSitePlugin.BASE_URL,
        mirrors: List<String> = emptyList(),
    ): String? {
        if (raw.isBlank()) return null
        val candidate = if (raw.startsWith("/")) "${baseUrl.trimEnd('/')}$raw" else raw.trim()
        val uri = UrlSanitizer.parseUriOrNull(candidate) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (!MissavSitePlugin.DESCRIPTOR.matchesHost(host) && host !in mirrors) return null
        val segments = VideoSiteSupport.pathSegments(uri).filter { it.isNotBlank() }
        val code = when {
            segments.size == 1 && segments[0].lowercase(Locale.ROOT) !in MissavModels.NON_VIDEO_ROOT_SEGMENTS -> segments[0]
            segments.size == 2 &&
                (MissavModels.langPrefixRegex.matches(segments[0]) || MissavModels.mirrorSegmentRegex.matches(segments[0])) &&
                segments[1].lowercase(Locale.ROOT) !in MissavModels.NON_VIDEO_ROOT_SEGMENTS -> segments[1]
            segments.size == 3 &&
                MissavModels.mirrorSegmentRegex.matches(segments[0]) &&
                MissavModels.langPrefixRegex.matches(segments[1]) &&
                segments[2].lowercase(Locale.ROOT) !in MissavModels.NON_VIDEO_ROOT_SEGMENTS -> segments[2]
            else -> return null
        }
        if (!code.any(Char::isDigit) || !MissavModels.videoPathRegex.matches("/$code/")) return null
        return "${baseUrl.trimEnd('/')}/$code"
    }
}
