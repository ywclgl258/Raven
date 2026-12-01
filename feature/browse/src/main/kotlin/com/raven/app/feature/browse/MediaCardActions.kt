package com.raven.app.feature.browse

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenMorphToggleIcon
import com.raven.app.core.designsystem.component.ravenBurstFeedback
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaItem

@Composable
internal fun MediaWatchLaterAction(
    item: MediaItem,
    isInWatchLater: Boolean,
    onDismiss: () -> Unit,
    onToggleWatchLater: () -> Unit,
) {
    val colors = LocalRavenColors.current
    if (item.kind.isVideo) {
        RavenGroupedDivider(insetWithIcon = true)
        BrowseMorphGroupedRow(
            title = if (isInWatchLater) "移出稍后看" else "加入稍后看",
            subtitle = if (isInWatchLater) "当前已在稍后看书架中" else "保存到内置稍后看书架",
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
internal fun MediaFavoriteAction(
    onDismiss: () -> Unit,
    onToggleFavorite: (() -> Unit)?,
    isFavorite: Boolean,
) {
    val colors = LocalRavenColors.current
    if (onToggleFavorite != null) {
        RavenGroupedDivider(insetWithIcon = true)
        BrowseMorphGroupedRow(
            title = if (isFavorite) "取消收藏" else "收藏作品",
            subtitle = if (isFavorite) "当前已在收藏中" else "保存到作品收藏（视频 / 漫画 / 写真）",
            iconBadgeModifier = Modifier.ravenBurstFeedback(
                trigger = isFavorite,
                burstColor = colors.crimson,
            ),
            leadingIcon = {
                RavenMorphToggleIcon(
                    active = isFavorite,
                    activeGlyph = RavenMorphIcons.HeartFilled,
                    inactiveGlyph = RavenMorphIcons.HeartOutline,
                    activeTint = colors.crimson,
                    inactiveTint = colors.inkPrimary,
                    size = 18.dp,
                    springPreset = MorphSpringPreset.BOUNCY,
                )
            },
            onClick = {
                onToggleFavorite()
                onDismiss()
            },
        )
    }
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
                onDownload()
                onDismiss()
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

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun MediaCardActionSheet(
    item: MediaItem,
    isInWatchLater: Boolean,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onToggleWatchLater: () -> Unit,
    onAddToShelf: (() -> Unit)? = null,
    onToggleFavorite: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    isFavorite: Boolean = false,
    downloadLabel: String? = null,
    downloadSubtitle: String? = null,
    downloadIsActive: Boolean = false,
    onSearchSimilar: ((String) -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val firstTag = item.tags.firstOrNull()

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = item.title,
        subtitle = buildList {
            add(item.kind.displayLabel())
            val duration = RavenFormatters.formatDuration(item.durationSeconds)
            if (duration.isNotEmpty()) add(duration)
            val pages = RavenFormatters.formatPageCount(item.pageCount)
            if (pages.isNotEmpty()) add(pages)
        }.joinToString(" · "),
    ) {
        RavenGroupedSection {
            RavenGroupedRow(
                title = if (item.kind.isVideo) "立即播放" else "查看作品详情",
                icon = RavenIcons.Outlined.Info,
                showChevron = true,
                onClick = {
                    onDismiss()
                    onOpen()
                },
            )
            // 稍后看只服务于视频追剧；漫画/写真用收藏与追更，重复入口只会让操作变糊。
            MediaWatchLaterAction(item, isInWatchLater, onDismiss, onToggleWatchLater)
            MediaFavoriteAction(onDismiss, onToggleFavorite, isFavorite)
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
