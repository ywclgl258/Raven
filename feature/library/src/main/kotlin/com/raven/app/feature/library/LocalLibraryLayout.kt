package com.raven.app.feature.library

import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.ravenSilkAmbientCanvas
import com.raven.app.core.designsystem.theme.tabular
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBackAction
import com.raven.app.core.designsystem.component.RavenExpandableSearchTopBar
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSearchTopBarState
import com.raven.app.core.designsystem.component.RavenSearchTopBarStyle
import com.raven.app.core.designsystem.component.ravenDismissImeOnScroll
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun LocalLibraryLayout(
    uiState: LocalLibraryUiState,
    actions: LocalLibraryActions,
    navigator: LibraryNavigator,
    embedded: Boolean,
    scrollFractionProvider: () -> Float,
    modifier: Modifier,
    content: @Composable (Dp, Modifier) -> Unit,
) {
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    val effectiveSearchExpanded = searchExpanded || uiState.searchQuery.isNotEmpty()
    val capacitySummary = buildString {
        if (uiState.totalCount > 0) append("${uiState.totalCount} 项 · 已用 ${RavenFormatters.formatByteSize(uiState.totalBytes)}")
        uiState.availableBytes?.let { available ->
            if (isNotEmpty()) append(" · ")
            append("设备可用 ${RavenFormatters.formatByteSize(available)}")
        }
    }
    val pageModifier = modifier
        .fillMaxSize()
        .then(if (embedded) Modifier else Modifier.ravenSilkAmbientCanvas())
        .ravenDismissImeOnScroll()
        .testTag("local_library_screen")
    if (!embedded) {
        val density = LocalDensity.current
        var topBarHeightPx by remember { mutableIntStateOf(0) }
        val fallbackTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp
        val gridTopPadding = if (topBarHeightPx > 0) {
            with(density) { topBarHeightPx.toDp() } + 8.dp
        } else {
            fallbackTopPadding
        }
        val topBarFrostedFractionProvider: () -> Float = remember(effectiveSearchExpanded, scrollFractionProvider) {
            { if (effectiveSearchExpanded) 1f else scrollFractionProvider() }
        }
        Box(modifier = pageModifier) {
            content(gridTopPadding, Modifier.fillMaxSize())
            LocalLibraryStandaloneTopBar(
                capacitySummary = capacitySummary,
                uiState = uiState,
                actions = actions,
                navigator = navigator,
                searchExpanded = effectiveSearchExpanded,
                onSearchExpandedChange = { searchExpanded = it },
                frostedFractionProvider = topBarFrostedFractionProvider,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .onSizeChanged { topBarHeightPx = it.height },
            )
        }
    } else {
        Column(modifier = pageModifier) {
            LocalLibraryEmbeddedHeader(
                capacitySummary = capacitySummary,
                uiState = uiState,
                searchExpanded = effectiveSearchExpanded,
                onSearchExpandedChange = { searchExpanded = it },
                onSearchQueryChange = actions.filters.updateSearchQuery,
                onToggleSelectionMode = actions.selection.toggleSelectionMode,
            )
            content(4.dp, Modifier.weight(1f).fillMaxWidth())
        }
    }
}

@Composable
private fun LocalLibraryStandaloneTopBar(
    capacitySummary: String,
    uiState: LocalLibraryUiState,
    actions: LocalLibraryActions,
    navigator: LibraryNavigator,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    frostedFractionProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    RavenExpandableSearchTopBar(
        state = RavenSearchTopBarState(
            title = "本地库管理",
            subtitle = capacitySummary,
            searchQuery = uiState.searchQuery,
            onSearchQueryChange = actions.filters.updateSearchQuery,
            searchExpanded = searchExpanded,
            onSearchExpandedChange = onSearchExpandedChange,
            searchPlaceholder = "搜索漫画、视频或小说",
            searchButtonTestTag = "local_library_search_button",
        ),
        style = RavenSearchTopBarStyle(
            frostedFractionProvider = frostedFractionProvider,
            showBottomHairline = true,
            ambientTint = colors.crimson,
            ambientGlowAlpha = 0.08f,
            navigationIcon = {
                RavenBackAction(onClick = navigator::navigateBack)
            },
            actions = {
                RavenIconButton(
                    onClick = actions.selection.toggleSelectionMode,
                    modifier = Modifier.testTag("local_library_multiselect_button"),
                    contentDescription = "批量管理",
                ) {
                    Icon(
                        imageVector = if (uiState.selectionMode) RavenIcons.Filled.CheckBox else RavenIcons.Outlined.CheckBox,
                        contentDescription = null,
                        tint = if (uiState.selectionMode) colors.crimson else colors.inkPrimary,
                    )
                }
            },
        ),
        modifier = modifier,
    )
}


@Composable
private fun LocalLibraryEmbeddedHeader(
    capacitySummary: String,
    uiState: LocalLibraryUiState,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onToggleSelectionMode: () -> Unit,
) {
    val colors = LocalRavenColors.current
    if (uiState.totalCount == 0 && !searchExpanded && !uiState.selectionMode) {
        if (capacitySummary.isNotBlank()) {
            Text(
                text = capacitySummary,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        return
    }
    LibraryExpandableInlineSearchRow(
        query = uiState.searchQuery,
        onQueryChange = onSearchQueryChange,
        expanded = searchExpanded,
        onExpandedChange = onSearchExpandedChange,
        placeholder = "搜索漫画、视频或小说",
        searchButtonTestTag = "local_library_search_button",
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        leadingContent = {
            Text(
                text = capacitySummary,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
                modifier = Modifier.weight(1f),
            )
        },
        trailingActions = {
            RavenIconButton(
                onClick = onToggleSelectionMode,
                modifier = Modifier.testTag("local_library_multiselect_button"),
                contentDescription = "批量管理",
            ) {
                Icon(
                    imageVector = if (uiState.selectionMode) RavenIcons.Filled.CheckBox else RavenIcons.Outlined.CheckBox,
                    contentDescription = null,
                    tint = if (uiState.selectionMode) colors.crimson else colors.inkPrimary,
                )
            }
        },
    )
}
