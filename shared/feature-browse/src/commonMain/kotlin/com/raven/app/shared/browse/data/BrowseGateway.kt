package com.raven.app.shared.browse.data

import com.raven.app.shared.bridge.FavoriteRecordModel
import com.raven.app.shared.bridge.LibrarySearchHitModel
import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.bridge.SiteMediaCardModel
import com.raven.app.shared.browse.model.BrowseCardItem
import com.raven.app.shared.browse.model.BrowseFilterState
import com.raven.app.shared.browse.model.BrowseMediaKind
import com.raven.app.shared.browse.model.BrowsePageResult
import com.raven.app.shared.browse.model.BrowseSection
import com.raven.app.shared.browse.model.BrowseSiteTab
import com.raven.app.shared.browse.model.BrowseSortOption
import com.raven.app.shared.browse.model.parseBrowseMediaKind

/**
 * Abstraction for browsing active sites, searching/filtering feeds, and toggling favorites.
 * Allows pure Kotlin tests without opening a native SQLite handle.
 */
interface BrowseGateway {
    suspend fun listActiveSites(): List<BrowseSiteTab>
    suspend fun loadHome(siteId: String, page: Int = 1): BrowsePageResult
    suspend fun search(siteId: String, filter: BrowseFilterState, page: Int = 1): BrowsePageResult
    suspend fun toggleFavorite(item: BrowseCardItem, favorited: Boolean)
    suspend fun isIncognito(siteId: String): Boolean
}

/**
 * Default [BrowseGateway] backed by [RavenCoreBridge] (plugin registry, FTS4 library index,
 * incognito flags, and favorite persistence).
 */
