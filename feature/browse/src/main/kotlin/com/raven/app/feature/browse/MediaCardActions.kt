package com.raven.app.feature.browse

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenMorphToggleIcon
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.ravenBurstFeedback
import com.raven.app.core.designsystem.component.ravenLikeBurst
import com.raven.app.core.designsystem.component.rememberRavenLikeBurst
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.Shelf
import kotlinx.coroutines.launch

@Composable
internal fun MediaWatchLaterAction(
    item: MediaItem,
    isInWatchLater: Boolean,
    onDismiss: () -> Unit,
    onToggleWatchLater: () -> Unit,
    hasAccountWatchLater: Boolean,
) {
    val colors = LocalRavenColors.current
    if (item.kind.isVideo) {
        val label = if (hasAccountWatchLater) Shelf.LOCAL_WATCH_LATER_LABEL else "稍后看"
        BrowseMorphGroupedRow(
            title = if (isInWatchLater) "移出$label" else "加入$label",
            subtitle = when {
                hasAccountWatchLater -> "只更改本地片单，不会同步到原站"
                isInWatchLater -> "当前已在稍后看书架中"
                else -> "保存到内置稍后看书架"
            },
            iconBadgeModifier = Modifier.ravenBurstFeedback(
                trigger = isInWatchLater,
                burstColor = colors.crimson,
            ),
            leadingIcon = {
                RavenMorphToggleIcon(
                    active = isInWatchLater,
                    activeGlyph = RavenMorphIcons.BookmarkFilled,
                    inactiveGlyph = RavenMorphIcons.BookmarkOutline,
                    activeTint = colors.crimson,
                    inactiveTint = colors.inkPrimary,
                    size = 18.dp,
                    springPreset = MorphSpringPreset.BOUNCY,
                )
            },
            onClick = {
                onToggleWatchLater()
                onDismiss()
            },
        )
    }
}

@Composable
private fun MediaFavoriteAction(
    onDismiss: suspend () -> Unit,
    onToggleFavorite: () -> Unit,
    isFavorite: Boolean,
) {
    val colors = LocalRavenColors.current
    val burst = rememberRavenLikeBurst()
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    BrowseMorphGroupedRow(
        title = if (isFavorite) "取消收藏" else "收藏作品",
        subtitle = if (isFavorite) "当前已在收藏中" else "保存到作品收藏（视频 / 漫画 / 写真）",
        leadingIcon = {
            RavenMorphToggleIcon(
                active = isFavorite,
                activeGlyph = RavenMorphIcons.HeartFilled,
                inactiveGlyph = RavenMorphIcons.HeartOutline,
                activeTint = colors.crimson,
                inactiveTint = colors.inkPrimary,
                size = 18.dp,
                springPreset = MorphSpringPreset.BOUNCY,
                modifier = Modifier.ravenLikeBurst(burst, colors.crimson),
            )
        },
        onClick = {
            if (!closing) {
                closing = true
                if (!isFavorite) burst?.play()
                onToggleFavorite()
                scope.launch {
                    try {
                        onDismiss()
                    } finally {
                        closing = false
                    }
                }
            }
        },
    )
}

@Composable
internal fun MediaDownloadAndShelfActions(
    onDismiss: () -> Unit,
    onAddToShelf: (() -> Unit)?,
    onDownload: (() -> Unit)?,
    downloadLabel: String?,
    downloadSubtitle: String?,
    downloadIsActive: Boolean,
) {
    if (onDownload != null && downloadLabel != null) {
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = downloadLabel,
            subtitle = downloadSubtitle,
            icon = RavenIcons.Outlined.Download,
            enabled = !downloadIsActive,
            onClick = {
                onDismiss()
                onDownload()
            },
        )
    }
    if (onAddToShelf != null) {
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "加入自定义片单",
            subtitle = "添加到自定义片单 / 书架或新建分组",
            icon = RavenIcons.Outlined.LibraryAdd,
            showChevron = true,
            onClick = {
                onDismiss()
                onAddToShelf()
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MediaCardActionSheet(
    item: MediaItem,
    isInWatchLater: Boolean,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onToggleWatchLater: () -> Unit,
    hasAccountWatchLater: Boolean,
    onAddToShelf: (() -> Unit)? = null,
    onToggleFavorite: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    isFavorite: Boolean = false,
    downloadLabel: String? = null,
    downloadSubtitle: String? = null,
    downloadIsActive: Boolean = false,
    onSearchSimilar: ((String) -> Unit)? = null,
) {
    val motionReduced = LocalMotionReduced.current
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val firstTag = item.tags.firstOrNull()

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        title = item.title,
        subtitle = buildList {
            add(item.kind.displayLabel())
            val duration = RavenFormatters.formatDuration(item.durationSeconds)
            if (duration.isNotEmpty()) add(duration)
            val pages = RavenFormatters.formatPageCount(item.pageCount)
            if (pages.isNotEmpty()) add(pages)
        }.joinToString(" · "),
    ) {
        RavenPrimaryButton(
            text = if (item.kind.isVideo) "立即播放" else "查看作品详情",
            leadingIcon = if (item.kind.isVideo) RavenIcons.Filled.PlayArrow else RavenIcons.Outlined.Info,
            variant = RavenPrimaryButtonVariant.Cta,
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            onClick = {
                onDismiss()
                onOpen()
            },
        )
        RavenGroupedSection {
            // 稍后看只服务于视频追剧；漫画/写真用收藏与追更，重复入口只会让操作变糊。
            MediaWatchLaterAction(item, isInWatchLater, onDismiss, onToggleWatchLater, hasAccountWatchLater)
            if (onToggleFavorite != null) {
                if (item.kind.isVideo) RavenGroupedDivider(insetWithIcon = true)
                MediaFavoriteAction(
                    onDismiss = {
                        // Keep the icon in the composition for the sheet's normal exit animation.
                        if (!motionReduced) sheetState.hide()
                        if (motionReduced || !sheetState.isVisible) onDismiss()
                    },
                    onToggleFavorite = onToggleFavorite,
                    isFavorite = isFavorite,
                )
            }
            MediaDownloadAndShelfActions(
                onDismiss, onAddToShelf, onDownload, downloadLabel, downloadSubtitle, downloadIsActive,
            )
            if (firstTag != null && onSearchSimilar != null) {
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "搜索标签：${firstTag.label}",
                    subtitle = firstTag.slug,
                    icon = RavenIcons.Outlined.Search,
                    showChevron = true,
                    onClick = {
                        onDismiss()
                        onSearchSimilar(firstTag.slug)
                    },
                )
            }
        }
    }
}
