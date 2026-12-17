package com.raven.app.feature.library

import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.entity.FavoriteFolderEntity
import com.raven.app.core.database.entity.FavoriteFolderItemEntity
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.FavoriteFolderRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.MediaAuthorOverrideRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.MediaTagOverrideRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine

internal data class FavoritesControls(
    val searchQuery: String = "",
    val siteFilter: SiteId? = null,
    val groupMode: FavoriteGroupMode = FavoriteGroupMode.NONE,
    val collapsedKeys: Set<String> = emptySet(),
    val selectionMode: Boolean = false,
    val selectedKeys: Set<String> = emptySet(),
)

private data class FavoritesCoreInputs(
    val favoriteItems: List<FavoriteItem>,
    val shelfList: List<ShelfWithSummary>,
    val folderEntities: List<FavoriteFolderEntity>,
    val memberships: List<FavoriteFolderItemEntity>,
    val ctrl: FavoritesControls,
)

private data class FavoritesMetaInputs(
    val cachedTags: Map<String, List<TagRef>>,
    val siteAuthors: Map<String, List<TagRef>>,
    val overrideMap: Map<String, List<TagRef>>,
    val tagOverrideMap: Map<String, List<TagRef>>,
)

/** Builds the favorites UI state from repository flows + local controls. */
internal fun observeFavoritesState(
    policy: PrivateLibraryVisibility?,
    favorites: FavoriteRepository,
    shelves: ShelfRepository,
    folders: FavoriteFolderRepository,
    tags: MediaTagCacheRepository,
    overrides: MediaAuthorOverrideRepository,
    tagOverrides: MediaTagOverrideRepository,
    registry: SiteRegistry,
    controls: MutableStateFlow<FavoritesControls>,
): Flow<FavoritesUiState> {
    val coreFlow = combine(
        favorites.observeMediaFavorites(),
        shelves.observeShelvesWithSummary(),
        folders.observeFolders(),
        folders.observeMemberships(),
        controls,
    ) { favoriteItems, shelfList, folderEntities, memberships, ctrl ->
        FavoritesCoreInputs(favoriteItems, shelfList, folderEntities, memberships, ctrl)
    }
    val metaFlow = combine(
        tags.observeAllTags(),
        tags.observeAllAuthors(),
        overrides.observeAll(),
        tagOverrides.observeAll(),
    ) { cachedTags, siteAuthors, overrideMap, tagOverrideMap ->
        FavoritesMetaInputs(cachedTags, siteAuthors, overrideMap, tagOverrideMap)
    }
    return combine(coreFlow, metaFlow) { core, meta ->
        val (favoriteItems, shelfList, folderEntities, memberships, ctrl) = core
        val (cachedTags, siteAuthors, overrideMap, tagOverrideMap) = meta

    val allFavorites = favoriteItems.filter { policy?.allowsMedia(it.siteId, it.targetId) != false }
    val query = ctrl.searchQuery.trim().lowercase()
    val filtered = allFavorites.filter { fav ->
        val matchesSite = ctrl.siteFilter == null || fav.siteId == ctrl.siteFilter
        matchesSite && (query.isEmpty() ||
            favoriteSearchText(
                fav, cachedTags, tagOverrideMap, overrideMap, siteAuthors,
                registry.displayNameFor(fav.siteId),
            ).contains(query))
    }
    val foldersByKey = memberships.groupBy({ "${it.siteId}:${it.kind.name}:${it.targetId}" }, { it.folderId })
        .mapValues { it.value.toSet() }
    val folderSummaries = folderEntities.map { f ->
        FavoriteFolderSummary(f.id, f.name, f.position, filtered.count { f.id in foldersByKey[it.compositeKey].orEmpty() })
    }
    val tagIndex = buildFavoriteTagIndex(filtered, cachedTags, tagOverrideMap, siteAuthors, overrideMap)
    val sections = buildFavoriteSections(
        items = filtered, groupMode = ctrl.groupMode, folders = folderSummaries, foldersByKey = foldersByKey,
        tagIndex = tagIndex, authorOverrides = overrideMap, siteAuthors = siteAuthors,
        siteRegistry = registry, collapsedKeys = ctrl.collapsedKeys,
    )
    val validKeys = filtered.mapTo(mutableSetOf()) { it.compositeKey }
    FavoritesUiState(
        searchQuery = ctrl.searchQuery,
        siteFilter = ctrl.siteFilter,
        groupMode = ctrl.groupMode,
        totalCount = allFavorites.size,
        items = filtered,
        sections = sections,
        folders = folderSummaries,
        foldersByKey = foldersByKey,
        effectiveAuthors = filtered.associate { it.compositeKey to effectiveAuthorLabels(it, overrideMap, siteAuthors) },
        tagsByKey = tagIndex.tagsByKey,
        tagOptions = tagIndex.options,
        siteOptions = registry.buildSiteFilterOptions(allFavorites.map { it.siteId }),
        siteLabels = allFavorites.associate { it.siteId to registry.displayNameFor(it.siteId) },
        shelves = shelfList,
        selectionMode = ctrl.selectionMode,
        selectedKeys = ctrl.selectedKeys.intersect(validKeys),
        visibility = policy,
    )
    }
}
