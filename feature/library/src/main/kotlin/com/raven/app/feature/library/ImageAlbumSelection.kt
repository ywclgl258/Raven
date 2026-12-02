package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenFloatingToolbar
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenToolbarAction
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.ImageFavorite

@Composable
internal fun BoxScope.ImageAlbumSelection(
    viewModel: ImageFavoritesViewModel,
    uiState: ImageFavoritesUiState,
    onExport: () -> Unit,
    controls: ImageAlbumControls,
) {
    if (uiState.selection.active) {
        val exporting = uiState.selection.exportProgress != null
        RavenFloatingToolbar(
            selectedCount = uiState.selection.ids.size,
            onClearSelection = if (!exporting) viewModel::exitSelection else null,
            actions = listOf(
                RavenToolbarAction(
                    id = "select_all",
                    label = "全选",
                    icon = RavenIcons.Outlined.SelectAll,
                    enabled = !exporting && uiState.items.isNotEmpty(),
                    onClick = viewModel::selectAllVisible,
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
    viewModel: ImageFavoritesViewModel,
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
                viewModel = viewModel,
                onPreview = { controls.previewTarget = it },
                onPlay = { startSlideshow(null) },
                onFilterTags = { controls.showTagFilter = true },
                onClear = confirmClear.takeIf { embedded && uiState.totalCount > 0 },
                onScrollFractionChange = if (embedded) (onScrollFractionChange ?: LocalLibraryHubScrollSink.current) else null,
                modifier = Modifier.weight(1f),
            )
        }
        ImageAlbumSelection(viewModel, uiState, onExport, controls)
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

@Composable
internal fun ImageFavoritesSelectionBar(
    selection: ImageFavoritesSelection,
    hasVisibleImages: Boolean,
    onSelectAll: () -> Unit,
    onDone: () -> Unit,
    onExport: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val exporting = selection.exportProgress != null
    Column(
        modifier = Modifier.fillMaxWidth().background(colors.surface1).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "已选 ${selection.ids.size} 张",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge.tabular(),
                color = colors.inkPrimary,
            )
            RavenTextButton("全选当前结果", onSelectAll, enabled = !exporting && hasVisibleImages, size = RavenButtonSize.Small)
            RavenTextButton("完成", onDone, enabled = !exporting, size = RavenButtonSize.Small)
        }
        RavenPrimaryButton(
            text = selection.exportProgress ?: "导出到系统相册",
            onClick = onExport,
            modifier = Modifier.fillMaxWidth().testTag("image_favorites_export"),
            enabled = selection.ids.isNotEmpty(),
            loading = exporting,
        )
    }
}
