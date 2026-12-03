package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.PageSelectionParser
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.ravenLikeBurst
import com.raven.app.core.designsystem.component.rememberRavenLikeBurst
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.media.reader.ExportMode

@Composable
internal fun ReaderCurrentPageActions(
    onDismiss: () -> Unit,
    uiState: ReaderUiState,
    onToggleBookmark: () -> Unit,
    onToggleImageFavorite: (onChanged: (Boolean) -> Unit) -> Unit,
    onExportCurrentPage: (ExportMode) -> Unit,
    activePageNum: Int,
) {
    val colors = LocalRavenColors.current
    ReaderMorphGroupedRow(
        title = if (uiState.isCurrentPageBookmarked) "取消本页书签" else "添加本页书签",
        subtitle = "第 $activePageNum 页",
        onClick = onToggleBookmark,
        leadingIcon = {
            RavenMorphIcon(
                glyph = if (uiState.isCurrentPageBookmarked) RavenMorphIcons.BookmarkFilled else RavenMorphIcons.BookmarkOutline,
                tint = if (uiState.isCurrentPageBookmarked) colors.crimson else colors.inkPrimary,
                size = 18.dp,
                springPreset = MorphSpringPreset.SNAPPY,
            )
        },
    )
    RavenGroupedDivider(insetWithIcon = true)
    val favoriteBurst = rememberRavenLikeBurst()
    ReaderMorphGroupedRow(
        title = if (uiState.isCurrentPageImageFavorited) "取消收藏当前单图" else "收藏当前单图",
        subtitle = "将第 $activePageNum 页加入单图收藏库",
        onClick = {
            onToggleImageFavorite { added -> if (added) favoriteBurst?.play() }
        },
        leadingIcon = {
            RavenMorphIcon(
                glyph = if (uiState.isCurrentPageImageFavorited) RavenMorphIcons.HeartFilled else RavenMorphIcons.HeartOutline,
                tint = if (uiState.isCurrentPageImageFavorited) colors.crimson else colors.inkPrimary,
                size = 18.dp,
                springPreset = MorphSpringPreset.BOUNCY,
                modifier = Modifier.ravenLikeBurst(favoriteBurst, colors.crimson),
            )
        },
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = "保存当前原图",
        subtitle = "通过系统文件选择器保存第 $activePageNum 页原图",
        icon = RavenIcons.Outlined.SaveAlt,
        enabled = !uiState.isExporting,
        onClick = {
            onDismiss()
            onExportCurrentPage(ExportMode.SAVE_IMAGES)
        },
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = "分享当前图片",
        subtitle = "调用系统分享发送第 $activePageNum 页",
        icon = RavenIcons.Outlined.Share,
        enabled = !uiState.isExporting,
        onClick = {
            onDismiss()
            onExportCurrentPage(ExportMode.SHARE_IMAGES)
        },
    )
    RavenGroupedDivider(insetWithIcon = true)
}

@Composable
internal fun ReaderPageExportSettings(
    onDismiss: () -> Unit,
    uiState: ReaderUiState,
    onToggleBookmark: () -> Unit,
    onToggleImageFavorite: (onChanged: (Boolean) -> Unit) -> Unit,
    onExportCurrentPage: (ExportMode) -> Unit,
    onExportCbz: (rawRangeOrNull: String?) -> Unit,
) {
    var cbzExpanded by rememberSaveable { mutableStateOf(false) }
    var cbzRangeAll by rememberSaveable { mutableStateOf(true) }
    var cbzRangeInput by rememberSaveable(uiState.totalPages) {
        mutableStateOf("1-${uiState.totalPages.coerceAtLeast(1)}")
    }

    val cbzValidationError = remember(cbzRangeAll, cbzRangeInput, uiState.totalPages) {
        if (cbzRangeAll) {
            null
        } else {
            runCatching { PageSelectionParser.parse(cbzRangeInput, uiState.totalPages.coerceAtLeast(1)) }
                .exceptionOrNull()
                ?.let { "页码格式无效（1..${uiState.totalPages}，如 1, 3, 5-8）" }
        }
    }
    val activePageNum = uiState.displayCurrentPage
    RavenGroupedSection(title = "当前页与导出") {
        ReaderCurrentPageActions(onDismiss, uiState, onToggleBookmark, onToggleImageFavorite, onExportCurrentPage, activePageNum)
        RavenGroupedRow(
            title = "导出 CBZ 压缩包",
            subtitle = "支持整本或自定义页码范围打包",
            icon = RavenIcons.Outlined.Archive,
            showChevron = !cbzExpanded,
            enabled = !uiState.isExporting,
            onClick = { cbzExpanded = !cbzExpanded },
        )
        val motionReduced = LocalMotionReduced.current
        AnimatedVisibility(
            visible = cbzExpanded,
            enter = if (motionReduced) EnterTransition.None else expandVertically(tween(180, easing = RavenMotion.HarmonyDecelerationEasing)) + fadeIn(tween(140)),
            exit = if (motionReduced) ExitTransition.None else shrinkVertically(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)) + fadeOut(tween(110)),
        ) {
            ReaderCbzOptions(onDismiss, uiState, onExportCbz, cbzRangeAll, cbzRangeInput, cbzValidationError, { cbzRangeInput = it }, { cbzRangeAll = it }, motionReduced)
        }
    }
}

@Composable
internal fun ReaderPageExportSettingsBound(uiState: ReaderUiState, viewModel: ReaderViewModel) {
    ReaderPageExportSettings(
        onDismiss = viewModel::dismissSheet,
        uiState = uiState,
        onToggleBookmark = { viewModel.toggleCurrentPageBookmark() },
        onToggleImageFavorite = viewModel::toggleCurrentPageImageFavorite,
        onExportCurrentPage = viewModel::exportCurrentPage,
        onExportCbz = viewModel::exportCbz,
    )
}
