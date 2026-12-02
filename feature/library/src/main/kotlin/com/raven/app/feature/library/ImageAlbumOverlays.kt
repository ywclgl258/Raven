package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCheckbox
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.ImageFavorite

@Stable
internal class ImageAlbumControls(
    previewTarget: MutableState<ImageFavorite?>,
    slides: MutableState<ImageFavoritesSlides?>,
    showTagFilter: MutableState<Boolean>,
    showClearConfirm: MutableState<Boolean>,
    clearAllInsteadOfFiltered: MutableState<Boolean>,
    showBatchDeleteConfirm: MutableState<Boolean>,
) {
    var previewTarget by previewTarget
    var slides by slides
    var showTagFilter by showTagFilter
    var showClearConfirm by showClearConfirm
    var clearAllInsteadOfFiltered by clearAllInsteadOfFiltered
    var showBatchDeleteConfirm by showBatchDeleteConfirm
}

@Composable
internal fun rememberImageAlbumControls(): ImageAlbumControls {
    val previewTargetState = remember { mutableStateOf<ImageFavorite?>(null) }
    val slidesState = remember { mutableStateOf<ImageFavoritesSlides?>(null) }
    val showTagFilterState = rememberSaveable { mutableStateOf(false) }
    val showClearConfirmState = rememberSaveable { mutableStateOf(false) }
    val clearAllInsteadOfFilteredState = rememberSaveable { mutableStateOf(false) }
    val showBatchDeleteConfirmState = rememberSaveable { mutableStateOf(false) }
    val controls = ImageAlbumControls(
        previewTargetState, slidesState, showTagFilterState, showClearConfirmState,
        clearAllInsteadOfFilteredState, showBatchDeleteConfirmState,
    )
    return controls
}

@Composable
internal fun ImageAlbumOverlays(
    navigator: LibraryNavigator,
    viewModel: ImageFavoritesViewModel,
    uiState: ImageFavoritesUiState,
    media: ImageFavoritesAlbumMedia,
    startSlideshow: (ImageFavorite?) -> Unit,
    controls: ImageAlbumControls,
) {
    if (controls.showBatchDeleteConfirm) {
        val selectedCount = uiState.selection.ids.size
        RavenConfirmDialog(
            onDismissRequest = { controls.showBatchDeleteConfirm = false },
            title = "批量取消收藏 $selectedCount 张单图？",
            message = "将从单图收藏中移除所选图片记录，原作品与下载文件不受影响。",
            confirmLabel = "取消收藏",
            destructive = true,
            onConfirm = {
                controls.showBatchDeleteConfirm = false
                viewModel.deleteSelected()
            },
        )
    }

    controls.previewTarget?.let { favorite ->
        ImageFavoritePreview(
            favorite = favorite,
            siteLabel = uiState.siteLabels[favorite.siteId] ?: favorite.siteId.value,
            onDismiss = { controls.previewTarget = null },
            onPlay = {
                controls.previewTarget = null
                startSlideshow(favorite)
            },
            onDelete = {
                controls.previewTarget = null
                viewModel.deleteImageFavorite(favorite.id)
            },
            onOpenReader = {
                controls.previewTarget = null
                navigator.openReader(
                    siteId = favorite.siteId,
                    mediaId = favorite.mediaId,
                    url = favorite.pageUrl,
                    startPage = favorite.pageIndex.coerceAtLeast(1),
                    offlineOnly = favorite.siteId.isLocal,
                )
            },
        )
    }
    controls.slides?.let { ImageFavoritesSlideshow(it, media, onDismiss = { controls.slides = null }) }
    if (controls.showTagFilter) {
        ImageFavoritesTagSheet(
            tags = uiState.tagOptions,
            selectedTag = uiState.selectedTag,
            onSelect = {
                viewModel.selectTag(it)
                controls.showTagFilter = false
            },
            onDismiss = { controls.showTagFilter = false },
        )
    }
}

@Composable
internal fun ImageAlbumClearDialog(
    viewModel: ImageFavoritesViewModel,
    uiState: ImageFavoritesUiState,
    hasActiveFilter: Boolean,
    controls: ImageAlbumControls,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    if (controls.showClearConfirm) {
        val clearingAll = controls.clearAllInsteadOfFiltered || !hasActiveFilter
        val targetCount = if (clearingAll) uiState.totalCount else uiState.items.size
        RavenConfirmDialog(
            onDismissRequest = { controls.showClearConfirm = false },
            title = if (clearingAll) "清空全部单图收藏？" else "清空当前筛选的单图收藏？",
            message = if (clearingAll) {
                "共 ${uiState.totalCount} 张单图收藏记录将被清除，原作品与下载文件不受影响。"
            } else {
                "将仅清除当前筛选范围内的 ${uiState.items.size} 张单图收藏（全部共 ${uiState.totalCount} 张），原作品与下载文件不受影响。"
            },
            confirmLabel = "确认清空 ($targetCount)",
            destructive = true,
            confirmEnabled = targetCount > 0,
            onConfirm = {
                controls.showClearConfirm = false
                if (clearingAll) viewModel.clearAll() else viewModel.clearVisibleScope()
            },
            extraContent = if (hasActiveFilter) {
                {
                    val interactionSource = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RavenShapes.ControlShape)
                            .background(colors.surface1)
                            .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
                            .ravenSpringPress(interactionSource = interactionSource)
                            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Checkbox) {
                                feedback.perform(RavenFeedbackEffect.TAP)
                                controls.clearAllInsteadOfFiltered = !controls.clearAllInsteadOfFiltered
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RavenCheckbox(
                            checked = controls.clearAllInsteadOfFiltered,
                            onCheckedChange = null,
                        )
                        Text(
                            text = "改为清空全部 ${uiState.totalCount} 张单图收藏",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkPrimary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            } else {
                null
            },
        )
    }
}
