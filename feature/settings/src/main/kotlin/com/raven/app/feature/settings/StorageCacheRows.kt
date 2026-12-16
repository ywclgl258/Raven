package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun StorageCacheRows(
    uiState: SettingsUiState,
    onClearReadingCache: () -> Unit,
    onClearStreamingAndSeekCaches: () -> Unit,
    onClearImageCache: () -> Unit,
    cacheSummaryText: String,
) {
    val mediaCacheSize = RavenFormatters.formatByteSize(uiState.mediaCache.streamBytes + uiState.mediaCache.seekBytes)
    val imageCacheSize = RavenFormatters.formatByteSize(uiState.mediaCache.imageBytes)
    RavenGroupedRow(
        title = "阅读缓存占用",
        subtitle = "当前 $cacheSummaryText · 临时浏览图页缓存（不影响已永久下载的漫画与写真）",
        icon = RavenIcons.Outlined.CleaningServices,
        enabled = !uiState.readingCache.isClearing,
        trailingContent = {
            if (uiState.readingCache.totalPages > 0 || uiState.readingCache.totalBytes > 0L) {
                RavenTextButton(
                    text = "清理",
                    onClick = onClearReadingCache,
                    modifier = Modifier.testTag("settings_clear_reading_cache"),
                    enabled = !uiState.readingCache.isClearing,
                    size = RavenButtonSize.Small,
                )
            }
        },
        modifier = Modifier.testTag("settings_reading_cache_row"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = "流媒体与 Seek 缓存",
        subtitle = "当前 $mediaCacheSize · 视频分段 + 快进回看缓存，可随时安全释放",
        icon = RavenIcons.Outlined.Cached,
        enabled = !uiState.mediaCache.isClearing,
        trailingContent = {
            if (uiState.mediaCache.streamBytes + uiState.mediaCache.seekBytes > 0L) {
                RavenTextButton(
                    text = "清理",
                    onClick = onClearStreamingAndSeekCaches,
                    modifier = Modifier.testTag("settings_clear_media_cache"),
                    enabled = !uiState.mediaCache.isClearing,
                    size = RavenButtonSize.Small,
                )
            }
        },
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = "封面与缩略图缓存",
        subtitle = "当前 $imageCacheSize · Coil 站点分区磁盘图片缓存（最高 64 MiB）",
        icon = RavenIcons.Outlined.CleaningServices,
        enabled = !uiState.mediaCache.isClearing,
        trailingContent = {
            if (uiState.mediaCache.imageBytes > 0L) {
                RavenTextButton(
                    text = "清理",
                    onClick = onClearImageCache,
                    modifier = Modifier.testTag("settings_clear_image_cache"),
                    enabled = !uiState.mediaCache.isClearing,
                    size = RavenButtonSize.Small,
                )
            }
        },
    )
}

@Composable
internal fun TotalCacheRow(uiState: SettingsUiState, onRequestClear: () -> Unit) {
    val totalCacheSize = RavenFormatters.formatByteSize(uiState.totalCacheBytes)
    RavenGroupedRow(
        title = "统一缓存仪表盘",
        subtitle = "当前合计 $totalCacheSize · 绝不删除离线下载或收藏数据",
        icon = RavenIcons.Outlined.DeleteSweep,
        enabled = !uiState.readingCache.isClearing && !uiState.mediaCache.isClearing,
        trailingContent = {
            if (uiState.totalCacheBytes > 0L) {
                RavenTextButton(
                    text = "一键全部清理",
                    onClick = onRequestClear,
                    modifier = Modifier.testTag("settings_clear_all_caches"),
                    enabled = !uiState.readingCache.isClearing && !uiState.mediaCache.isClearing,
                    size = RavenButtonSize.Small,
                )
            }
        },
    )
}
