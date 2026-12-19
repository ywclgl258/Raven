package com.raven.app.shared.browse.data

import com.raven.app.shared.bridge.FavoriteRecordModel
import com.raven.app.shared.bridge.LibrarySearchHitModel
import com.raven.app.shared.bridge.RavenCoreBridge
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
) : BrowseGateway {

    override suspend fun listActiveSites(): List<BrowseSiteTab> =
        bridge.listPlugins().map { plugin ->
            BrowseSiteTab(
                id = plugin.id,
                name = plugin.name,
                primaryKind = parseBrowseMediaKind(plugin.primaryKind),
                version = plugin.version,
                isIncognito = bridge.isIncognito(plugin.id),
            )
        }

    override suspend fun loadHome(siteId: String, page: Int): BrowsePageResult {
        val items = queryHits(siteId = siteId, query = siteId, kindFilter = null)
        val sections = if (items.isEmpty()) {
            emptyList()
        } else {
            listOf(BrowseSection(id = "recent-$siteId", title = "最近记录", items = items))
        }
        return BrowsePageResult(
            sections = sections,
            items = items,
            page = page,
            hasMore = false,
            availableSorts = DEFAULT_SORTS,
        )
    }

    override suspend fun search(
        siteId: String,
        filter: BrowseFilterState,
        page: Int,
    ): BrowsePageResult {
        val query = filter.query.trim().ifBlank { siteId }
        val items = queryHits(siteId = siteId, query = query, kindFilter = filter.kindFilter)
        return BrowsePageResult(
            sections = emptyList(),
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
        private const val SEARCH_LIMIT: Int = 60
        private val DEFAULT_SORTS: List<BrowseSortOption> = listOf(
            BrowseSortOption(key = BrowseFilterState.DEFAULT_SORT_KEY, label = "最新"),
            BrowseSortOption(key = "popular", label = "热门"),
            BrowseSortOption(key = "title", label = "标题"),
        )
    }
}
