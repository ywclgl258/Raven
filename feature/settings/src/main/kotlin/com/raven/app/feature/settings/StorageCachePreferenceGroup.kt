package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection

/** 组 4：下载、存储与缓存 —— 回收原“播放与缓存”的全部清理项，统一磁盘口径。 */
@Composable
internal fun SettingsStorageCacheGroup(
    title: String,
    uiState: SettingsUiState,
    onToggleDownloadUnmeteredOnly: (Boolean) -> Unit,
    onSelectOfflineCleanup: (OfflineAutoCleanupPolicy) -> Unit,
    onSelectSeriesRetentionMaxChapters: (Int) -> Unit = {},
    onToggleAutoDeleteReadChapters: (Boolean) -> Unit = {},
    onOpenStorageMigration: () -> Unit,
    onOpenStorageHealth: () -> Unit,
    onOpenDuplicateScanner: () -> Unit,
    onClearReadingCache: () -> Unit,
    onClearStreamingAndSeekCaches: () -> Unit,
    onClearImageCache: () -> Unit,
    onClearAllCaches: () -> Unit,
) {
    var showClearAllConfirm by rememberSaveable { mutableStateOf(false) }
    val retentionOptions = remember { listOf(0, 3, 5, 10, 20) }
    val cacheSummaryText = when {
        uiState.readingCache.isClearing -> "正在清理…"
        uiState.readingCache.isRefreshing -> "统计中…"
        uiState.readingCache.totalPages == 0 -> "0 页 · 0 B"
        else -> "${uiState.readingCache.totalPages} 页 · ${RavenFormatters.formatByteSize(uiState.readingCache.totalBytes)}"
    }

    RavenGroupedSection(
        title = title,
        footer = if (uiState.isMeteredNetwork && uiState.settings.downloadUnmeteredOnly) {
            "当前处于计费网络，下载任务将自动等待非计费网络恢复。"
        } else {
            "切换到公共存储目录时采用 SHA-256 逐文件校验并保留原文件回退；连载留存与自动清理均始终跳过标记保留项。"
        },
    ) {
        OfflineRetentionRows(
            uiState,
            onToggleDownloadUnmeteredOnly,
            onSelectOfflineCleanup,
            onSelectSeriesRetentionMaxChapters,
            onToggleAutoDeleteReadChapters,
            retentionOptions,
        )
        RavenGroupedDivider(insetWithIcon = true)
        StorageToolRows(uiState, onOpenStorageMigration, onOpenStorageHealth, onOpenDuplicateScanner)
        RavenGroupedDivider(insetWithIcon = true)
        StorageCacheRows(uiState, onClearReadingCache, onClearStreamingAndSeekCaches, onClearImageCache, cacheSummaryText)
        RavenGroupedDivider(insetWithIcon = true)
        TotalCacheRow(uiState) { showClearAllConfirm = true }
    }

    if (showClearAllConfirm) {
        RavenConfirmDialog(
            onDismissRequest = { showClearAllConfirm = false },
            title = "一键清理全部临时缓存？",
            message = "将清理全部阅读页面缓存、流媒体与 Seek 缓存以及封面缩略图缓存（合计 ${RavenFormatters.formatByteSize(uiState.totalCacheBytes)}）。已离线下载的作品、本地导入与收藏记录不受影响。",
            confirmLabel = "确认清理",
            destructive = true,
            onConfirm = {
                showClearAllConfirm = false
                onClearAllCaches()
            },
            modifier = Modifier.testTag("settings_clear_all_caches_confirm"),
        )
    }
}
