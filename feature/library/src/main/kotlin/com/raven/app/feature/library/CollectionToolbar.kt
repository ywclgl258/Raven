package com.raven.app.feature.library

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun CollectionActions(
    onSyncDownloads: () -> Unit,
    onToggleFavoritesSelection: () -> Unit,
    favoritesState: FavoritesUiState,
    downloadsState: DownloadsUiState,
    controls: CollectionControls,
) {
    val colors = LocalRavenColors.current
    when (controls.selectedTab) {
        CollectionTab.DOWNLOADS -> DownloadsSyncButton(downloadsState.isSyncingDisk, onSyncDownloads)

        CollectionTab.FAVORITES -> {
            RavenIconButton(
                onClick = onToggleFavoritesSelection,
                modifier = Modifier.testTag("favorites_multiselect_button"),
                contentDescription = "批量管理",
            ) {
                Icon(
                    imageVector = if (favoritesState.selectionMode) RavenIcons.Filled.CheckBox else RavenIcons.Outlined.CheckBox,
                    contentDescription = null,
                    tint = if (favoritesState.selectionMode) colors.crimson else colors.inkPrimary,
                )
            }
            if (favoritesState.siteFilter != null && favoritesState.items.isNotEmpty()) {
                RavenIconButton(
                    onClick = { controls.showClearSiteConfirm = true },
                    modifier = Modifier.testTag("favorites_clear_site_button"),
                    contentDescription = "清空当前站点收藏",
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = colors.inkSecondary,
                    )
                }
            }
        }
    }
}

