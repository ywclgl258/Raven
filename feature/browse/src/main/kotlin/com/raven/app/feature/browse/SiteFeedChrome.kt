package com.raven.app.feature.browse

import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import com.raven.app.core.designsystem.component.RavenFilterChip
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBackAction
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenLanguageBar
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopBarStyle
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind

private val albumLabels = listOf("图片", "视频", "含视频")
private const val ALL_LOADED = "全部已加载"

// Keep the original cards and suspend pagination while filtering a single listing.
@Composable
internal fun LoadedMediaFilter(state: SiteFeedUiState): SiteFeedUiState {
    val kinds = state.site?.supportedKinds.orEmpty()
    if (MediaKind.PHOTO !in kinds || MediaKind.VIDEO !in kinds) return state
    val choices = remember(state.items) {
        val present = state.items.mapNotNullTo(mutableSetOf()) { it.extra["badge"] }
        albumLabels.filter { it in present }
    }
    if (choices.size < 2) return state
    val selected = rememberSaveable { mutableStateOf(ALL_LOADED) }
    val current = selected.value.takeIf { it in choices } ?: ALL_LOADED
    RavenFilterChipRow(
        items = listOf(ALL_LOADED) + choices,
        selectedItem = current,
        labelProvider = { it },
        onItemSelected = { selected.value = it },
        keyProvider = { it },
        contentPadding = PaddingValues(horizontal = 16.dp),
    )
    if (current == ALL_LOADED) return state
    val filtered = remember(state.items, current) { state.items.filter { it.extra["badge"] == current } }
    return state.copy(items = filtered, hasMore = false, paginationErrorMessage = null, isLoadingMore = false)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedTopBar(
    uiState: SiteFeedUiState,
    navigator: BrowseNavigator,
    onToggleSubscribe: () -> Unit,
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
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.sortIndependent) {
            val newest = state.selectedSort == FeedSort.NEWEST
            item {
                RavenFilterChip(
                    label = if (newest) "最新 ×" else "最新",
                    selected = newest,
                    onClick = { onSelectSort(if (newest) FeedSort.DEFAULT else FeedSort.NEWEST) },
                )
            }
        }
        val ordered = state.refinements.sortedByDescending { it == current }
        items(ordered, key = { it.id }) { option ->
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
