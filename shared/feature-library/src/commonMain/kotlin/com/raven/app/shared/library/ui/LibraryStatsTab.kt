package com.raven.app.shared.library.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.raven.app.shared.designsystem.component.RavenDivider
import com.raven.app.shared.designsystem.component.RavenSectionHeader
import com.raven.app.shared.designsystem.component.RavenSurfaceCard
import com.raven.app.shared.designsystem.component.RavenTagBadge
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.tabular
import com.raven.app.shared.library.model.LibraryStatsSnapshot

/** Statistics tab presenting tabular numeric KPIs and kind/site distributions. */
@Composable
internal fun LibraryStatsTabContent(
    stats: LibraryStatsSnapshot,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = RavenSpacing.Inline),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        item { RavenSectionHeader(title = "片库统计", subtitle = "所有计数采用等宽数字（tnum）") }
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Item)) {
                StatMetricCard("收藏总量", stats.favoriteCount.toString(), Modifier.weight(1f))
                StatMetricCard("书架 / 智能", "${stats.shelfCount} / ${stats.smartShelfCount}", Modifier.weight(1f))
            }
        }
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Item)) {
                StatMetricCard("下载完成 / 总数", "${stats.downloadCompletedCount} / ${stats.downloadTotalCount}", Modifier.weight(1f))
                StatMetricCard("保留锁定", stats.downloadPinnedCount.toString(), Modifier.weight(1f))
            }
        }
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Item)) {
                StatMetricCard("离线占用", formatBytesCompact(stats.downloadTotalBytes), Modifier.weight(1f))
                StatMetricCard("未读订阅", stats.unreadSubscriptionCount.toString(), Modifier.weight(1f))
            }
        }
        item { DistributionCard(title = "按类型分布", entries = stats.favoritesByKind) }
        item { DistributionCard(title = "按站点分布", entries = stats.favoritesBySite) }
    }
}

@Composable
private fun StatMetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    val colors = LocalRavenColors.current
    RavenSurfaceCard(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Tight)) {
            Text(text = label, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
            Text(text = value, style = MaterialTheme.typography.headlineSmall.tabular(), color = colors.inkPrimary)
        }
    }
}

@Composable
private fun DistributionCard(title: String, entries: Map<String, Int>) {
    val colors = LocalRavenColors.current
    RavenSurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
            if (entries.isEmpty()) {
                Text(text = "暂无数据", style = MaterialTheme.typography.bodySmall, color = colors.inkTertiary)
            } else {
                entries.entries.sortedByDescending { it.value }.forEachIndexed { index, (key, count) ->
                    if (index > 0) RavenDivider()
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(text = key, style = MaterialTheme.typography.bodyMedium, color = colors.inkPrimary)
                        RavenTagBadge(text = count.toString(), emphasized = index == 0)
                    }
                }
            }
        }
    }
}

private fun formatBytesCompact(bytes: Long): String {
    if (bytes < 1_024L) return "$bytes B"
    val kb = bytes / 1_024.0
    if (kb < 1_024.0) return "${((kb * 10).toInt() / 10.0)} KB"
    val mb = kb / 1_024.0
    if (mb < 1_024.0) return "${((mb * 10).toInt() / 10.0)} MB"
    val gb = mb / 1_024.0
    return "${((gb * 100).toInt() / 100.0)} GB"
}
