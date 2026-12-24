package com.raven.app.sites.comic

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.common.RustParsers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.BitSet

internal suspend fun HitomiSitePlugin.executeExclusionSearch(
    terms: List<HitomiSitePlugin.SearchTerm>,
    language: ComicLanguage,
    offset: Int,
    popular: Boolean,
    oldest: Boolean,
    popularPeriod: String,
): HitomiSearchPage {
    val excluded = HashSet<Int>()
    for (term in terms) {
        currentCoroutineContext().ensureActive()
        excluded.addAll(searchTermIds(term))
    }

    val languageIndexes = language.languageKeys().map { lang ->
        val bytes = fetchBinary(HitomiSitePlugin.nozomiUrl("language:$lang", popular = false), allowMissing = true).bytes
        HitomiProtocol.sortedNozomiIds(bytes)
    }
    if (languageIndexes.isNotEmpty() && languageIndexes.all { it.isEmpty() }) return HitomiSearchPage(emptyList())

    val orderedIndex = if (popular || languageIndexes.isEmpty()) {
        fetchBinary(HitomiProtocol.nozomiUrl("", popular, popularPeriod)).bytes
    } else {
        null
    }
    return pageHitomiExclusions(orderedIndex, languageIndexes, excluded, offset, HitomiSitePlugin.PAGE_SIZE, oldest)
}

internal suspend fun HitomiSitePlugin.executeSearchIds(
    cacheKey: String,
    terms: List<HitomiSitePlugin.SearchTerm>,
    popular: Boolean,
    language: ComicLanguage,
    oldest: Boolean,
    popularPeriod: String,
): List<Int> {
    searchCache.get(cacheKey)?.let { return it.ids }

    var included: Set<Int>? = null
    val excluded = HashSet<Int>()

    // Evaluate positive terms first to short-circuit empty intersections early
    for (term in terms.sortedBy { it.excluded }) {
        currentCoroutineContext().ensureActive()
        val ids = searchTermIds(term)
        if (term.excluded) {
            excluded.addAll(ids)
        } else {
            included = if (included == null) ids.toHashSet() else included.intersect(ids.toHashSet())
            if (included.isEmpty()) return emptyList()
        }
    }

    val languages = language.languageKeys()
    if (languages.isNotEmpty()) {
        val baseCandidates = included
        included = buildSet {
            for (lang in languages) {
                val langBytes = fetchBinary(HitomiSitePlugin.nozomiUrl("language:$lang", popular = false), allowMissing = true).bytes
                if (baseCandidates == null) {
                    addAll(HitomiSitePlugin.decodeNozomiIds(langBytes))
                } else {
                    addAll(HitomiSitePlugin.orderedMatches(langBytes, baseCandidates))
                }
            }
        }
        if (included.isEmpty()) return emptyList()
    }

    val candidates = included
    val finalIds = if (popular || candidates == null) {
        val bytes = fetchBinary(HitomiProtocol.nozomiUrl("", popular, popularPeriod)).bytes
        val matches = HitomiProtocol.orderedMatches(bytes, candidates, excluded)
        if (oldest) matches.asReversed() else matches
    } else {
        val matches = candidates.filterNotTo(ArrayList(), excluded::contains)
        if (oldest) matches.sort() else matches.sortDescending()
        matches
    }
    if (finalIds.size <= HitomiSitePlugin.MAX_CACHED_SEARCH_RESULTS) {
        searchCache.put(cacheKey, HitomiSearchPage(finalIds))
    }
    return finalIds
}

internal suspend fun HitomiSitePlugin.searchTermIds(term: HitomiSitePlugin.SearchTerm): List<Int> =
    if (term.value.contains(':')) {
        HitomiSitePlugin.decodeNozomiIds(
            fetchBinary(HitomiSitePlugin.nozomiUrl(term.value, popular = false), allowMissing = true).bytes,
        )
    } else {
        lookupWordInBTree(term.value)?.let { result ->
            wordMatchCount(result)
            HitomiSitePlugin.decodeNozomiIds(result.copyOfRange(4, result.size))
        }.orEmpty()
    }

private fun invalidWordLength() = SiteException.ParseError("Hitomi 搜索结果长度校验失败", siteId = SiteId.HITOMI)
private fun invalidWordId() = SiteException.ParseError("Hitomi 搜索编号无效", siteId = SiteId.HITOMI)

private fun wordMatchCount(data: ByteArray): Int {
    if (data.size !in 4..HitomiProtocol.MAX_INDEX_BYTES) {
        throw SiteException.ParseError("Hitomi 搜索结果长度无效", siteId = SiteId.HITOMI)
    }
    val count = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN).int
    if (count < 0 || count * 4L + 4L != data.size.toLong()) {
        throw invalidWordLength()
    }
    return count
}

