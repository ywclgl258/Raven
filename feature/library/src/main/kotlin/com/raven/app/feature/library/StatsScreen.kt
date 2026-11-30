package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenAnimatedCounter
import com.raven.app.core.designsystem.component.RavenCollapsingLargeTitleTopBar
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenLargeTitleHeader
import com.raven.app.core.designsystem.component.RavenLoadingSkeleton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.rememberRavenLargeTitleCollapseFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaKind
import kotlin.math.roundToInt
import org.koin.androidx.compose.koinViewModel

/**
 * Personal viewing, reading, site distribution, offline storage, and tag analytics screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatsScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    viewModel: StatsViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalRavenColors.current
    val listState = rememberLazyListState()
    val collapseFraction by rememberRavenLargeTitleCollapseFraction(listState)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("stats_screen"),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "stats_large_title") {
                RavenLargeTitleHeader(
                    title = "观看与阅读统计",
                    subtitle = "本地数据实时汇总",
                    collapseFraction = collapseFraction,
                )
            }

            item(key = "stats_range_filters") {
                RavenFilterChipRow(
                    items = StatsTimeRange.entries,
                    selectedItem = uiState.selectedRange,
                    labelProvider = { it.label },
                    onItemSelected = viewModel::selectRange,
                    keyProvider = { it.name },
                    modifier = Modifier.testTag("stats_range_filters"),
                )
            }

            if (uiState.isLoading) {
                item(key = "stats_loading") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stats_loading"),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        RavenLoadingSkeleton(rowCount = 4)
                        Text(
                            text = "正在汇总本地观看、阅读、下载与收藏记录…",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                    }
                }
            } else {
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

                if (uiState.siteBreakdowns.isNotEmpty()) {
                    item(key = "stats_site_breakdown") {
                        val maxInteractions = uiState.siteBreakdowns
                            .maxOf { it.totalInteractions }
                            .coerceAtLeast(1)
                        RavenGroupedSection(
                            title = "各站点活跃分布",
                            footer = "点击站点进入站点功能；进度时长为当前播放位置之和，当前页为阅读位置之和。",
                            modifier = Modifier.padding(horizontal = 16.dp),
                        ) {
                            uiState.siteBreakdowns.forEachIndexed { index, stat ->
                                if (index > 0) RavenGroupedDivider()
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(
                                            role = Role.Button,
                                            onClick = {
                                                if (stat.siteId.isLocal) navigator.openLocalLibrary()
                                                else navigator.openSiteFunctions(stat.siteId)
                                            },
                                        )
                                        .padding(horizontal = 14.dp, vertical = 12.dp)
                                        .testTag("stats_site_row_${stat.siteId.value}"),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = stat.siteName,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = colors.inkPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = "视频 ${stat.watchedCount} 部 · 图册 ${stat.readCount} 部 · 收藏 ${stat.favoriteCount}",
                                                style = MaterialTheme.typography.bodySmall.tabular(),
                                                color = colors.inkSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        RavenAnimatedCounter(
                                            count = stat.totalInteractions,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.inkSecondary,
                                            formatter = { "$it 项" },
                                        )
                                        Icon(
                                            imageVector = RavenIcons.AutoMirrored.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = colors.inkTertiary,
                                        )
                                    }
                                    RavenCrimsonProgressBar(
                                        fraction = (stat.totalInteractions.toFloat() / maxInteractions.toFloat()).coerceIn(0.05f, 1f),
                                    )
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (stat.watchedCount > 0) {
                                            RavenStatusPill(
                                                text = "进度时长合计 ${formatWatchHoursMinutes(stat.watchDurationMs)}",
                                            )
                                        }
                                        if (stat.readCount > 0) {
                                            RavenStatusPill(text = "当前页合计 ${stat.readPages} 页")
                                        }
                                        if (stat.completedDownloads > 0) {
                                            RavenStatusPill(text = "已完成下载 ${stat.completedDownloads} 项")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (uiState.topTags.isNotEmpty()) {
                    item(key = "stats_top_tags") {
                        RavenGroupedSection(
                            title = "高频偏好标签（点击按标签搜索）",
                            modifier = Modifier.padding(horizontal = 16.dp),
                        ) {
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                uiState.topTags.forEach { tag ->
                                    RavenFilterChip(
                                        label = "${tag.label} · ${tag.count}",
                                        selected = false,
                                        onClick = {
                                            navigator.openSearch(initialQuery = tag.slug, crossSite = true)
                                        },
                                        modifier = Modifier.testTag("stats_tag_${tag.slug}"),
                                    )
                                }
                            }
                        }
                    }
                }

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
        }

        RavenCollapsingLargeTitleTopBar(
            title = "观看与阅读统计",
            subtitle = "本地数据实时汇总",
            collapseFraction = collapseFraction,
            ambientTint = colors.crimson,
            ambientGlowAlpha = 0.10f,
            navigationIcon = {
                IconButton(onClick = navigator::navigateBack) {
                    Icon(
                        imageVector = RavenIcons.AutoMirrored.ArrowBack,
                        contentDescription = "返回",
                        tint = colors.inkPrimary,
                    )
                }
            },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Composable
private fun StatMetricCard(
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatsMediaKindDistributionCard(
    shares: List<StatsMediaKindShare>,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val totalCount = shares.sumOf { it.count }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "媒体类型占比",
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
            )
            Text(
                text = "共 $totalCount 部",
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = colors.inkSecondary,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(colors.surface3),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            shares.forEach { share ->
                val segmentColor = when (share.kind) {
                    MediaKind.VIDEO -> colors.crimson
                    MediaKind.COMIC -> colors.inkPrimary
                    MediaKind.PHOTO -> colors.inkSecondary
                    MediaKind.AUDIO -> colors.warning
                    else -> colors.inkTertiary
                }
                Box(
                    modifier = Modifier
                        .weight(share.fraction.coerceAtLeast(0.02f))
                        .fillMaxHeight()
                        .background(segmentColor),
                )
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            shares.forEach { share ->
                val dotColor = when (share.kind) {
                    MediaKind.VIDEO -> colors.crimson
                    MediaKind.COMIC -> colors.inkPrimary
                    MediaKind.PHOTO -> colors.inkSecondary
                    MediaKind.AUDIO -> colors.warning
                    else -> colors.inkTertiary
                }
                val pct = (share.fraction * 100f).roundToInt()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Text(
                        text = "${share.label} ${share.count} (${pct}%)",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = colors.inkSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatsDailyActivityCard(
    points: List<StatsDailyActivityPoint>,
    range: StatsTimeRange,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val maxCount = points.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
    val totalEvents = points.sumOf { it.count }
    val activeDays = points.count { it.count > 0 }
    val windowTitle = when (range) {
        StatsTimeRange.LAST_7_DAYS -> "近 7 天活跃趋势"
        StatsTimeRange.LAST_30_DAYS -> "近 30 天活跃趋势"
        StatsTimeRange.ALL -> "近 14 天活跃趋势"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = windowTitle,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
            )
            Text(
                text = "$activeDays 天活跃 · $totalEvents 次记录",
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = colors.inkSecondary,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp),
            horizontalArrangement = Arrangement.spacedBy(if (points.size > 14) 2.dp else 4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            points.forEach { point ->
                val heightFraction = if (point.count == 0) {
                    0.08f
                } else {
                    (point.count.toFloat() / maxCount.toFloat()).coerceIn(0.18f, 1f)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(heightFraction)
                        .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                        .background(if (point.count > 0) colors.crimson else colors.surface3),
                )
            }
        }
        if (points.isNotEmpty()) {
            val midPoint = points[points.size / 2]
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = points.first().label,
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = colors.inkTertiary,
                )
                Text(
                    text = midPoint.label,
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = colors.inkTertiary,
                )
                Text(
                    text = points.last().label,
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = colors.inkTertiary,
                )
            }
        }
    }
}

private fun formatWatchHoursMinutes(durationMs: Long): String {
    val totalMinutes = (durationMs.coerceAtLeast(0L) / 60_000L)
    val hours = totalMinutes / 60L
    val mins = totalMinutes % 60L
    return when {
        hours > 0L -> "${hours} 小时 ${mins} 分钟"
        totalMinutes > 0L -> "${totalMinutes} 分钟"
        else -> "0 分钟"
    }
}
