package com.raven.app.feature.settings

import com.raven.app.core.database.model.TagDictionaryStats
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.icon.RavenIcons
import androidx.compose.foundation.lazy.LazyListScope
import com.raven.app.core.designsystem.theme.RavenExtendedColors

internal fun LazyListScope.dictionaryFeedback(uiState: TagDictionaryUiState, onDismissFeedback: () -> Unit) {
    val feedback = uiState.feedbackMessage
    if (!feedback.isNullOrBlank()) {
        item(key = "tag_dict_feedback") {
            SettingsNoticeBanner(
                message = feedback,
                tone = if (uiState.feedbackIsError) RavenStatusTone.ERROR else RavenStatusTone.ACCENT,
                action = {
                    RavenTextButton(
                        text = "知道了",
                        onClick = onDismissFeedback,
                        size = RavenButtonSize.Small,
                        tone = RavenTextButtonTone.Neutral,
                    )
                },
            )
        }
    }

}

internal fun LazyListScope.communityDictionary(
    colors: RavenExtendedColors,
    uiState: TagDictionaryUiState,
    onToggleAutoSync: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    stats: TagDictionaryStats,
    syncMetaSubtitle: String,
    onClear: () -> Unit,
) {
    item(key = "tag_dict_community_section") {
        RavenGroupedSection(
            title = "社区词库",
            footer = "从 GitHub 同步 EhTagTranslation 词库。优先使用自定义译名，其次是社区词库和内置词典。",
        ) {
            RavenGroupedRow(
                title = "社区词条状态",
                subtitle = syncMetaSubtitle,
                value = "${stats.communityCount} 条",
                icon = RavenIcons.Outlined.CloudDownload,
                iconTint = if (stats.communityCount > 0) colors.success else colors.inkPrimary,
                modifier = Modifier.testTag("tag_dictionary_community_status_row"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedSwitchRow(
                title = "每周自动更新",
                subtitle = "启动应用时检查，每 7 天更新一次",
                icon = RavenIcons.Outlined.Sync,
                checked = uiState.autoSyncEnabled,
                onCheckedChange = onToggleAutoSync,
                modifier = Modifier.testTag("tag_dictionary_auto_sync_switch"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SettingsPrimaryButton(
                    text = if (uiState.isSyncing) "正在同步社区词库…" else "立即同步词库",
                    icon = RavenIcons.Outlined.CloudDownload,
                    loading = uiState.isSyncing,
                    onClick = onSyncNow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tag_dictionary_sync_now_button"),
                )
                val statusMsg = uiState.syncStatusMessage
                if (!statusMsg.isNullOrBlank()) {
                    Text(
                        text = statusMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (uiState.syncStatusIsError) colors.error else colors.inkSecondary,
                        modifier = Modifier.testTag("tag_dictionary_sync_status_text"),
                    )
                }
            }
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "清空社区缓存",
                subtitle = "保留内置词典和自定义译名",
                icon = RavenIcons.Outlined.DeleteSweep,
                destructive = true,
                enabled = stats.communityCount > 0 && !uiState.isSyncing,
                onClick = onClear,
                modifier = Modifier.testTag("tag_dictionary_clear_community_row"),
            )
        }
    }

}

internal fun TagDictionaryUiState.communitySyncLabel(): String = buildString {
    append("版本：")
    append(releaseTag.ifBlank { "尚未同步" })
    append(" · 上次同步：")
    append(
        if (lastUpdatedAt > 0L) {
            SettingsFormatters.formatTimestamp(lastUpdatedAt)
        } else {
            "从未同步"
        },
    )
}
