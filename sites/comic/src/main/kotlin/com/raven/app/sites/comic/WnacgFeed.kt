package com.raven.app.sites.comic

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.DualLanguageMerger
import com.raven.app.core.sitespi.DualMergeStrategy
import com.raven.app.core.sitespi.FeedTitles
import com.raven.app.core.sitespi.StreamSlice
import com.raven.app.core.sitespi.getHtmlPage
import kotlinx.coroutines.CancellationException

internal suspend fun WnacgSitePlugin.executeFeed(request: FeedRequest): FeedPage {
    if (request.page <= 0) {
        throw SiteException.ParseError("页码无效：${request.page}", siteId = SiteId.WNACG)
    }
    val query = request.query?.trim().orEmpty()
    if (query.isEmpty() && request.language == ComicLanguage.CHINESE_AND_JAPANESE) {
        val baseCat = resolveBaseCategory(request)
        val pair = WnacgSitePlugin.DUAL_LANGUAGE_CATEGORY_PAIRS[baseCat ?: "5"]
        if (pair != null) {
            return mergeDualLanguageCategories(request, pair.first, pair.second)
        }
    }
    val url = resolveFeedUrl(request)
    val html = fetchDesktopHtml(url)
    return parseFeed(html, url, request, feedHeading(request))
}

internal suspend fun WnacgSitePlugin.mergeDualLanguageCategories(
    request: FeedRequest,
    chineseCategory: String,
    japaneseCategory: String,
): FeedPage {
    suspend fun fetchCategorySlice(cateId: String, page: Int): StreamSlice<MediaItem> {
        val req = request.copy(
            section = null,
            category = cateId,
            language = ComicLanguage.ALL,
            page = page,
            cursor = null,
        )
        val url = resolveFeedUrl(req)
        val parsed = parseFeed(fetchDesktopHtml(url), url, req, feedHeading(req))
        return StreamSlice(items = parsed.items, hasNext = parsed.hasMore)
    }

    val merged = DualLanguageMerger.merge(
        cursorRaw = request.cursor,
        pageSize = WnacgSitePlugin.DUAL_MERGE_PAGE_SIZE,
        strategy = DualMergeStrategy.DESCENDING_NUMERIC_ID,
        idOf = { it.id },
        fetchStreamA = { p -> fetchCategorySlice(chineseCategory, p) },
        fetchStreamB = { p -> fetchCategorySlice(japaneseCategory, p) },
    )
    return FeedPage(
        items = merged.items,
        nextPage = if (merged.hasMore) request.page + 1 else null,
        nextCursor = merged.nextCursor,
        hasMore = merged.hasMore,
        title = feedHeading(request),
    )
}

internal fun WnacgSitePlugin.resolveFeedUrl(request: FeedRequest): String {
    if (request.page <= 0) {
        throw SiteException.ParseError("页码无效：${request.page}", siteId = SiteId.WNACG)
    }
    val base = ComicUrl.requireParse(descriptor.baseUrl, SiteId.WNACG)
    val query = request.query?.trim().orEmpty()
    if (query.isNotEmpty()) {
        return when (request.scope) {
            SearchScope.TAG -> {
                base.addPathSegment("albums-index-page-${request.page}-tag-$query.html").toString()
            }
            SearchScope.ALL, SearchScope.AUTHOR, SearchScope.CHARACTER -> {
                base.addPathSegments("search/index.php")
                    .addQueryParameter("s", "create_time_DESC")
                    .addQueryParameter("q", query)
                    .addQueryParameter("p", request.page.toString())
                    .toString()
            }
        }
    }

    val resolvedCategory = resolveEffectiveCategory(request)
    if (resolvedCategory != null) {
        return base.addPathSegment("albums-index-page-${request.page}-cate-$resolvedCategory.html").toString()
    }
    return base.addPathSegment("albums-index-page-${request.page}.html").toString()
}

internal fun WnacgSitePlugin.resolveBaseCategory(request: FeedRequest): String? {
    val raw = request.category?.trim()?.takeIf { it.isNotEmpty() }
        ?: request.section?.takeIf { it in WnacgSitePlugin.ALL_VALID_CATEGORY_IDS }
        ?: request.advancedFilters.category?.trim()?.takeIf { it.isNotEmpty() }
        ?: return null
    if (raw in WnacgSitePlugin.ALL_VALID_CATEGORY_IDS) return raw
    WnacgSitePlugin.CATEGORIES.entries.firstOrNull { it.value.equals(raw, ignoreCase = true) }?.let { return it.key }
    return null
}

internal fun WnacgSitePlugin.resolveEffectiveCategory(request: FeedRequest): String? {
    val baseCat = resolveBaseCategory(request)
    return when (request.language) {
        ComicLanguage.ALL -> baseCat
        ComicLanguage.CHINESE -> when (baseCat) {
            null, "5" -> "1"
            "6" -> "9"
            "7" -> "10"
            "19" -> "20"
            else -> baseCat
        }
        ComicLanguage.JAPANESE -> when (baseCat) {
            null, "5" -> "12"
            "6" -> "13"
            "7" -> "14"
            else -> baseCat
        }
        ComicLanguage.CHINESE_AND_JAPANESE -> baseCat
    }
}

internal suspend fun WnacgSitePlugin.fetchDesktopHtml(url: String, allowCache: Boolean = true): String {
    val response = try {
        httpClient.getHtmlPage(
            url = url,
            descriptor = descriptor,
            userAgent = SiteNetworkProfile.DESKTOP_WINDOWS_UA,
            allowCache = allowCache,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: SiteException) {
        throw e
    } catch (e: Exception) {
        throw SiteException.Network(
            message = "WNACG 网络请求失败：${e.message ?: "未知错误"}",
            siteId = SiteId.WNACG,
            cause = e,
        )
    }
    response.throwIfNotSuccessful(SiteId.WNACG, descriptor.displayName)
    return response.bodyText()
}

internal suspend fun WnacgSitePlugin.loadGalleryImageUrls(canonical: String, forceReload: Boolean): List<String> {
    val readerUrl = buildReaderUrl(canonical)
    val html = fetchDesktopHtml(readerUrl, allowCache = !forceReload)
    return parseReaderImageUrls(html, readerUrl)
}

internal fun WnacgSitePlugin.feedHeading(request: FeedRequest): String {
    val category = request.category
    return request.query?.takeIf { it.isNotBlank() }
        ?: category?.takeIf { it.isNotBlank() }?.let {
            WnacgSitePlugin.CATEGORIES[it] ?: WnacgSitePlugin.ALL_CATEGORY_NAMES[it] ?: it
        }
        ?: FeedTitles.knownSectionTitle(request.section, WnacgSitePlugin.CATEGORIES)
        ?: "最新画廊"
}