class BridgeBrowseGateway(
    private val bridge: RavenCoreBridge,
    private val clockMs: () -> Long = { 0L },
    private val availableSitesProvider: () -> List<BrowseSiteTab> = { emptyList() },
    private val ensurePluginLoaded: suspend (String) -> Unit = {},
) : BrowseGateway {

    override suspend fun listActiveSites(): List<BrowseSiteTab> {
        val merged = linkedMapOf<String, BrowseSiteTab>()
        for (site in availableSitesProvider()) {
            merged[site.id] = site.copy(isIncognito = bridge.isIncognito(site.id))
        }
        for (plugin in bridge.listPlugins()) {
            merged[plugin.id] = BrowseSiteTab(
                id = plugin.id,
                name = plugin.name,
                primaryKind = parseBrowseMediaKind(plugin.primaryKind),
                version = plugin.version,
                isIncognito = bridge.isIncognito(plugin.id),
            )
        }
        val preferredId = runCatching { bridge.settingGetString("default_site_id") }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val rankMap = buildMap<String, Int> {
            var next = 0
            preferredId?.let { put(it, next++) }
            FLAGSHIP_SITE_IDS.forEach { id -> putIfAbsent(id, next++) }
        }
        return merged.values.sortedWith(
            compareBy<BrowseSiteTab> { rankMap[it.id] ?: Int.MAX_VALUE }
                .thenBy { it.id },
        )
    }

    override suspend fun loadHome(siteId: String, page: Int): BrowsePageResult {
        ensurePluginLoaded(siteId)
        if (siteId == SAMPLE_ECHO_SITE_ID) return loadLocalFallback(siteId, siteId, page, null)
        if (page > 1) {
            val feedPage = bridge.pluginSearch(siteId = siteId, query = "", page = page)
            return BrowsePageResult(
                sections = emptyList(),
                items = feedPage.items.map(SiteMediaCardModel::toBrowseCardItem),
                page = feedPage.page,
                hasMore = feedPage.hasNext,
                availableSorts = DEFAULT_SORTS,
            )
        }
        val home = bridge.pluginLoadHome(siteId = siteId)
        val sections = home.sections.map { section ->
            BrowseSection(
                id = section.id,
                title = section.title,
                items = section.items.map(SiteMediaCardModel::toBrowseCardItem),
            )
        }
        val flatItems = sections.flatMap(BrowseSection::items).distinctBy(BrowseCardItem::compositeKey)
        if (flatItems.isEmpty()) {
            val feedPage = bridge.pluginSearch(siteId = siteId, query = "", page = 1)
            return BrowsePageResult(
                sections = emptyList(),
                items = feedPage.items.map(SiteMediaCardModel::toBrowseCardItem),
                page = feedPage.page,
                hasMore = feedPage.hasNext,
                availableSorts = DEFAULT_SORTS,
            )
        }
        return BrowsePageResult(
            sections = sections,
            items = flatItems,
            page = 1,
            hasMore = home.hasMore,
            availableSorts = DEFAULT_SORTS,
        )
    }

    override suspend fun search(
        siteId: String,
        filter: BrowseFilterState,
        page: Int,
    ): BrowsePageResult {
        ensurePluginLoaded(siteId)
        if (siteId == SAMPLE_ECHO_SITE_ID) {
            val query = filter.query.trim().ifBlank { siteId }
            return loadLocalFallback(siteId, query, page, filter.kindFilter)
        }
        val feedPage = bridge.pluginSearch(
            siteId = siteId,
            query = filter.query.trim(),
            sort = filter.sortKey,
            page = page,
        )
        val filtered = feedPage.items
            .map(SiteMediaCardModel::toBrowseCardItem)
            .filter { item -> filter.kindFilter == null || item.kind == filter.kindFilter }
        return BrowsePageResult(
            sections = emptyList(),
            items = filtered,
            page = feedPage.page,
            hasMore = feedPage.hasNext,
            availableSorts = DEFAULT_SORTS,
        )
    }

    private fun loadLocalFallback(
        siteId: String,
        query: String,
        page: Int,
        kindFilter: BrowseMediaKind?,
    ): BrowsePageResult {
        val items = queryHits(siteId = siteId, query = query, kindFilter = kindFilter)
        val sections = if (page <= 1 && items.isNotEmpty()) {
            listOf(BrowseSection(id = "recent-$siteId", title = "最近记录", items = items))
        } else {
            emptyList()
        }
        return BrowsePageResult(
            sections = sections,
            items = items,
            page = page,
            hasMore = false,
            availableSorts = DEFAULT_SORTS,
        )
    }

    override suspend fun toggleFavorite(item: BrowseCardItem, favorited: Boolean) {
        val kindKey = item.kind.name.lowercase()
        if (favorited) {
            bridge.upsertFavorite(
                FavoriteRecordModel(
                    siteId = item.siteId,
                    kind = kindKey,
                    targetId = item.id,
                    title = item.title,
                    url = item.url,
                    coverUrl = item.coverUrl,
                    addedAt = clockMs(),
                ),
            )
        } else {
            bridge.deleteFavorite(siteId = item.siteId, kind = kindKey, targetId = item.id)
        }
    }

    override suspend fun isIncognito(siteId: String): Boolean = bridge.isIncognito(siteId)

    private fun queryHits(
        siteId: String,
        query: String,
        kindFilter: BrowseMediaKind?,
    ): List<BrowseCardItem> {
        val hits = bridge.searchLibrary(query = query, limit = SEARCH_LIMIT)
        return hits
            .filter { hit -> hit.siteId == siteId }
            .map { hit -> hit.toBrowseCardItem() }
            .filter { item -> kindFilter == null || item.kind == kindFilter }
    }

    private fun LibrarySearchHitModel.toBrowseCardItem(): BrowseCardItem {
        val mediaKind = parseBrowseMediaKind(kind)
        return BrowseCardItem(
            id = targetId.ifBlank { mediaId },
            siteId = siteId,
            title = title,
            kind = mediaKind,
            subtitle = subtitle,
            url = url,
            badgeText = mediaKind.label,
            isFavorited = source == "favorite",
        )
    }

    companion object {
        private const val SAMPLE_ECHO_SITE_ID: String = "sample-echo"
        private const val SEARCH_LIMIT: Int = 60
        private val FLAGSHIP_SITE_IDS: List<String> = listOf(
            "ehentai",
            "jmcomic",
            "hanime1",
            "asmr100",
            "linovelib",
        )
        private val DEFAULT_SORTS: List<BrowseSortOption> = listOf(
            BrowseSortOption(key = BrowseFilterState.DEFAULT_SORT_KEY, label = "最新"),
            BrowseSortOption(key = "popular", label = "热门"),
            BrowseSortOption(key = "title", label = "标题"),
        )
    }
}

private fun SiteMediaCardModel.toBrowseCardItem(): BrowseCardItem {
    val mediaKind = parseBrowseMediaKind(kind)
    val dur = durationSeconds
    val pages = pageCount
    val badge = when {
        dur != null && dur > 0 -> formatDurationShort(dur)
        pages != null && pages > 0 -> "${pages}P"
        else -> mediaKind.label
    }
    return BrowseCardItem(
        id = id,
        siteId = siteId,
        title = title,
        kind = mediaKind,
        subtitle = subtitle.orEmpty(),
        coverUrl = coverUrl,
        url = url,
        badgeText = badge,
        tags = tags,
    )
}

private fun formatDurationShort(totalSeconds: Int): String {
    val mins = totalSeconds / 60
    val secs = totalSeconds % 60
    return "$mins:${secs.toString().padStart(2, '0')}"
}
