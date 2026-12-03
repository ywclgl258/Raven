@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.security.BackupFormat
import com.raven.app.core.security.BackupSummary

@Composable
internal fun BackupSummaryCounts(summary: BackupSummary) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RavenStatusPill(text = "收藏 ${summary.favoritesCount}")
        RavenStatusPill(text = "历史 ${summary.totalHistoryCount}")
        RavenStatusPill(text = "片单 ${summary.shelvesCount}（${summary.shelfItemsCount} 项）")
        RavenStatusPill(text = "书签 ${summary.totalBookmarksCount}")
        RavenStatusPill(text = "订阅 ${summary.tagSubscriptionsCount}")
        if (summary.imageFavoritesCount > 0) {
            RavenStatusPill(text = "单图收藏 ${summary.imageFavoritesCount}")
        }
        if (summary.blockedTermsCount > 0) {
            RavenStatusPill(text = "屏蔽词 ${summary.blockedTermsCount}")
        }
    }

    RavenGroupedSection(title = "详细条目统计") {
        RavenGroupedRow(
            title = "收藏",
            value = "${summary.favoritesCount} 项",
        )
        RavenGroupedDivider()
        RavenGroupedRow(
            title = "观看 / 阅读历史",
            subtitle = "观看 ${summary.watchProgressCount} · 阅读 ${summary.readingProgressCount}",
            value = "${summary.totalHistoryCount} 项",
        )
        RavenGroupedDivider()
        RavenGroupedRow(
            title = "片单与智能片单",
            subtitle = "片单条目 ${summary.shelfItemsCount} · 智能片单 ${summary.smartShelvesCount}",
            value = "${summary.shelvesCount} 个",
        )
        RavenGroupedDivider()
        RavenGroupedRow(
            title = "页码与时间书签",
            subtitle = "页码 ${summary.pageBookmarksCount} · 时间 ${summary.timeBookmarksCount}",
            value = "${summary.totalBookmarksCount} 个",
        )
        RavenGroupedDivider()
        RavenGroupedRow(
            title = "订阅、搜索与屏蔽词",
            subtitle = "保存的搜索 ${summary.savedSearchesCount} · 屏蔽词 ${summary.blockedTermsCount}",
            value = "订阅 ${summary.tagSubscriptionsCount}",
        )
    }
}

@Composable
internal fun BackupPreviewWarnings(warnings: List<String>) {
    warnings.forEach { warning ->
        SettingsNoticeBanner(
            message = warning,
            tone = if (warning.contains("退役") || warning.contains("R34VBK01")) {
                RavenStatusTone.WARNING
            } else {
                RavenStatusTone.NEUTRAL
            },
        )
    }
}

internal fun formatBadgeLabel(format: BackupFormat): String = when (format) {
    BackupFormat.RAVEN_V2 -> "RVNBK02 原生"
    BackupFormat.RAVEN_V1 -> "RVNBK01 旧版"
    BackupFormat.LEGACY_R34V_V1 -> "R34VBK01 旧版"
}
