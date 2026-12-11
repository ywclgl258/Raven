package com.raven.app.feature.library

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenBackAction
import com.raven.app.core.designsystem.component.RavenExpandableSearchTopBar
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSearchTopBarState
import com.raven.app.core.designsystem.component.RavenSearchTopBarStyle
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BoxScope.DownloadsTopBar(
    navigator: LibraryNavigator,
    embedded: Boolean,
    actions: DownloadsScreenActions,
    uiState: DownloadsUiState,
    activeLayout: LibraryCollectionLayout,
    effectiveSearchExpanded: Boolean,
    scrollFraction: Float,
    topBarFrostedFraction: Float,
    topBarHeightPx: MutableIntState,
    controls: DownloadsScreenControls,
) {
    val colors = LocalRavenColors.current
    if (!embedded) {
        RavenExpandableSearchTopBar(
            state = RavenSearchTopBarState(
                title = "离线下载",
                subtitle = "已完成 ${uiState.completedCount} 项 · ${RavenFormatters.formatByteSize(uiState.totalCompletedBytes)}",
                searchQuery = uiState.searchQuery,
                onSearchQueryChange = actions.filters.updateSearchQuery,
                searchExpanded = effectiveSearchExpanded,
                onSearchExpandedChange = { controls.searchExpanded = it },
                searchPlaceholder = "搜索标题、标签、站点或分组…",
                searchButtonTestTag = "downloads_search_button",
            ),
            style = RavenSearchTopBarStyle(
                frostedFraction = topBarFrostedFraction,
                showBottomHairline = topBarFrostedFraction > 0.05f,
                collapseFraction = scrollFraction,
                ambientTint = colors.crimson,
                ambientGlowAlpha = 0.08f,
                navigationIcon = {
                    RavenBackAction(onClick = navigator::navigateBack)
                },
                actions = {
                    LibraryCollectionLayoutButton(
                        layout = activeLayout,
                        onToggle = { controls.standaloneLayout = activeLayout.toggled() },
                    )
                    if (uiState.items.isNotEmpty()) {
                        RavenIconButton(
                            onClick = {
                                if (uiState.selectionMode) {
                                    actions.selection.clearSelection()
                                } else {
                                    actions.selection.selectAllVisible()
                                }
                            },
                            modifier = Modifier.testTag("downloads_multi_select_button"),
                            contentDescription = if (uiState.selectionMode) "退出多选" else "批量整理",
                        ) {
                            Icon(
                                imageVector = RavenIcons.Outlined.Checklist,
                                contentDescription = null,
                                tint = if (uiState.selectionMode) colors.crimson else colors.inkPrimary,
                            )
                        }
                    }
                    DownloadsSyncButton(uiState.isSyncingDisk, actions.batch.syncFromDisk)
                },
            ),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onSizeChanged { topBarHeightPx.intValue = it.height },
        )
    }
}