internal suspend fun pageWordMatches(data: ByteArray, offset: Int, oldest: Boolean): HitomiSearchPage {
    val context = currentCoroutineContext()
    context.ensureActive()
    val page = nativeWordPage(data, offset, oldest)
    context.ensureActive()
    if (page == null) return kotlinWordPage(data, offset, oldest)
    return page.getOrThrow()
}

internal fun rustWordPage(data: ByteArray, offset: Int, oldest: Boolean): HitomiSearchPage? =
    nativeWordPage(data, offset, oldest)?.getOrNull()

private fun nativeWordPage(data: ByteArray, offset: Int, oldest: Boolean): Result<HitomiSearchPage>? =
    RustParsers.index(data, offset, HitomiSitePlugin.PAGE_SIZE, oldest) {
        val total = int()
        if (total == -1) return@index Result.failure(invalidWordLength())
        if (total == -2) return@index Result.failure(invalidWordId())
        require(total in 0..(data.size / 4 - 1))
        val size = (total - offset).coerceIn(0, HitomiSitePlugin.PAGE_SIZE)
        Result.success(HitomiSearchPage(List(size) { int().also { require(it > 0) } }, total))
    }

internal suspend fun kotlinWordPage(data: ByteArray, offset: Int, oldest: Boolean): HitomiSearchPage {
    val count = wordMatchCount(data)
    if (count == 0) return HitomiSearchPage(emptyList())
    val buffer = ByteBuffer.wrap(data, 4, data.size - 4).order(ByteOrder.BIG_ENDIAN)
    val context = currentCoroutineContext()
    var maxId = 0
    repeat(count) { index ->
        if ((index and 0xFFF) == 0) context.ensureActive()
        val id = buffer.int
        if (id <= 0) throw invalidWordId()
        maxId = maxOf(maxId, id)
    }
    buffer.position(Int.SIZE_BYTES)
    // Use a bitmap only when its storage fits the packed ID budget, even for untrusted IDs.
    if (maxId < count * Int.SIZE_BITS) {
        val present = BitSet(maxId + 1)
        repeat(count) { index ->
            if ((index and 0xFFF) == 0) context.ensureActive()
            present.set(buffer.int)
        }
        return present.wordPage(offset, oldest)
    }
    val ids = IntArray(count)
    buffer.asIntBuffer().get(ids)
    ids.sort()
    return pageHitomiExclusions(null, listOf(ids), emptySet(), offset, HitomiSitePlugin.PAGE_SIZE, oldest)
}

private suspend fun BitSet.wordPage(offset: Int, oldest: Boolean): HitomiSearchPage {
    val total = cardinality()
    if (offset !in 0 until total) return HitomiSearchPage(emptyList(), total)
    val context = currentCoroutineContext()
    val size = minOf(HitomiSitePlugin.PAGE_SIZE, total - offset)
    var id = if (oldest) 0 else length()
    val page = buildList(size) {
        repeat(offset + size) { index ->
            if ((index and 0xFFF) == 0) context.ensureActive()
            id = if (oldest) nextSetBit(id + 1) else previousSetBit(id - 1)
            if (index >= offset) add(id)
        }
    }
    return HitomiSearchPage(page, total)
}

internal suspend fun HitomiSitePlugin.lookupWordInBTree(term: String): ByteArray? {
    val version = indexVersionCache.getOrPutSuspend("version") {
        val raw = fetchBinary("${HitomiSitePlugin.CDN_BASE}/galleriesindex/version").bytes
            .toString(Charsets.UTF_8).trim()
        if (!HitomiSitePlugin.INDEX_VERSION_REGEX.matches(raw)) {
            throw SiteException.ParseError("Hitomi 搜索索引版本无效：$raw", siteId = SiteId.HITOMI)
        }
        raw
    }
    val base = "${HitomiSitePlugin.CDN_BASE}/galleriesindex/galleries.$version"
    val key = HitomiSitePlugin.sha256Prefix4(term)
    var address = 0L
    val visited = HashSet<Long>()

    repeat(HitomiSitePlugin.MAX_BTREE_DEPTH) {
        currentCoroutineContext().ensureActive()
        if (!visited.add(address)) {
            throw SiteException.ParseError("Hitomi 搜索索引出现循环，请稍后重试", siteId = SiteId.HITOMI)
        }
        val nodeBytes = fetchBinary("$base.index", offset = address, length = HitomiSitePlugin.BTREE_NODE_BYTES).bytes
        val (offset, length) = HitomiProtocol.lookupNode(nodeBytes, key)
        if (length > 0) return fetchBinary("$base.data", offset = offset, length = length).bytes
        if (offset == 0L) return null
        address = offset
    }

    throw SiteException.ParseError("Hitomi 搜索索引层级超出上限", siteId = SiteId.HITOMI)
}
