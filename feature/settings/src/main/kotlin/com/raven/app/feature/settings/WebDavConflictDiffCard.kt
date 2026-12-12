@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.security.BackupSummary

@Composable
private fun WebDavConflictCounts(localSummary: BackupSummary?, remoteSummary: BackupSummary?) {
    RavenGroupedSection(title = "本地 vs 远端变更摘要") {
        WebDavConflictComparisonRow(
            label = "收藏",
            localCount = localSummary?.favoritesCount,
            remoteCount = remoteSummary?.favoritesCount,
        )
        RavenGroupedDivider()
        WebDavConflictComparisonRow(
            label = "观看 / 阅读历史",
            localCount = localSummary?.totalHistoryCount,
            remoteCount = remoteSummary?.totalHistoryCount,
        )
        RavenGroupedDivider()
        WebDavConflictComparisonRow(
            label = "片单",
            localCount = localSummary?.shelvesCount,
            remoteCount = remoteSummary?.shelvesCount,
        )
        RavenGroupedDivider()
        WebDavConflictComparisonRow(
            label = "书签",
            localCount = localSummary?.totalBookmarksCount,
            remoteCount = remoteSummary?.totalBookmarksCount,
        )
        RavenGroupedDivider()
        WebDavConflictComparisonRow(
            label = "订阅与屏蔽词",
            localCount = localSummary?.let { it.tagSubscriptionsCount + it.blockedTermsCount },
            remoteCount = remoteSummary?.let { it.tagSubscriptionsCount + it.blockedTermsCount },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WebDavConflictDiffCard(
    localSummary: com.raven.app.core.security.BackupSummary?,
    remoteSummary: com.raven.app.core.security.BackupSummary?,
    isBusy: Boolean,
    onSmartMerge: () -> Unit,
    onPullPreview: () -> Unit,
    onRequestOverwrite: () -> Unit,
    screenTones: Set<RavenStatusTone>,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val conflictTone = resolveStatusTone(RavenStatusTone.WARNING, screenTones)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(
                0.5.dp,
                if (conflictTone == RavenStatusTone.WARNING) {
                    colors.warning.copy(alpha = 0.55f)
                } else {
                    colors.hairline
                },
                RavenShapes.CardShape,
            )
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "检测到远端版本冲突",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.inkPrimary,
                )
                Text(
                    text = "远端 WebDAV 备份已由其他设备更新或版本标识不匹配，已暂停自动推送以防止数据覆盖。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                )
            }
            RavenStatusPill(
                text = "待解决",
                tone = conflictTone,
                icon = statusIconFor(RavenStatusTone.WARNING),
            )
        }

        WebDavConflictCounts(localSummary, remoteSummary)

        WebDavConflictActions(isBusy, onSmartMerge, onPullPreview, onRequestOverwrite)
    }
}

@Composable
private fun WebDavConflictComparisonRow(
    label: String,
    localCount: Int?,
    remoteCount: Int?,
) {
    val localText = localCount?.toString() ?: "—"
    val remoteText = remoteCount?.toString() ?: "拉取后可见"
    val deltaText = if (localCount != null && remoteCount != null) {
        val diff = remoteCount - localCount
        when {
            diff > 0 -> "远端 +$diff"
            diff < 0 -> "本地 +${-diff}"
            else -> "数量一致"
        }
    } else {
        null
    }
    RavenGroupedRow(
        title = label,
        subtitle = "本地 $localText · 远端 $remoteText",
        value = deltaText,
    )
}

@Composable
private fun WebDavConflictActions(
    isBusy: Boolean,
    onSmartMerge: () -> Unit,
    onPullPreview: () -> Unit,
    onRequestOverwrite: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SettingsPrimaryButton(
            text = "智能合并（推荐）",
            icon = RavenIcons.Outlined.CloudSync,
            loading = isBusy,
            enabled = !isBusy,
            onClick = onSmartMerge,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("webdav_conflict_smart_merge_button"),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsSecondaryButton(
                text = "拉取预览",
                icon = RavenIcons.Outlined.Restore,
                enabled = !isBusy,
                onClick = onPullPreview,
                modifier = Modifier
                    .weight(1f)
                    .testTag("webdav_conflict_pull_preview_button"),
            )
            SettingsSecondaryButton(
                text = "覆盖远端",
                icon = RavenIcons.Outlined.CloudUpload,
                destructive = true,
                enabled = !isBusy,
                onClick = onRequestOverwrite,
                modifier = Modifier
                    .weight(1f)
                    .testTag("webdav_conflict_overwrite_button"),
            )
        }
    }
}
