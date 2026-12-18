@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.library

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenAnimatedCounter
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import kotlin.math.roundToInt
import androidx.compose.foundation.lazy.LazyListScope
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun SiteActivityRow(
    colors: RavenExtendedColors,
    navigator: LibraryNavigator,
    stat: SiteActivityStat,
    maxInteractions: Int,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button) {
                feedback.perform(RavenFeedbackEffect.TAP)
                if (stat.siteId.isLocal) navigator.openLocalLibrary()
                else navigator.openSiteFunctions(stat.siteId)
            }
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

@Composable
internal fun StatsSiteShareCard(
    breakdowns: List<SiteActivityStat>,
    modifier: Modifier = Modifier,
) {
    val total = breakdowns.sumOf { it.totalInteractions }
    if (total <= 0) return
    val colors = LocalRavenColors.current
    val slices = siteShareSlices(breakdowns, colors)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .ravenCardSurface()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "站点活跃占比",
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
            )
            Text(
                text = "共 $total 项",
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatsDonutCenter(value = total.toString(), caption = "次互动") {
                StatsDonutChart(slices = slices, diameter = 120.dp, strokeWidth = 16.dp)
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatsDonutLegend(
                    slices = slices,
                    valueFormatter = { value -> "${value.roundToInt()} 项" },
                )
            }
        }
    }
}

private fun siteShareSlices(breakdowns: List<SiteActivityStat>, colors: com.raven.app.core.designsystem.theme.RavenExtendedColors): List<StatsDonutSlice> {
    val palette = listOf(colors.crimson, colors.warning, colors.success, colors.inkPrimary)
    val top = breakdowns.take(4).mapIndexed { index, stat ->
        StatsDonutSlice(
            key = stat.siteId.value,
            label = stat.siteName,
            value = stat.totalInteractions.toFloat(),
            color = palette[index % palette.size],
        )
    }
    val rest = breakdowns.drop(4).sumOf { it.totalInteractions }
    return if (rest > 0) {
        top + StatsDonutSlice(key = "other", label = "其他", value = rest.toFloat(), color = colors.inkTertiary)
    } else {
        top
    }
}

internal fun LazyListScope.siteActivity(colors: RavenExtendedColors, navigator: LibraryNavigator, uiState: StatsUiState) {
    if (uiState.siteBreakdowns.isNotEmpty()) {
        item(key = "stats_site_share_chart") {
            StatsSiteShareCard(
                breakdowns = uiState.siteBreakdowns,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .testTag("stats_site_share_chart"),
            )
        }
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
                    SiteActivityRow(colors, navigator, stat, maxInteractions)
                }
            }
        }
    }
}

internal fun LazyListScope.topTags(navigator: LibraryNavigator, uiState: StatsUiState) {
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
}
