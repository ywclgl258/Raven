package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.raven.app.core.designsystem.component.RavenFeatureTutorialDialog
import com.raven.app.core.designsystem.component.RavenTutorialStep
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.state.enumListStateSaver
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin

internal enum class SearchOverlay { Sites, OpenLink, Sort, Advanced, DateRange, SaveSearch, Sources, Filters }

internal class SearchOverlays(private val shown: MutableState<List<SearchOverlay>>) {
    var actionTargetItem by mutableStateOf<MediaItem?>(null)
    operator fun contains(sheet: SearchOverlay): Boolean = sheet in shown.value
    fun open(sheet: SearchOverlay) { if (sheet !in this) shown.value += sheet }
    fun close(sheet: SearchOverlay) { shown.value -= sheet }
}

@Composable
internal fun rememberSearchOverlays(): SearchOverlays {
    val shown = rememberSaveable(saver = enumListStateSaver(SearchOverlay.entries)) { mutableStateOf(emptyList()) }
    return remember { SearchOverlays(shown) }
}

@Composable
internal fun SearchSaveSheet(
    saved: SavedSearchActions,
    uiState: SearchUiState,
    overlays: SearchOverlays,
    activeSite: SiteDescriptor?,
) {
    if (SearchOverlay.SaveSearch in overlays) {
        val suggested = uiState.query.trim().ifBlank {
            "${activeSite?.shortName ?: "Raven"} 高级筛选"
        }
        val summary = if (uiState.mode == SearchMode.CROSS_SITE) {
            "跨站搜索 · ${uiState.selectedCrossSiteIds.size} 个站点 · ${uiState.sort.displayLabel()}"
        } else {
            "${activeSite?.displayName ?: "当前站点"} · ${uiState.scope.displayLabel()} · ${uiState.sort.displayLabel()}"
        }
        SaveSearchSheet(
            suggestedName = suggested,
            summary = summary,
            onSave = saved.onSaveSearch,
            onDismiss = { overlays.close(SearchOverlay.SaveSearch) },
        )
    }
}

@Composable
internal fun SearchMediaSheet(
    queryActions: SearchQueryActions,
    media: BrowseCardActions,
    uiState: SearchUiState,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
    overlays: SearchOverlays,
) {
    val target = overlays.actionTargetItem
    BrowseMediaSheet(
        media = media,
        target = target,
        site = target?.let { pluginResolver(it.siteId)?.descriptor },
        navigator = navigator,
        watchLaterKeys = uiState.watchLaterKeys,
        onDismiss = { overlays.actionTargetItem = null },
        onOpen = { navigator.openSearchResultItem(pluginResolver(it.siteId), it) },
        onSearchSimilar = { slug ->
            queryActions.onQueryChange(slug)
            queryActions.onSubmitSearch()
        },
    )
}

@Composable
internal fun SearchTutorial(
    uiState: SearchUiState,
    onCompleteSearchTutorial: () -> Unit,
    onSkipAllTutorials: () -> Unit,
) {
    if (uiState.showSearchTutorial) {
        RavenFeatureTutorialDialog(
            featureTitle = "搜索与筛选导览",
            steps = listOf(
                RavenTutorialStep(
                    badge = "单站 / 跨站搜索",
                    title = "支持中文标签联想与跨站聚合",
                    description = "输入中文或英文关键词会自动匹配标签词典；切到「跨站」可一次在多个站点并行检索，并按站点筛选结果。",
                    icon = RavenIcons.Outlined.Search,
                ),
                RavenTutorialStep(
                    badge = "高级筛选与保存",
                    title = "支持排序、日期筛选与保存搜索",
                    description = "搜索栏下方可调整排序、发布时间与高级条件；满意的搜索组合可直接保存，随时回访或追踪新内容。",
                    icon = RavenIcons.Outlined.DateRange,
                ),
            ),
            onComplete = onCompleteSearchTutorial,
            onSkipAll = onSkipAllTutorials,
        )
    }
}

