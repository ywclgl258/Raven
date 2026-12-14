package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.component.ravenHorizontalEdgeFade
import com.raven.app.core.model.SiteSectionSpec

@Composable
internal fun ExploreDiscoveryPane(
    state: ExploreUiState,
    actions: ExploreDiscoveryActions,
    filters: ExploreFilterActions,
    overlays: ExploreOverlays,
    navigator: BrowseNavigator,
    expanded: Boolean,
    showInterests: Boolean,
    onManageInterests: () -> Unit,
    onDismissInterests: () -> Unit,
    results: @Composable () -> Unit,
) {
    val landingState = rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize()) {
        if (!expanded && !state.isBrowsing) ExploreKindSelector(state, actions)
        if (state.isBrowsing) results() else landingState.SaveableStateProvider("landing") {
            ExploreLanding(state, actions, filters, overlays, navigator, onManageInterests)
        }
    }
    if (showInterests && (state.interests.canChoose || state.interests.selection != null)) {
        ExploreInterestSheet(state, actions, onDismiss = onDismissInterests)
    }
}

@Composable
private fun ExploreLanding(
    state: ExploreUiState,
    actions: ExploreDiscoveryActions,
    filters: ExploreFilterActions,
    overlays: ExploreOverlays,
    navigator: BrowseNavigator,
    onManageInterests: () -> Unit,
) {
    val site = state.activeSite
    Column(Modifier.fillMaxSize().testTag("browse_explore_screen")) {
        if (site != null) key(site.id, state.effectiveMediaKind) {
            val scrollState = rememberLazyListState()
            RavenReselectScrollEffect(scrollState)
            LazyColumn(
                state = scrollState,
                contentPadding = PaddingValues(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.interests.cards.isNotEmpty()) interestShelf(state, navigator, onManageInterests)
                if (state.directorySections.isNotEmpty()) item(key = "directories") {
                    DiscoveryDirectories(state.directorySections) { navigator.openSiteDirectory(site.id, it.id) }
                }
                if (state.canBrowseFeed) item(key = "feeds") {
                    val action = if (state.supportsAdvancedFilters) ExploreSheetKind.ADVANCED else ExploreSheetKind.DATE
                    DiscoveryChannels(state, { filters.onSelectSection(it) }, actions.onOpenResults) {
                        overlays.activeSheet = action
                    }
                }
                if (state.interests.cards.isEmpty()) interestShelf(state, navigator, onManageInterests)
            }
        } else {
            BrowseSiteAvailability(state.isLoading, navigator::openSettings)
        }
    }
}

private fun LazyListScope.interestShelf(state: ExploreUiState, navigator: BrowseNavigator, onManage: () -> Unit) {
    if (state.interests.canChoose || state.interests.selection != null) {
        item(key = "interests") { ExploreInterestShelf(state.interests, navigator, onManage) }
    }
}

@Composable
internal fun ExploreKindSelector(state: ExploreUiState, actions: ExploreDiscoveryActions) {
    val selected = state.mediaKinds.indexOf(state.effectiveMediaKind).coerceAtLeast(0)
    val kinds = rememberLazyListState(initialFirstVisibleItemIndex = selected)
    LazyRow(
        state = kinds,
        modifier = Modifier.ravenHorizontalEdgeFade(listState = kinds),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(state.mediaKinds, key = { it.name }) { kind ->
            RavenFilterChip(
                label = kind.displayLabel(), selected = kind == state.effectiveMediaKind,
                onClick = { actions.onSelectKind(kind) }, modifier = Modifier.testTag("explore_kind_${kind.name}"),
            )
        }
    }
}

@Composable
private fun DiscoveryDirectories(entries: List<SiteSectionSpec>, onOpen: (SiteSectionSpec) -> Unit) {
    Column {
        RavenSectionHeader(title = "目录索引")
        val directories = rememberLazyListState()
        LazyRow(
            state = directories,
            modifier = Modifier.ravenHorizontalEdgeFade(listState = directories),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(entries, key = { it.id }) { section ->
                RavenFilterChip(
                    label = section.title, selected = false, leadingIcon = section.channelIcon(section.requiresAuth),
                    onClick = { onOpen(section) }, modifier = Modifier.testTag("explore_channel_${section.channelKey}"),
                )
            }
        }
    }
}

@Composable
private fun DiscoveryChannels(
    state: ExploreUiState,
    onOpen: (SiteSectionSpec) -> Unit,
    onBrowseAll: () -> Unit,
    onFilter: () -> Unit,
) {
    Column {
        RavenSectionHeader(title = "分类与栏目", actionLabel = "筛选作品", onActionClick = onFilter)
        RavenGroupedSection(modifier = Modifier.padding(horizontal = 16.dp)) {
            val entries = state.availableSections
            if (entries.isEmpty()) RavenGroupedRow("浏览作品", showChevron = true, onClick = onBrowseAll)
            entries.forEachIndexed { index, spec ->
                val locked = if (spec.accountList != null) state.channelAccess.isLocked(spec) else spec.requiresAuth
                SiteChannelRow(spec, index, locked, "explore_channel_", title = spec.channelLabel, onOpen = onOpen)
            }
        }
    }
}
