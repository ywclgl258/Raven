package com.raven.app.feature.browse

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.state.enumStateSaver
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

internal val ExploreUiState.accountFiltersLocked: Boolean
    get() = accountFilterEpoch != null && authGateRequired

internal enum class ExploreSheetKind {
    NONE,
    CATEGORY,
    SORT,
    LANGUAGE,
    ADVANCED,
    DATE,
    DIRECTORY,
}

internal class ExploreOverlays(switcher: MutableState<Boolean>, sheet: MutableState<ExploreSheetKind>) {
    var showSiteSwitcher by switcher
    var activeSheet by sheet
    var actionTargetItem by mutableStateOf<MediaItem?>(null)
}

@Composable
internal fun rememberExploreOverlays(siteId: SiteId?): ExploreOverlays {
    val switcher = rememberSaveable { mutableStateOf(false) }
    val sheet = rememberSaveable(siteId?.value, saver = enumStateSaver(ExploreSheetKind.entries)) {
        mutableStateOf(ExploreSheetKind.NONE)
    }
    return remember(siteId) { ExploreOverlays(switcher, sheet) }
}

@Composable
internal fun ExploreSiteSwitcher(
    sites: BrowseSiteActions,
    uiState: ExploreUiState,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    overlays: ExploreOverlays,
    activeSite: SiteDescriptor?,
    discovery: ExploreDiscoveryActions,
) {
    if (overlays.showSiteSwitcher && activeSite != null) {
        SiteSwitcherSheet(
            scopeDescription = "发现 · ${uiState.effectiveMediaKind.displayLabel()}站点",
            scopeSelector = { ExploreKindSelector(uiState, discovery) },
            state = SiteSwitcherState(
                sites = uiState.allSites.filter { uiState.effectiveMediaKind in uiState.browsableKinds[it.id].orEmpty() },
                activeSiteId = activeSite.id,
                pinnedSiteIds = uiState.pinnedSiteIds,
                siteOpenCounts = uiState.siteOpenCounts,
                startupDefaultSiteId = uiState.startupDefaultSiteId,
                dynamicSiteSorting = uiState.dynamicSiteSorting,
                safeCoverMode = safeCoverMode,
            ),
            actions = SiteSwitcherActions(
                onSelectSite = sites.onSelectSite,
                onTogglePinSite = sites.onTogglePinSite,
                onSelectStartupDefaultSite = sites.onSelectStartupDefaultSite,
                onDynamicSiteSortingChange = sites.onSetDynamicSiteSorting,
                onReorderPinnedSites = sites.onReorderPinnedSites,
                onToggleSafeCoverMode = onToggleSafeCoverMode,
                onWarmCandidateSites = sites.onWarmCandidateSites,
            ),
            onDismissRequest = { overlays.showSiteSwitcher = false },
        )
    }
}

@Composable
internal fun ExploreMediaSheet(
    media: BrowseCardActions,
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    overlays: ExploreOverlays,
) {
    val target = overlays.actionTargetItem
    BrowseMediaSheet(
        media = media,
        target = target,
        site = uiState.activeSite,
        navigator = navigator,
        watchLaterKeys = uiState.watchLaterKeys,
        onDismiss = { overlays.actionTargetItem = null },
        onOpen = { navigator.openFeedMedia(it, uiState.watchLaterFeed) },
        onSearchSimilar = { slug -> navigator.openSearch(initialQuery = slug, sourceSiteId = target?.siteId) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExploreDirectoryPicker(
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    overlays: ExploreOverlays,
    activeSite: SiteDescriptor?,
) {
    if (activeSite != null) {
        RavenBottomSheet(
            onDismissRequest = { overlays.activeSheet = ExploreSheetKind.NONE },
            title = "目录索引",
            subtitle = "浏览 ${activeSite.displayName} 的分类、标签、作者与角色目录",
        ) {
            RavenGroupedSection {
                uiState.directorySections.forEachIndexed { idx, spec ->
                    if (idx > 0) RavenGroupedDivider()
                    RavenGroupedRow(
                        title = spec.title,
                        subtitle = spec.subtitle.ifBlank { null },
                        showChevron = true,
                        onClick = {
                            overlays.activeSheet = ExploreSheetKind.NONE
                            navigator.openSiteDirectory(activeSite.id, spec.id)
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun ExploreFilterSheetHost(
    filters: ExploreFilterActions,
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    overlays: ExploreOverlays,
    activeSite: SiteDescriptor?,
) {
    val sheet = overlays.activeSheet
    if (uiState.accountFiltersLocked && (sheet == ExploreSheetKind.ADVANCED || sheet == ExploreSheetKind.DATE)) {
        SideEffect { overlays.activeSheet = ExploreSheetKind.NONE }
        return
    }
    when (sheet) {
        ExploreSheetKind.CATEGORY -> ExploreCategorySheet(
            uiState = uiState,
            siteDisplayName = activeSite?.displayName,
            onSelectSection = filters.onSelectSection,
            onDismiss = { overlays.activeSheet = ExploreSheetKind.NONE },
        )
        ExploreSheetKind.SORT -> ExploreSortSheet(
            uiState = uiState,
            onSelectSort = filters.onSelectSort,
            onDismiss = { overlays.activeSheet = ExploreSheetKind.NONE },
        )
        ExploreSheetKind.LANGUAGE -> ExploreLanguageSheet(
            uiState = uiState,
            onSelectLanguage = filters.onSelectLanguage,
            onDismiss = { overlays.activeSheet = ExploreSheetKind.NONE },
        )
        ExploreSheetKind.ADVANCED -> {
            if (activeSite != null) {
                AdvancedSearchFilterSheet(
                    site = activeSite,
                    supportedFilters = uiState.supportedFilters,
                    supportsExcludeTags = false,
                    supportsLanguageFilter = uiState.supportsLanguageFilter,
                    initialFilters = if (uiState.isBrowsing) uiState.filter.advancedFilters else AdvancedSearchFilters(),
                    initialLanguage = if (uiState.isBrowsing) uiState.filter.language else ComicLanguage.ALL,
                    onApply = filters.onApplyAdvancedFilters,
                    onReset = filters.onResetAdvancedFilters,
                    onDismiss = { overlays.activeSheet = ExploreSheetKind.NONE },
                )
            }
        }
        ExploreSheetKind.DATE -> {
            SearchDateRangeSheet(
                initialFrom = uiState.filter.advancedFilters.publishedFrom.takeIf { uiState.isBrowsing },
                initialTo = uiState.filter.advancedFilters.publishedTo.takeIf { uiState.isBrowsing },
                onApply = filters.onApplyDateRange,
                onDismiss = { overlays.activeSheet = ExploreSheetKind.NONE },
            )
        }
        ExploreSheetKind.DIRECTORY -> {
            ExploreDirectoryPicker(uiState, navigator, overlays, activeSite)
        }
        ExploreSheetKind.NONE -> Unit
    }
}
