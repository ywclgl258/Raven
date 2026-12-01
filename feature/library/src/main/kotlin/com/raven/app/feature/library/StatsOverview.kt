package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import androidx.compose.foundation.lazy.LazyListScope
import com.raven.app.core.designsystem.theme.RavenExtendedColors

internal fun LazyListScope.statsOverview(colors: RavenExtendedColors, uiState: StatsUiState) {
    item(key = "stats_overview_cards") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StatMetricCard(
                    label = "观看进度",
                    value = formatWatchHoursMinutes(uiState.totalWatchDurationMs),
                    caption = "${uiState.totalWatchedCount} 部 · ${uiState.completedWatchCount} 部已看完",
                    icon = RavenIcons.Outlined.Movie,
                    modifier = Modifier.weight(1f),
                )
                StatMetricCard(
                    label = "阅读进度",
                    value = "${uiState.totalReadPages} 页",
                    caption = "${uiState.totalReadCount} 本 · ${uiState.completedReadCount} 本已读完",
                    icon = RavenIcons.AutoMirrored.MenuBook,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StatMetricCard(
                    label = "收藏与片单",
                    value = "${uiState.favoriteCount} 收藏",
                    caption = "${uiState.shelfCount} 个片单 / 书架",
                    icon = RavenIcons.Outlined.FavoriteBorder,
                    modifier = Modifier.weight(1f),
                )
                StatMetricCard(
                    label = "离线占用",
                    value = RavenFormatters.formatByteSize(uiState.downloadTotalBytes).ifBlank { "0 B" },
                    caption = "${uiState.downloadCompletedCount} 项已完成下载",
                    icon = RavenIcons.Outlined.Download,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = "统计口径：观看为当前播放进度时长之和，阅读为当前页数之和，并非累计播放或累计阅读。收藏按收藏时间、下载按最后更新时间计入所选范围。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkTertiary,
            )
        }
    }
}

internal fun LazyListScope.statsActivity(navigator: LibraryNavigator, uiState: StatsUiState) {
    if (uiState.mediaKindShares.isNotEmpty()) {
        item(key = "stats_media_kind_share") {
            StatsMediaKindDistributionCard(
                shares = uiState.mediaKindShares,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .testTag("stats_media_kind_distribution"),
            )
        }
    }

    if (uiState.dailyActivity.any { it.count > 0 }) {
        item(key = "stats_daily_activity") {
            StatsDailyActivityCard(
                points = uiState.dailyActivity,
                range = uiState.selectedRange,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .testTag("stats_daily_activity_chart"),
            )
        }
    }

    if (uiState.siteBreakdowns.isEmpty() && uiState.topTags.isEmpty()) {
        item(key = "stats_empty") {
            val rangeEmpty = uiState.selectedRange != StatsTimeRange.ALL && uiState.hasAnyData
            val actionLabel = if (rangeEmpty) "查看历史" else "去搜索"
            val action: () -> Unit = if (rangeEmpty) {
                { navigator.openHistory() }
            } else {
                { navigator.openSearch() }
            }
            RavenEmptyState(
                title = if (rangeEmpty) "当前范围暂无行为统计数据" else "暂无行为统计数据",
                message = if (rangeEmpty) {
                    "本地已有观看、阅读、收藏或下载记录，但所选时间范围内没有更新。切换时间范围，或查看完整历史。"
                } else {
                    "开始观看视频、阅读漫画或收藏作品后，系统会自动汇总各站点分布与高频标签。"
                },
                icon = RavenIcons.Outlined.BarChart,
                actionLabel = actionLabel,
                onActionClick = action,
            )
        }
    }
}

internal fun LazyListScope.statsNavigation(navigator: LibraryNavigator, uiState: StatsUiState) {
    item(key = "stats_quick_nav") {
        RavenGroupedSection(
            title = "快捷管理",
            modifier = Modifier.padding(horizontal = 16.dp),
        ) {
            RavenGroupedRow(
                title = "前往离线下载",
                subtitle = RavenFormatters.formatByteSize(uiState.downloadTotalBytes),
                icon = RavenIcons.Outlined.Download,
                showChevron = true,
                onClick = { navigator.openDownloads() },
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "查看完整历史记录",
                subtitle = "观看 ${uiState.totalWatchedCount} 项 · 阅读 ${uiState.totalReadCount} 项",
                icon = RavenIcons.AutoMirrored.MenuBook,
                showChevron = true,
                onClick = navigator::openHistory,
            )
        }
    }
}

@Composable
internal fun StatMetricCard(
    label: String,
    value: String,
    caption: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.crimson,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkSecondary,
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold).tabular(),
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = caption,
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = colors.inkTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun formatWatchHoursMinutes(durationMs: Long): String {
    val totalMinutes = (durationMs.coerceAtLeast(0L) / 60_000L)
    val hours = totalMinutes / 60L
    val mins = totalMinutes % 60L
    return when {
        hours > 0L -> "${hours} 小时 ${mins} 分钟"
        totalMinutes > 0L -> "${totalMinutes} 分钟"
        else -> "0 分钟"
    }
}
