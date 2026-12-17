package com.raven.app.sites.comic

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.DualLanguageMerger
import com.raven.app.core.sitespi.DualMergeStrategy
import com.raven.app.core.sitespi.StreamSlice
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// -------------------------------------------------------------------------
// Core Feed, Range Paging & B-Tree Search
// -------------------------------------------------------------------------

internal suspend fun HitomiSitePlugin.executeFeed(
    request: FeedRequest,
    excludeTags: List<String> = emptyList(),
    previewSize: Int = HitomiSitePlugin.PAGE_SIZE,
): FeedPage = coroutineScope {
    if (request.page !in 1..HitomiSitePlugin.MAX_PAGE) {
        throw SiteException.ParseError("页码无效：${request.page}", siteId = SiteId.HITOMI)
    }
    val query = buildQuery(request, excludeTags)
    val popular = isPopularRequest(request)
    val popularPeriod = resolvePopularPeriod(request)
    val oldest = !popular && request.sort == FeedSort.OLDEST
    val languages = request.language.languageKeys()
    val terms = if (query.isBlank()) emptyList() else HitomiSitePlugin.parseTerms(query)
    if (query.isNotBlank() && terms.isEmpty()) {
        return@coroutineScope FeedPage(items = emptyList(), title = feedHeading(request))
    }
    val singlePositiveFacet = terms.singleOrNull()?.takeIf { !it.excluded && it.value.contains(':') }?.value

    val pageIds: List<Int>
    val totalPages: Int?
    var totalCount: Int? = null
    var nextCursor: String? = null
    var hasMore: Boolean

    if (query.isBlank() && languages.size > 1 && !oldest) {
        val merged = mergeDualLanguageNozomi(request, popular, popularPeriod)
        pageIds = merged.items
        nextCursor = merged.nextCursor
        hasMore = merged.hasMore
        totalPages = null
    } else if ((languages.isEmpty() && (query.isBlank() || singlePositiveFacet != null)) ||
        (query.isBlank() && languages.size == 1) ||
        (singlePositiveFacet != null && languages.size == 1 && !popular)
    ) {
        val facet = when {
            singlePositiveFacet != null && languages.size <= 1 -> singlePositiveFacet
            languages.size == 1 -> "language:${languages.single()}"
            else -> singlePositiveFacet.orEmpty()
        }
        val facetLanguage = singlePositiveFacet
            ?.takeIf { languages.size == 1 && !popular }
            ?.let { languages.single() }
        val url = HitomiProtocol.nozomiUrl(facet, popular, popularPeriod, facetLanguage)
        if (oldest) {
            val probe = fetchBinary(url = url, offset = 0L, length = 4, allowMissing = true)
            val totalBytes = probe.totalBytes
            val totalIds = totalBytes / 4L
            val computedTotalPages = ((totalIds + HitomiSitePlugin.PAGE_SIZE - 1) / HitomiSitePlugin.PAGE_SIZE).toInt().coerceAtLeast(1)
            val endByte = totalBytes - (request.page - 1L) * HitomiSitePlugin.PAGE_BYTES
            pageIds = if (totalBytes <= 0L || endByte <= 0L) {
                emptyList()
            } else {
                val startByte = maxOf(0L, endByte - HitomiSitePlugin.PAGE_BYTES)
                val sliceLen = (endByte - startByte).toInt()
                val payload = fetchBinary(url = url, offset = startByte, length = sliceLen, allowMissing = true)
                HitomiSitePlugin.decodeNozomiIds(payload.bytes).asReversed()
            }
            totalPages = computedTotalPages
            hasMore = request.page < computedTotalPages && pageIds.isNotEmpty()
        } else {
            val offset = (request.page - 1L) * HitomiSitePlugin.PAGE_BYTES
            val payload = fetchBinary(
                url = url,
                offset = offset,
                length = HitomiSitePlugin.PAGE_BYTES,
                allowMissing = true,
            )
            pageIds = HitomiSitePlugin.decodeNozomiIds(payload.bytes)
            val totalIds = payload.totalBytes / 4L
            val computedTotalPages = ((totalIds + HitomiSitePlugin.PAGE_SIZE - 1) / HitomiSitePlugin.PAGE_SIZE).toInt().coerceAtLeast(1)
            totalPages = computedTotalPages
            hasMore = request.page < computedTotalPages && pageIds.isNotEmpty()
        }
    } else {
        val result = executeSearch(query, terms, request, popular, oldest, popularPeriod)
        pageIds = result.ids
        totalCount = result.totalCount
        val computedTotalPages = ((result.totalCount + HitomiSitePlugin.PAGE_SIZE - 1) / HitomiSitePlugin.PAGE_SIZE).coerceAtLeast(1)
        totalPages = computedTotalPages
        hasMore = request.page < computedTotalPages && pageIds.isNotEmpty()
    }

    val routing = fetchRouting(forceRefresh = false)
    val permits = Semaphore(HitomiSitePlugin.CONCURRENT_METADATA_PERMITS)
    val cards = pageIds.take(previewSize).map { id ->
        async {
            permits.withPermit {
                try {
                    parseGalleryDetail(fetchGalleryInfo(id.toString(), forceRefresh = false), routing).item
                } catch (_: SiteException.NotFound) {
                    RavenLog.d("HitomiFeed", "Skipped missing catalog entry")
                    null
                } catch (_: SiteException.Forbidden) {
                    RavenLog.d("HitomiFeed", "Skipped inaccessible catalog entry")
                    null
                }
            }
        }
    }.awaitAll().filterNotNull()

    FeedPage(
        items = cards,
        nextPage = if (hasMore) request.page + 1 else null,
        nextCursor = nextCursor,
        hasMore = hasMore,
        totalCount = totalCount,
        totalPages = totalPages,
        title = feedHeading(request),
    )
}

