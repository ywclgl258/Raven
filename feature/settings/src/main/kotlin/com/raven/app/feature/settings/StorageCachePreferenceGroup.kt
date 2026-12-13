package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider

@Composable
internal fun SettingsListContent.CacheCleanupRows() {
    var showClearAllConfirm by rememberSaveable { mutableStateOf(false) }
    val cacheSummaryText = when {
        uiState.readingCache.isClearing -> "正在清理…"
        uiState.readingCache.isRefreshing -> "统计中…"
        else -> "${uiState.readingCache.totalPages} 页 · ${RavenFormatters.formatByteSize(uiState.readingCache.totalBytes)}"
    }
    val cache = actions.cache
    StorageCacheRows(
        uiState, cache.onClearReadingCache, cache.onClearStreamingAndSeekCaches, cache.onClearImageCache, cacheSummaryText,
    )
    RavenGroupedDivider(insetWithIcon = true)
    TotalCacheRow(uiState) { showClearAllConfirm = true }

    if (showClearAllConfirm) {
        RavenConfirmDialog(
            onDismissRequest = { showClearAllConfirm = false },
            title = "一键清理全部临时缓存？",
            message = "将清理全部阅读页面缓存、流媒体与 Seek 缓存以及封面缩略图缓存（合计 ${RavenFormatters.formatByteSize(uiState.totalCacheBytes)}）。已离线下载的作品、本地导入与收藏记录不受影响。",
            confirmLabel = "确认清理",
            destructive = true,
            onConfirm = {
                showClearAllConfirm = false
                cache.onClearAllCaches()
            },
            modifier = Modifier.testTag("settings_clear_all_caches_confirm"),
        )
    }
}
