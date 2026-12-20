package com.raven.app.feature.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.component.RavenListDetailItem
import com.raven.app.core.designsystem.component.RavenListDetailLayout
import com.raven.app.core.designsystem.component.rememberRavenListDetailMetrics
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.component.RavenSegmentedTabs
import com.raven.app.core.designsystem.state.enumStateSaver
import com.raven.app.core.designsystem.theme.RavenSpacing
import kotlinx.coroutines.awaitCancellation

/** 发现页顶部双分栏：站点发现（筛选浏览）与猜你喜欢（端侧口味画像推荐）。 */
private enum class ExplorePane(val label: String) {
    DISCOVERY("站点发现"),
    FOR_YOU("猜你喜欢"),
}

private val ExplorePaneSaver = enumStateSaver(ExplorePane.entries)

@Composable
internal fun ExploreDestination(
    filters: ExploreFilterActions,
    sites: BrowseSiteActions,
    feed: ExploreFeedActions,
    media: BrowseCardActions,
    forYou: ExploreRecommendationActions,
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    recommendations: ExploreRecommendationsUiState,
    modifier: Modifier,
    actionMessage: BrowseActionMessage?,
    onDismissActionMessage: (Long) -> Unit,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    discovery: ExploreDiscoveryActions,
) {
    val overlays = key(uiState.privateFeedEpoch, uiState.accountFilterEpoch, uiState.requestedSectionSpec?.accountList) {
        rememberExploreOverlays(uiState.activeSite?.id)
    }
    var explorePane by rememberSaveable(saver = ExplorePaneSaver) { mutableStateOf(ExplorePane.DISCOVERY) }
    var showInterests by rememberSaveable { mutableStateOf(false) }
    val activeSite = uiState.activeSite
    val showResults = explorePane == ExplorePane.DISCOVERY && uiState.isBrowsing
    BackHandler(enabled = showResults, onBack = discovery.onCloseResults)
    ObserveForYouPane(explorePane == ExplorePane.FOR_YOU, forYou.onRecommendationPaneVisibility)

    Column(modifier.fillMaxSize().statusBarsPadding()) {
        // 顶栏固定在最上层（与搜索页、鸦巢一致），面板分栏与内容都在它下面。
        // 宽度取自已测量约束（与 RavenListDetailLayout 同源），平板上不会与主列表窗格的展开判断分叉。
        BoxWithConstraints {
            val barExpanded = rememberRavenListDetailMetrics().expanded
            ExploreToolbar(
                uiState, discovery, overlays, navigator, safeCoverMode, onToggleSafeCoverMode, barExpanded,
                onManageInterests = { showInterests = true },
                titleOverride = if (explorePane == ExplorePane.FOR_YOU) "发现" else null,
            )
        }
        if (!showResults) ExplorePaneSwitcher(explorePane) { explorePane = it }
        if (explorePane == ExplorePane.FOR_YOU) {
            ExploreRecommendationSection(
                recommendations, forYou.onOpenRecommendation, forYou.onRefreshRecommendations, forYou.onAdjustRecommendationTag,
                onExposed = forYou.onRecommendationExposed, onSkipped = forYou.onRecommendationSkipped,
                onBlocked = forYou.onRecommendationBlocked, onRestoreBlocked = forYou.onRestoreBlockedWorks,
            )
        } else {
            RavenListDetailLayout(compactList = true, listPane = {
                Column {
                    ExploreKindSelector(uiState, discovery)
                    ExploreSiteList(sites, uiState)
                }
            }) { expanded ->
                ExploreDiscoveryPane(
                    uiState, discovery, filters, overlays, navigator, expanded,
                    showInterests = showInterests,
                    onManageInterests = { showInterests = true },
                    onDismissInterests = { showInterests = false },
                ) {
                    ExploreDiscoveryFeed(
                        filters, feed, uiState, navigator, actionMessage, onDismissActionMessage,
                        overlays, activeSite, uiState.exploreFilterLabels(),
                    )
                }
            }
        }
    }

    ExploreSiteSwitcher(sites, uiState, safeCoverMode, onToggleSafeCoverMode, overlays, activeSite, discovery)
    key(overlays) { ExploreFilterSheetHost(filters, uiState, navigator, overlays, activeSite) }
    SiteFeedSessionScope(uiState.privateFeedEpoch) { ExploreMediaSheet(media, uiState, navigator, overlays) }
}

@Composable
private fun ExplorePaneSwitcher(selected: ExplorePane, onSelect: (ExplorePane) -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        RavenSegmentedTabs(
            items = ExplorePane.entries,
            selectedItem = selected,
            labelProvider = ExplorePane::label,
            onItemSelected = onSelect,
            modifier = Modifier.widthIn(max = 360.dp).testTag("explore_pane_tabs"),
        )
    }
}

@Composable
private fun ObserveForYouPane(visible: Boolean, onVisibilityChanged: (Boolean) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val reportVisibility by rememberUpdatedState(onVisibilityChanged)
    LaunchedEffect(lifecycle, visible) {
        if (!visible) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            reportVisibility(true)
            try {
                awaitCancellation()
            } finally {
                reportVisibility(false)
            }
        }
    }
}

@Composable
internal fun ExploreSiteList(
    sites: BrowseSiteActions,
    uiState: ExploreUiState,
) {
    val kind = uiState.effectiveMediaKind
    val orderedSites = remember(uiState.allSites, uiState.pinnedSiteIds, uiState.browsableKinds, kind) {
        val available = uiState.allSites.filter { kind in uiState.browsableKinds[it.id].orEmpty() }
        val sitesById = available.associateBy { it.id }
        val pinnedSites = uiState.pinnedSiteIds.mapNotNull(sitesById::get)
        (pinnedSites + available).distinctBy { it.id }
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("explore_site_list"),
        contentPadding = PaddingValues(
            start = RavenSpacing.Item,
            top = RavenSpacing.Item,
            end = RavenSpacing.Item,
            bottom = RavenSpacing.PageBottom + 72.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
    ) {
        item(key = "sites_title") { RavenSectionHeader(title = "${kind.displayLabel()}站点") }
        items(orderedSites, key = { it.id.value }) { site ->
            RavenListDetailItem(
                label = site.displayName,
                selected = site.id == uiState.activeSite?.id,
                onClick = { sites.onSelectSite(site.id) },
            )
        }
    }
}
