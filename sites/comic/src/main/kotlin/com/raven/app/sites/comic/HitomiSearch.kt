package com.raven.app.sites.comic

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteBuffer
import java.nio.ByteOrder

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
        lookupWordInBTree(term.value)
    }

internal suspend fun HitomiSitePlugin.lookupWordInBTree(term: String): List<Int> {
    val version = fetchBinary("${HitomiSitePlugin.CDN_BASE}/galleriesindex/version").bytes
        .toString(Charsets.UTF_8).trim()
    if (!HitomiSitePlugin.INDEX_VERSION_REGEX.matches(version)) {
        throw SiteException.ParseError("Hitomi 搜索索引版本无效：$version", siteId = SiteId.HITOMI)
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
        val node = HitomiSitePlugin.parseBTreeNode(nodeBytes)

        var idx = 0
        while (idx < node.keys.size && HitomiSitePlugin.compareUnsignedBytes(key, node.keys[idx]) > 0) {
            idx++
        }
        if (idx < node.keys.size && HitomiSitePlugin.compareUnsignedBytes(key, node.keys[idx]) == 0) {
            val (dataOffset, dataLength) = node.data[idx]
            val dataBytes = fetchBinary("$base.data", offset = dataOffset, length = dataLength).bytes
            if (dataBytes.size < 4) {
                throw SiteException.ParseError("Hitomi 搜索结果不完整", siteId = SiteId.HITOMI)
            }
            val count = ByteBuffer.wrap(dataBytes).order(ByteOrder.BIG_ENDIAN).int.toLong()
            if (count < 0L || count * 4L + 4L != dataBytes.size.toLong()) {
                throw SiteException.ParseError("Hitomi 搜索结果长度校验失败", siteId = SiteId.HITOMI)
            }
            return HitomiSitePlugin.decodeNozomiIds(dataBytes.copyOfRange(4, dataBytes.size))
        }
        val nextChild = node.children.getOrNull(idx) ?: 0L
        if (nextChild == 0L) return emptyList()
        address = nextChild
    }

    throw SiteException.ParseError("Hitomi 搜索索引层级超出上限", siteId = SiteId.HITOMI)
}