@Composable
internal fun SearchSiteSwitcher(
    sites: SearchSiteActions,
    uiState: SearchUiState,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    overlays: SearchOverlays,
    activeSite: SiteDescriptor?,
) {
    if (SearchOverlay.Sites in overlays && activeSite != null) {
        SiteSwitcherSheet(
            scopeDescription = "仅切换当前单站搜索的站点",
            state = SiteSwitcherState(
                sites = uiState.allSites,
                activeSiteId = activeSite.id,
                pinnedSiteIds = uiState.pinnedSiteIds,
                siteOpenCounts = uiState.siteOpenCounts,
                startupDefaultSiteId = uiState.startupDefaultSiteId,
                dynamicSiteSorting = uiState.dynamicSiteSorting,
                safeCoverMode = safeCoverMode,
            ),
            actions = SiteSwitcherActions(
                onSelectSite = sites.onSelectActiveSite,
                onTogglePinSite = sites.onTogglePinSite,
                onSelectStartupDefaultSite = sites.onSelectStartupDefaultSite,
                onDynamicSiteSortingChange = sites.onSetDynamicSiteSorting,
                onReorderPinnedSites = sites.onReorderPinnedSites,
                onToggleSafeCoverMode = onToggleSafeCoverMode,
            ),
            onDismissRequest = { overlays.close(SearchOverlay.Sites) },
        )
    }
}

@Composable
internal fun SearchLinkSheet(
    onResolveLinkText: (String) -> OpenLinkPreview?,
    onOpenResolvedLink: (OpenLinkPreview) -> Unit,
    overlays: SearchOverlays,
) {
    if (SearchOverlay.OpenLink in overlays) {
        OpenFromLinkBottomSheet(
            onResolveLink = onResolveLinkText,
            onOpenResolved = { preview ->
                overlays.close(SearchOverlay.OpenLink)
                onOpenResolvedLink(preview)
            },
            onDismiss = { overlays.close(SearchOverlay.OpenLink) },
        )
    }
}

@Composable
internal fun SearchFilterSheets(
    queryActions: SearchQueryActions,
    sites: SearchSiteActions,
    uiState: SearchUiState,
    overlays: SearchOverlays,
    activeSite: SiteDescriptor?,
) {
    if (SearchOverlay.Filters in overlays) {
        CompactSearchFiltersSheet(
            uiState, queryActions, activeSite,
            onOpenEditor = {
                overlays.close(SearchOverlay.Filters)
                overlays.open(it)
            },
            onDismiss = { overlays.close(SearchOverlay.Filters) },
        )
    }

    if (SearchOverlay.Advanced in overlays && uiState.mode == SearchMode.SINGLE_SITE &&
        uiState.hasAdvancedFilterSupport && activeSite != null
    ) {
        AdvancedSearchFilterSheet(
            site = activeSite,
            supportedFilters = uiState.supportedFilters,
            supportsExcludeTags = uiState.supportsExcludeTags,
            supportsLanguageFilter = uiState.supportsLanguageFilter,
            initialFilters = uiState.advancedFilters,
            initialLanguage = uiState.comicLanguage,
            onApply = queryActions.onApplyAdvancedFilters,
            onReset = queryActions.onResetAdvancedFilters,
            onDismiss = { overlays.close(SearchOverlay.Advanced) },
        )
    }

    if (SearchOverlay.Sources in overlays) {
        CrossSiteSourceSheet(
            sites = uiState.searchableSites,
            selectedIds = uiState.selectedCrossSiteIds,
            onApply = { ids ->
                sites.onApplyCrossSites(ids)
                overlays.close(SearchOverlay.Sources)
            },
            onDismiss = { overlays.close(SearchOverlay.Sources) },
        )
    }

    if (SearchOverlay.DateRange in overlays) {
        SearchDateRangeSheet(
            initialFrom = uiState.advancedFilters.publishedFrom,
            initialTo = uiState.advancedFilters.publishedTo,
            onApply = queryActions.onApplyDateRange,
            onDismiss = { overlays.close(SearchOverlay.DateRange) },
        )
    }

    if (SearchOverlay.Sort in overlays) {
        SearchSortPickerSheet(
            mode = uiState.mode,
            activeSiteName = activeSite?.displayName,
            selectedSort = uiState.sort,
            nativeSorts = uiState.nativeSorts,
            localSorts = uiState.localSorts,
            activeSitePrimaryKind = activeSite?.primaryKind,
            onSelectSort = { sort ->
                queryActions.onSelectSort(sort)
                overlays.close(SearchOverlay.Sort)
            },
            onDismiss = { overlays.close(SearchOverlay.Sort) },
        )
    }
}

internal val AdvancedSearchFilters.hasDateFilter: Boolean
    get() = !publishedFrom.isNullOrBlank() || !publishedTo.isNullOrBlank()

internal val AdvancedSearchFilters.dateChipLabel: String
    get() {
        if (!hasDateFilter) return "日期"
        val from = publishedFrom.orEmpty().ifBlank { "更早" }
        val to = publishedTo.orEmpty().ifBlank { "今天" }
        return "$from ~ $to"
    }
