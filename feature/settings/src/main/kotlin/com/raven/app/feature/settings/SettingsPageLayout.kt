package com.raven.app.feature.settings

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import com.raven.app.core.designsystem.component.rememberRavenLargeTitleCollapseFraction
import com.raven.app.core.designsystem.component.resolveListDetailExpanded
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.rememberRavenWindowWidthDp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filterNotNull
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCollapsingLargeTitleTopBar
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenListDetailItem
import com.raven.app.core.designsystem.component.RavenListDetailLayout
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Density
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
private fun SettingsDetailList(
    content: SettingsListContent,
    compactCollapseFraction: Float,
    expanded: Boolean,
    selectedGroup: SettingsGroup,
    detailListState: LazyListState,
    compactListState: LazyListState,
    topBarClearance: Dp,
    snackbarHost: SnackbarHostState,
) {
    val listState = if (expanded) detailListState else compactListState
    val groupFilter = selectedGroup.takeIf { expanded }
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                top = if (expanded) topBarClearance + 16.dp else topBarClearance,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            modifier = Modifier
                .fillMaxSize()
                .testTag("settings_list"),
        ) {
            settingsListItems(content, groupFilter, compactCollapseFraction, expanded, snackbarHost)
        }
        RavenScrollToTopButton(
            listState = listState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 22.dp),
        )
        SnackbarHost(
            hostState = snackbarHost,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp),
        )
    }
}

@Composable
internal fun SettingsCategoryList(
    selectedGroup: SettingsGroup,
    onSelectGroup: (SettingsGroup) -> Unit,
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
        items(SettingsGroup.entries, key = { it.key }) { group ->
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
internal fun BoxScope.SettingsTopBar(
    navigator: SettingsNavigator,
    colors: RavenExtendedColors,
    compactCollapseFraction: Float,
    isWide: Boolean,
    onMeasureTopBar: (Dp) -> Unit,
    density: Density,
) {
    val topBarBackButton: @Composable () -> Unit = {
        RavenIconButton(
            onClick = navigator::navigateBack,
            modifier = Modifier.testTag("settings_back_button"),
            contentDescription = "返回",
        ) {
            Icon(
                imageVector = RavenIcons.AutoMirrored.ArrowBack,
                contentDescription = null,
                tint = colors.inkPrimary,
            )
        }
    }
    val topBarMeasureModifier = Modifier
        .align(Alignment.TopCenter)
        .onSizeChanged { size ->
            if (size.height > 0) {
                onMeasureTopBar(with(density) { size.height.toDp() })
            }
        }
    if (isWide) {
        RavenTopBar(
            title = "设置",
            subtitle = "渡鸦 Raven 偏好与安全中心",
            frosted = true,
            navigationIcon = topBarBackButton,
            modifier = topBarMeasureModifier,
        )
    } else {
        RavenCollapsingLargeTitleTopBar(
            title = "设置",
            subtitle = "渡鸦 Raven 偏好与安全中心",
            collapseFraction = compactCollapseFraction,
            navigationIcon = topBarBackButton,
            modifier = topBarMeasureModifier,
        )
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
    val isWide = resolveListDetailExpanded(rememberRavenWindowWidthDp())
    val detailListState = rememberLazyListState()
    val compactCollapseFraction by rememberRavenLargeTitleCollapseFraction(listState = compactListState)
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var measuredTopBarHeightDp by remember { mutableStateOf(0.dp) }
    val topBarClearance = if (measuredTopBarHeightDp > 0.dp) {
        measuredTopBarHeightDp
    } else {
        statusBarTop + 60.dp
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("settings_screen"),
    ) {
        val snackbarHost = remember { SnackbarHostState() }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val actions by rememberUpdatedState(content.actions)
        val feedback = content.actions.feedback
        LaunchedEffect(lifecycle, feedback, snackbarHost) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                feedback.filterNotNull().collect { item ->
                    snackbarHost.showSnackbar(item.message, duration = SnackbarDuration.Short)
                    actions.onDismissFeedback(item.id)
                }
            }
        }

        RavenListDetailLayout(
            modifier = Modifier.fillMaxSize(),
            listPane = {
                SettingsCategoryList(selectedGroup, onSelectGroup, detailListState, topBarClearance)
            },
        ) { expanded ->
            SettingsDetailList(
                content, compactCollapseFraction, expanded, selectedGroup,
                detailListState, compactListState, topBarClearance, snackbarHost,
            )
        }

        SettingsTopBar(content.navigator, colors, compactCollapseFraction, isWide, { measuredTopBarHeightDp = it }, density)
    }
}
