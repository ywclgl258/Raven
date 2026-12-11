package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.component.RavenListDetailItem
import com.raven.app.core.designsystem.component.RavenListDetailLayout
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import com.raven.app.core.designsystem.component.rememberRavenLargeTitleCollapseFraction
import com.raven.app.core.designsystem.component.resolveListDetailExpanded
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize
import kotlinx.coroutines.flow.filterNotNull

@Composable
private fun SettingsDetailList(
    content: SettingsListContent,
    compactCollapseFraction: Float,
    expanded: Boolean,
    visibleGroups: Set<SettingsGroup>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    listState: LazyListState,
    topBarClearance: Dp,
    snackbarHost: SnackbarHostState,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                top = if (expanded) topBarClearance + 16.dp else topBarClearance,
                bottom = RavenSpacing.PageBottom,
            ),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Section),
            modifier = Modifier
                .fillMaxSize()
                .testTag("settings_list"),
        ) {
            settingsListItems(
                content = content,
                visibleGroups = visibleGroups,
                compactCollapseFraction = compactCollapseFraction,
                expanded = expanded,
                searchQuery = searchQuery,
                onSearchQueryChange = onSearchQueryChange,
                snackbarHost = snackbarHost,
            )
        }
        RavenScrollToTopButton(
            listState = listState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 22.dp),
        )
        RavenSnackbarHost(
            hostState = snackbarHost,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
internal fun SettingsCategoryList(
    groups: List<SettingsGroup>,
    selectedGroup: SettingsGroup?,
    onSelectGroup: (SettingsGroup) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    detailListState: LazyListState,
    topBarClearance: Dp,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("settings_category_list"),
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = topBarClearance + 12.dp,
            bottom = 12.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "settings_wide_search_bar") {
            RavenSearchField(
                query = searchQuery,
                onQueryChange = onSearchQueryChange,
                placeholder = "搜索设置…",
                modifier = Modifier.testTag("settings_search_field"),
            )
        }
        items(groups, key = { it.key }) { group ->
            RavenListDetailItem(
                label = group.label,
                selected = selectedGroup == group,
                onClick = {
                    if (selectedGroup != group) {
                        onSelectGroup(group)
                        detailListState.requestScrollToItem(0)
                    }
                },
            )
        }
    }
}

@Composable
internal fun SettingsPageLayout(
    content: SettingsListContent,
    modifier: Modifier,
    selectedGroup: SettingsGroup,
    onSelectGroup: (SettingsGroup) -> Unit,
    compactListState: LazyListState,
) {
    val colors = LocalRavenColors.current
    val density = LocalDensity.current
    val windowSize = rememberRavenWindowSize()
    val isWide = resolveListDetailExpanded(windowSize.widthDp, windowSize.heightDp)
    val detailListState = rememberLazyListState()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val matchedGroups = remember(searchQuery) { filterSettingsGroups(searchQuery) }
    val orderedMatchedGroups = remember(matchedGroups) { SettingsGroup.entries.filter { it in matchedGroups } }
    val effectiveSelectedGroup = selectedGroup.takeIf { it in matchedGroups } ?: orderedMatchedGroups.firstOrNull()
    val compactCollapseFraction by rememberRavenLargeTitleCollapseFraction(listState = compactListState)
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var measuredTopBarHeightDp by remember { mutableStateOf(0.dp) }
    val topBarClearance = if (measuredTopBarHeightDp > 0.dp) measuredTopBarHeightDp else statusBarTop + 60.dp
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("settings_screen"),
    ) {
        val snackbarHost = remember { SnackbarHostState() }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val actions by rememberUpdatedState(content.actions)
        val feedback = content.actions.extras.feedback
        LaunchedEffect(lifecycle, feedback, snackbarHost) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                feedback.filterNotNull().collect { item ->
                    snackbarHost.showSnackbar(item.message, duration = SnackbarDuration.Short)
                    actions.extras.onDismissFeedback(item.id)
                }
            }
        }

        RavenListDetailLayout(
            modifier = Modifier.fillMaxSize(),
            listPane = {
                SettingsCategoryList(
                    orderedMatchedGroups, effectiveSelectedGroup, onSelectGroup,
                    searchQuery, { searchQuery = it }, detailListState, topBarClearance,
                )
            },
        ) { expanded ->
            val visibleGroups = if (expanded) effectiveSelectedGroup?.let(::setOf) ?: emptySet() else matchedGroups
            SettingsDetailList(
                content = content,
                compactCollapseFraction = compactCollapseFraction,
                expanded = expanded,
                visibleGroups = visibleGroups,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                listState = if (expanded) detailListState else compactListState,
                topBarClearance = topBarClearance,
                snackbarHost = snackbarHost,
            )
        }

        SettingsTopBar(content.navigator, colors, compactCollapseFraction, isWide, { measuredTopBarHeightDp = it }, density)
    }
}
