package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.DualCursor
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
    val initialUrl = resolveFeedUrl(request)
    var url = initialUrl
    val html = try {
        fetchDesktopHtml(initialUrl)
    } catch (error: SiteException.NotFound) {
        val initialPath = ComicUrl.parse(initialUrl)?.encodedPath.orEmpty()
        if (isSearchFeedPath(initialPath)) {
            return emptyFeedPage(request)
        }
        if (request.scope != SearchScope.TAG && !query.contains('/')) throw error
        url = resolveSearchFeedUrl(request)
        try {
            fetchDesktopHtml(url)
        } catch (_: SiteException.NotFound) {
            return emptyFeedPage(request)
        }
    }
    val result = parseFeed(html, url, request, feedHeading(request))
    val category = resolveBaseCategory(request)
    val language = if (query.isEmpty()) categoryLanguage(resolveEffectiveCategory(request)) else null
    return if (language == null) result else result.copy(
        items = result.items.map { it.copy(language = language) },
        title = if (category == null || category in WnacgSitePlugin.DUAL_LANGUAGE_CATEGORY_PAIRS) {
            "${result.title} · $language"
        } else result.title,
    )
}

private fun categoryLanguage(category: String?): String? = when (category) {
    "1", "9", "10", "20" -> "中文"
    "12", "13", "14" -> "日语"
    else -> null
}

internal suspend fun WnacgSitePlugin.mergeDualLanguageCategories(
    request: FeedRequest,
    chineseCategory: String,
    japaneseCategory: String,
): FeedPage {
    val retry = request.cursor?.substringBefore(':')?.takeIf { it == chineseCategory || it == japaneseCategory }
    val cursor = DualCursor.parse(if (retry == null) request.cursor else request.cursor?.substringAfter(':'))
    val active = when (retry) {
        chineseCategory -> cursor.copy(pageB = 0)
        japaneseCategory -> cursor.copy(pageA = 0)
        else -> cursor
    }
    val missing = mutableMapOf<String, Int>()
    var failure: SiteException? = null
    suspend fun fetchCategorySlice(cateId: String, page: Int): StreamSlice<MediaItem> {
        val req = request.copy(section = null, category = cateId, language = ComicLanguage.ALL, page = page, cursor = null)
        val parsed = try {
            executeFeed(req)
        } catch (error: SiteException) {
            if (error !is SiteException.Network && error !is SiteException.ParseError) throw error
            failure = error
            missing[cateId] = page
            return StreamSlice(emptyList(), false)
        }
        return StreamSlice(items = parsed.items, hasNext = parsed.hasMore)
    }
    val merged = DualLanguageMerger.merge(
        cursorRaw = active.encode(),
        pageSize = WnacgSitePlugin.DUAL_MERGE_PAGE_SIZE,
        strategy = DualMergeStrategy.DESCENDING_NUMERIC_ID,
        idOf = { it.id },
        fetchStreamA = { p -> fetchCategorySlice(chineseCategory, p) },
        fetchStreamB = { p -> fetchCategorySlice(japaneseCategory, p) },
    )
    if (merged.items.isEmpty()) failure?.let { throw it }
    val next = merged.nextCursor?.let(DualCursor::parse) ?: DualCursor(pageA = 0, pageB = 0)
    // Pause the successful stream while repairing a missing one, then resume both positions.
    val positions = when (retry) {
        chineseCategory -> next.copy(pageB = cursor.pageB, indexB = cursor.indexB)
        japaneseCategory -> next.copy(pageA = cursor.pageA, indexA = cursor.indexA)
        else -> next
    }
    val pending = missing.keys.singleOrNull()
    val resume = positions.copy(
        pageA = missing[chineseCategory] ?: positions.pageA,
        pageB = missing[japaneseCategory] ?: positions.pageB,
        emittedIds = if (pending != null || retry != null) cursor.emittedIds + merged.items.map { it.id } else emptySet(),
    )
    val hasMore = resume.pageA > 0 || resume.pageB > 0
    val prefix = pending?.let { "$it:" }.orEmpty()
    val title = feedHeading(request)
    return FeedPage(
        items = merged.items,
        nextPage = if (hasMore) request.page + 1 else null,
        nextCursor = if (hasMore) prefix + resume.encode() else null,
        hasMore = hasMore,
        title = if (pending == null) "$title · 中文 / 日语" else "$title · ${categoryLanguage(pending)}暂不可用，加载更多重试",
    )
}

internal fun WnacgSitePlugin.emptyFeedPage(request: FeedRequest): FeedPage =
    FeedPage(items = emptyList(), title = feedHeading(request))

internal fun WnacgSitePlugin.resolveSearchFeedUrl(request: FeedRequest): String {
    val base = ComicUrl.requireParse(descriptor.baseUrl, SiteId.WNACG)
    return base.addPathSegments("search/index.php")
        .addQueryParameter("s", "create_time_DESC")
        .addQueryParameter("q", request.query?.trim().orEmpty())
        .addQueryParameter("p", request.page.toString())
        .toString()
}

internal fun WnacgSitePlugin.resolveFeedUrl(request: FeedRequest): String {
    if (request.page <= 0) {
        throw SiteException.ParseError("页码无效：${request.page}", siteId = SiteId.WNACG)
    }
    val base = ComicUrl.requireParse(descriptor.baseUrl, SiteId.WNACG)
    val query = request.query?.trim().orEmpty()
    RustParsers.request(315, {
        int(request.page)
        text(query)
        text(request.scope.name)
        text(request.language.name)
        text(if (query.isEmpty()) resolveBaseCategory(request).orEmpty() else "")
    }) { feedRoute(base) }?.let { return it }
    if (query.isNotEmpty()) {
        return when (request.scope) {
            SearchScope.TAG -> {
                base.addPathSegment("albums-index-page-${request.page}-tag-$query.html").toString()
            }
            SearchScope.ALL, SearchScope.AUTHOR, SearchScope.CHARACTER -> resolveSearchFeedUrl(request)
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
    if (url.contains("/photos-") && response.finalUrl != url) {
        val target = ComicUrl.parseStrictHttps(response.finalUrl)
        if (target == null || !isSiteUrl(target) || target.encodedPath != ComicUrl.parse(url)?.encodedPath) {
            throw SiteException.ParseError("WNACG 未返回所选作品", SiteId.WNACG)
        }
    }
    return response.bodyText()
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