internal suspend fun HitomiSitePlugin.mergeDualLanguageNozomi(
    request: FeedRequest,
    popular: Boolean,
    popularPeriod: String = "year",
): com.raven.app.core.sitespi.MergedPage<Int> {
    val strategy = if (popular) DualMergeStrategy.INTERLEAVED else DualMergeStrategy.DESCENDING_NUMERIC_ID

    suspend fun fetchNozomiPage(lang: String, page: Int): StreamSlice<Int> {
        val offset = (page - 1L) * HitomiSitePlugin.PAGE_BYTES
        val payload = fetchBinary(
            url = HitomiProtocol.nozomiUrl("language:$lang", popular, popularPeriod),
            offset = offset,
            length = HitomiSitePlugin.PAGE_BYTES,
            allowMissing = true,
        )
        val ids = HitomiSitePlugin.decodeNozomiIds(payload.bytes)
        val totalIds = payload.totalBytes / 4L
        val hasNext = (page.toLong() * HitomiSitePlugin.PAGE_SIZE) < totalIds && ids.isNotEmpty()
        return StreamSlice(items = ids, hasNext = hasNext)
    }

    return DualLanguageMerger.merge(
        cursorRaw = request.cursor,
        pageSize = HitomiSitePlugin.PAGE_SIZE,
        strategy = strategy,
        idOf = { it.toString() },
        fetchStreamA = { p -> fetchNozomiPage("chinese", p) },
        fetchStreamB = { p -> fetchNozomiPage("japanese", p) },
    )
}

internal suspend fun HitomiSitePlugin.executeSearch(
    query: String,
    terms: List<HitomiSitePlugin.SearchTerm>,
    request: FeedRequest,
    popular: Boolean,
    oldest: Boolean,
    popularPeriod: String,
): HitomiSearchPage {
    val offset = (request.page - 1) * HitomiSitePlugin.PAGE_SIZE
    val cacheKey = "$query|$popular|$popularPeriod|$oldest|${request.language.name}"
    if (terms.isNotEmpty() && terms.all { it.excluded }) {
        return searchCache.getOrPutSuspend("$cacheKey|${request.page}") {
            executeExclusionSearch(terms, request.language, offset, popular, oldest, popularPeriod)
        }
    }

    val word = terms.singleOrNull()?.takeIf { !it.excluded && ':' !in it.value }
    if (word != null && !popular && request.language.languageKeys().isEmpty()) {
        return searchCache.getOrPutSuspend("$cacheKey|${request.page}") {
            val data = lookupWordInBTree(word.value) ?: return@getOrPutSuspend HitomiSearchPage(emptyList())
            pageWordMatches(data, offset, oldest)
        }
    }

    val allIds = executeSearchIds(cacheKey, terms, popular, request.language, oldest, popularPeriod)
    val ids = if (offset < allIds.size) allIds.subList(offset, minOf(offset + HitomiSitePlugin.PAGE_SIZE, allIds.size)) else emptyList()
    return HitomiSearchPage(ids, allIds.size)
}
