package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBackAction
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenLanguageBar
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopBarStyle
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedTopBar(
    uiState: SiteFeedUiState,
    navigator: BrowseNavigator,
    onToggleSubscribe: () -> Unit,
    onFilter: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenTopBar(
        title = uiState.title,
        subtitle = uiState.subtitle,
        navigationIcon = {
            RavenBackAction(
                onClick = navigator::navigateBack,
                modifier = Modifier.testTag("site_feed_back_button"),
            )
        },
        actions = {
            val crossSiteQuery = uiState.crossSiteSearchQuery
            if (!crossSiteQuery.isNullOrBlank()) {
                RavenIconButton(
                    onClick = {
                        navigator.openSearch(
                            initialQuery = crossSiteQuery,
                            crossSite = true,
                            sourceSiteId = uiState.site?.id,
                        )
                    },
                    modifier = Modifier.testTag("site_feed_cross_site_search_button"),
                    contentDescription = "跨站搜索",
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.TravelExplore,
                        contentDescription = null,
                        tint = colors.inkPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            if (uiState.items.isNotEmpty()) {
                RavenIconButton(onClick = onFilter, contentDescription = "筛选已加载内容") {
                    Icon(RavenIcons.Outlined.Tune, contentDescription = null, tint = colors.inkPrimary, modifier = Modifier.size(22.dp))
                }
            }
            if (uiState.canSubscribe) {
                RavenIconButton(
                    onClick = onToggleSubscribe,
                    modifier = Modifier.testTag("site_feed_subscribe_button"),
                    contentDescription = if (uiState.isSubscribed) "取消订阅" else "订阅此标签",
                ) {
                    Icon(
                        imageVector = if (uiState.isSubscribed) {
                            RavenIcons.Filled.NotificationsActive
                        } else {
                            RavenIcons.Outlined.NotificationsNone
                        },
                        contentDescription = null,
                        tint = if (uiState.isSubscribed) colors.crimson else colors.inkPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        },
        style = RavenTopBarStyle(
            frosted = true,
            showBottomHairline = !uiState.supportsLanguageFilter && uiState.availableSorts.size <= 1,
        ),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedFilters(
    uiState: SiteFeedUiState,
    onSelectSort: (FeedSort) -> Unit,
    onSelectLanguage: (ComicLanguage) -> Unit,
    onSelectSection: (String) -> Unit = {},
) {
    val colors = LocalRavenColors.current
    if (uiState.supportsLanguageFilter) {
        RavenLanguageBar(
            selected = uiState.comicLanguage,
            onSelected = onSelectLanguage,
            showBottomHairline = uiState.availableSorts.size <= 1,
        )
    }

    if (uiState.tabs) {
        RavenFilterChipRow(
            items = uiState.refinements,
            selectedItem = uiState.refinements.firstOrNull { it.id == uiState.selectedSection },
            labelProvider = { it.title },
            onItemSelected = { onSelectSection(it.id) },
            keyProvider = { it.id },
            contentPadding = PaddingValues(horizontal = 16.dp),
        )
    } else if (uiState.refinements.isNotEmpty()) {
        FeedRefinements(uiState, onSelectSection, onSelectSort)
    }
    if (uiState.availableSorts.size > 1 && !uiState.sortIndependent) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
        ) {
            RavenFilterChipRow(
                items = uiState.availableSorts,
                selectedItem = if (uiState.selectedSort == FeedSort.DEFAULT) {
                    uiState.availableSorts.firstOrNull()
                } else {
                    uiState.selectedSort
                },
                labelProvider = { it.displayLabel() },
                onItemSelected = onSelectSort,
                keyProvider = { it.name },
                contentPadding = PaddingValues(horizontal = 16.dp),
            )
        }
        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
    }
}

@Composable
private fun FeedRefinements(
    state: SiteFeedUiState,
    onSelectSection: (String) -> Unit,
    onSelectSort: (FeedSort) -> Unit,
) {
    val current = state.refinements.firstOrNull { it.id == state.selectedSection }
    val ordered = remember(state.refinements, current) { state.refinements.sortedByDescending { it == current } }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.sortIndependent) {
            val newest = state.selectedSort == FeedSort.NEWEST
            item(key = "refine_sort_newest", contentType = "feed_refinement_chip") {
                RavenFilterChip(
                    label = if (newest) "最新 ×" else "最新",
                    selected = newest,
                    onClick = { onSelectSort(if (newest) FeedSort.DEFAULT else FeedSort.NEWEST) },
                )
            }
        }
        items(ordered, key = { it.id }, contentType = { "feed_refinement_chip" }) { option ->
            val selected = option == current
            val hint = if (selected) " ×" else if (current == null) "" else " · 替换"
            RavenFilterChip(
                label = "${option.groupTitle} · ${option.title}$hint",
                selected = selected,
                onClick = { onSelectSection(option.id) },
                modifier = Modifier.testTag("feed_refine_${option.id}"),
            )
        }
    }
}
