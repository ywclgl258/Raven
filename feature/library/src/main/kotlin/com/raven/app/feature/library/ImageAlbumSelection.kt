package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFloatingToolbar
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenToolbarAction
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ImageFavorite

@Composable
internal fun BoxScope.ImageAlbumSelection(
    actions: ImageFavoritesScreenActions,
    uiState: ImageFavoritesUiState,
    onExport: () -> Unit,
    controls: ImageAlbumControls,
) {
    if (uiState.selection.active) {
        val exporting = uiState.selection.exportProgress != null
        RavenFloatingToolbar(
            selectedCount = uiState.selection.ids.size,
            onClearSelection = if (!exporting) actions.selection.exitSelection else null,
            actions = listOf(
                RavenToolbarAction(
                    id = "select_all",
                    label = "全选",
                    icon = RavenIcons.Outlined.SelectAll,
                    enabled = !exporting && uiState.items.isNotEmpty(),
                    onClick = actions.selection.selectAllVisible,
                ),
                RavenToolbarAction(
                    id = "export",
                    label = uiState.selection.exportProgress ?: "导出相册",
                    icon = RavenIcons.Outlined.Download,
                    enabled = !exporting && uiState.selection.ids.isNotEmpty(),
                    onClick = onExport,
                ),
                RavenToolbarAction(
                    id = "delete",
                    label = "取消收藏",
                    icon = RavenIcons.Outlined.DeleteOutline,
                    destructive = true,
                    enabled = !exporting && uiState.selection.ids.isNotEmpty(),
                    onClick = { controls.showBatchDeleteConfirm = true },
                ),
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .testTag("image_favorites_floating_toolbar"),
        )
    }
}

@Composable
internal fun ImageAlbumContent(
    navigator: LibraryNavigator,
    modifier: Modifier,
    embedded: Boolean,
    actions: ImageFavoritesScreenActions,
    onScrollFractionChange: ((Float) -> Unit)?,
    uiState: ImageFavoritesUiState,
    sections: Map<String, List<ImageFavorite>>,
    isExporting: Boolean,
    confirmClear: () -> Unit,
    startSlideshow: (ImageFavorite?) -> Unit,
    onExport: () -> Unit,
    controls: ImageAlbumControls,
) {
    val colors = LocalRavenColors.current
    Box(modifier.fillMaxSize().background(colors.canvas).testTag("image_favorites_screen")) {
        Column(Modifier.fillMaxSize()) {
            if (!embedded) {
                RavenTopBar(
                    title = "单图收藏",
                    subtitle = "共 ${uiState.items.size} / ${uiState.totalCount} 张",
                    navigationIcon = {
                        RavenIconButton(onClick = navigator::navigateBack, contentDescription = "返回") {
                            Icon(RavenIcons.AutoMirrored.ArrowBack, contentDescription = null, tint = colors.inkPrimary)
                        }
                    },
                    actions = {
                        if (uiState.totalCount > 0) ImageFavoritesClearButton(confirmClear, enabled = !isExporting)
                    },
                )
            }
            ImageFavoritesGrid(
                uiState = uiState,
                sections = sections,
                actions = actions,
                onPreview = { controls.previewTarget = it },
                onPlay = { startSlideshow(null) },
                onFilterTags = { controls.showTagFilter = true },
                onClear = confirmClear.takeIf { embedded && uiState.totalCount > 0 },
                onScrollFractionChange = if (embedded) (onScrollFractionChange ?: LocalLibraryHubScrollSink.current) else null,
                modifier = Modifier.weight(1f),
            )
        }
        ImageAlbumSelection(actions, uiState, onExport, controls)
    }
}

@Composable
internal fun ImageFavoritesClearButton(onClick: () -> Unit, enabled: Boolean) {
    val iconColors = IconButtonDefaults.iconButtonColors()
    RavenIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.testTag("image_favorites_clear_button"),
        contentDescription = "清空单图收藏",
    ) {
        Icon(
            RavenIcons.Outlined.DeleteOutline,
            contentDescription = null,
            tint = if (enabled) iconColors.contentColor else iconColors.disabledContentColor,
        )
    }
}
