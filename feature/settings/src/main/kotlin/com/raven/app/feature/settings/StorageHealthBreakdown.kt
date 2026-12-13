package com.raven.app.feature.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenDangerButton
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.network.RavenImageLoaderFactory

internal fun LazyListScope.storageBreakdown(
    state: StorageHealthUiState,
    onClear: (StorageHealthCategory) -> Unit,
    onConfirm: (StorageClearConfirmation) -> Unit,
) {
    item(key = "storage_health_breakdown") {
        val total = state.sizes.takeIf { it.isNotEmpty() }?.values?.sum()
        RavenGroupedSection(title = "磁盘占用") {
            RavenGroupedRow(title = "合计", value = total?.let(RavenFormatters::formatByteSize) ?: "—")
            storageRows.forEach { (category, row) ->
                RavenGroupedDivider()
                StorageCategoryRow(state, category, row, onClear, onConfirm)
            }
        }
    }
}

@Composable
private fun StorageCategoryRow(
    state: StorageHealthUiState,
    category: StorageHealthCategory,
    row: StorageRow,
    onClear: (StorageHealthCategory) -> Unit,
    onConfirm: (StorageClearConfirmation) -> Unit,
) {
    val bytes = state.sizes[category]
    val clearAction: @Composable () -> Unit = {
        RavenTextButton(
            text = "清理",
            enabled = !state.busy,
            modifier = Modifier.testTag("storage_health_clear_${category.name.lowercase()}"),
            onClick = {
                val pinned = when (category) {
                    StorageHealthCategory.VIDEO_DOWNLOADS -> state.pinnedVideoCount
                    StorageHealthCategory.GALLERY_DOWNLOADS -> state.pinnedGalleryCount
                    else -> 0
                }
                val warning = if (pinned > 0) "\n\n将自动跳过 $pinned 项标记「保留」的下载。" else ""
                onConfirm(StorageClearConfirmation("清理${row.title}？", row.message + warning) { onClear(category) })
            },
        )
    }
    RavenGroupedRow(
        title = row.title,
        subtitle = row.limit,
        value = bytes?.let(RavenFormatters::formatByteSize) ?: "—",
        trailingContent = clearAction.takeIf { bytes != null && bytes > 0 },
    )
}

internal fun LazyListScope.storageCleanupActions(
    state: StorageHealthUiState,
    onConfirm: (StorageClearConfirmation) -> Unit,
    onShowCleanup: () -> Unit,
    onClearFinished: () -> Unit,
) {
    item(key = "storage_health_offline_cleanup") {
        RavenGroupedSection {
            RavenGroupedRow(
                title = "预览离线下载自动清理",
                showChevron = true,
                onClick = onShowCleanup,
            )
        }
    }
    item(key = "storage_health_finished") {
        RavenDangerButton(
            text = "清理已完成超过 30 天的内容缓存",
            onClick = {
                onConfirm(StorageClearConfirmation(
                    title = "清理已完成超过 30 天的内容缓存？",
                    message = "按观看与阅读记录清理可识别的旧图页、封面及视频缓存。离线下载、本地导入和进度记录会保留。",
                    onConfirm = onClearFinished,
                ))
            },
            enabled = !state.busy && state.sizes.any { (category, bytes) ->
                bytes > 0 && category in clearableCaches
            },
            maxLines = 2,
            modifier = Modifier.fillMaxWidth().testTag("storage_health_clear_finished"),
        )
    }
}

internal data class StorageClearConfirmation(val title: String, val message: String, val onConfirm: () -> Unit)

private val clearableCaches = setOf(
    StorageHealthCategory.READING_CACHE,
    StorageHealthCategory.COVER_CACHE,
    StorageHealthCategory.PLAYBACK_CACHES,
)

private data class StorageRow(val title: String, val message: String, val limit: String? = null)

private val storageRows = mapOf(
    StorageHealthCategory.VIDEO_DOWNLOADS to StorageRow(
        "已下载视频",
        "取消视频下载任务并删除未标记「保留」的离线副本（已标记保留的下载自动跳过）。需要离线观看时请重新下载。",
    ),
    StorageHealthCategory.GALLERY_DOWNLOADS to StorageRow(
        "已下载图集",
        "取消图集下载任务并删除未标记「保留」的离线副本（已标记保留的下载自动跳过）。需要离线阅读时请重新下载。",
    ),
    StorageHealthCategory.LOCAL_LIBRARY to StorageRow(
        "本地导入库",
        "删除应用内的导入副本及其收藏、片单条目、书签和进度记录。设备上的原始文件会保留。",
    ),
    StorageHealthCategory.READING_CACHE to StorageRow(
        "阅读磁盘缓存",
        "清理临时图页与图集信息。下次在线阅读时会重新加载。",
        "图页上限 ${GalleryPageRepository.READING_CACHE_MAX_BYTES.toMiB()} MiB",
    ),
    StorageHealthCategory.COVER_CACHE to StorageRow(
        "封面磁盘缓存",
        "下次浏览时会重新加载封面。",
        "上限 ${RavenImageLoaderFactory.DEFAULT_DISK_CACHE_BYTES.toMiB()} MiB",
    ),
    StorageHealthCategory.PLAYBACK_CACHES to StorageRow(
        "视频播放缓存",
        "清理流式播放数据和 Seek 会话缓存。下次播放时会重新缓冲。",
        with(DownloadCaches.Companion) {
            "流式 ${STREAM_CACHE_MAX_BYTES.toMiB()} MiB · MP4 ${MP4_SEEK_CACHE_MAX_BYTES.toMiB()} MiB · HLS ${HLS_SEEK_CACHE_MAX_BYTES.toMiB()} MiB"
        },
    ),
    StorageHealthCategory.DIAGNOSTIC_LOGS to StorageRow(
        "诊断日志",
        "删除已保存的运行日志和崩溃记录。",
    ),
)

private fun Long.toMiB(): Long = this / (1024L * 1024)
