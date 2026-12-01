package com.raven.app.feature.library

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun CollectionActions(
    downloadsViewModel: DownloadsViewModel,
    favoritesViewModel: FavoritesViewModel,
    favoritesState: FavoritesUiState,
    downloadsState: DownloadsUiState,
    controls: CollectionControls,
) {
    val colors = LocalRavenColors.current
    when (controls.selectedTab) {
        CollectionTab.DOWNLOADS -> DownloadsSyncButton(downloadsState.isSyncingDisk, downloadsViewModel::syncFromDisk)

        CollectionTab.FAVORITES -> {
            IconButton(
                onClick = { favoritesViewModel.toggleSelectionMode() },
                modifier = Modifier.testTag("favorites_multiselect_button"),
            ) {
                Icon(
                    imageVector = if (favoritesState.selectionMode) RavenIcons.Filled.CheckBox else RavenIcons.Outlined.CheckBox,
                    contentDescription = "批量管理",
                    tint = if (favoritesState.selectionMode) colors.crimson else colors.inkPrimary,
                )
            }
            if (favoritesState.siteFilter != null && favoritesState.items.isNotEmpty()) {
                IconButton(
                    onClick = { controls.showClearSiteConfirm = true },
                    modifier = Modifier.testTag("favorites_clear_site_button"),
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.DeleteOutline,
                        contentDescription = "清空当前站点收藏",
                        tint = colors.inkSecondary,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CollectionToolbar(
    navigator: LibraryNavigator,
    downloadsViewModel: DownloadsViewModel,
    favoritesViewModel: FavoritesViewModel,
    favoritesState: FavoritesUiState,
    downloadsState: DownloadsUiState,
    controls: CollectionControls,
) {
    val colors = LocalRavenColors.current
    RavenTopBar(
        modifier = Modifier.testTag("downloads_favorites_top_bar"),
        title = "下载与收藏",
        subtitle = buildString {
            append("已下载 ${downloadsState.completedCount}")
            append(" · 离线占用 ${RavenFormatters.formatByteSize(downloadsState.totalCompletedBytes)}")
            if (downloadsState.activeTransferCount > 0) append(" · 进行中 ${downloadsState.activeTransferCount}")
            append(" · 收藏 ${favoritesState.totalCount}")
        },
        navigationIcon = {
            IconButton(
                onClick = navigator::navigateBack,
                modifier = Modifier.testTag("downloads_favorites_back_button"),
            ) {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.ArrowBack,
                    contentDescription = "返回",
                    tint = colors.inkPrimary,
                )
            }
        },
        actions = {
            LibraryCollectionLayoutButton(
                layout = controls.collectionLayout,
                onToggle = { controls.collectionLayout = controls.collectionLayout.toggled() },
            )
            CollectionActions(
                downloadsViewModel, favoritesViewModel, favoritesState, downloadsState, controls,
            )
        },
    )
}
