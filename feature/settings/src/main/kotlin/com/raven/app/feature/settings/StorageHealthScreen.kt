package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenDangerButton
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.network.RavenImageLoaderFactory
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun StorageHealthScreen(
    navigator: SettingsNavigator,
    clearDiagnosticLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel = koinViewModel<StorageHealthViewModel>(parameters = { parametersOf(clearDiagnosticLogs) })
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalRavenColors.current
    var showOfflineCleanup by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<StorageClearConfirmation?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }

    Column(
        modifier = modifier.fillMaxSize().background(colors.canvas).testTag("storage_health_screen"),
    ) {
        RavenTopBar(
            title = "存储空间体检",
            navigationIcon = {
                IconButton(onClick = navigator::navigateBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = colors.inkPrimary,
                    )
                }
            },
            actions = {
                IconButton(onClick = viewModel::refresh, enabled = !state.busy) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "刷新磁盘占用",
                        tint = colors.inkPrimary,
                    )
                }
            },
        )
        if (state.busy) {
            LinearProgressIndicator(
                color = colors.crimson,
                trackColor = colors.surface3,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            item(key = "storage_health_breakdown") {
                val total = state.sizes.takeIf { it.isNotEmpty() }?.values?.sum()
                RavenGroupedSection(title = "磁盘占用") {
                    RavenGroupedRow(title = "合计", value = total?.let(RavenFormatters::formatByteSize) ?: "—")
                    for (category in StorageHealthCategory.entries) {
                        val bytes = state.sizes[category]
                        RavenGroupedDivider()
                        RavenGroupedRow(
                            title = category.title,
                            subtitle = category.capDescription,
                            value = bytes?.let(RavenFormatters::formatByteSize) ?: "—",
                            trailingContent = {
                                RavenTextButton(
                                    text = "清理",
                                    enabled = !state.busy && bytes != null && bytes > 0,
                                    onClick = {
                                        val skippedPinned = when (category) {
                                            StorageHealthCategory.VIDEO_DOWNLOADS -> state.pinnedVideoCount
                                            StorageHealthCategory.GALLERY_DOWNLOADS -> state.pinnedGalleryCount
                                            else -> 0
                                        }
                                        val clearDetail = if (skippedPinned > 0) {
                                            "${category.clearMessage}\n\n已检测到 $skippedPinned 项标记「保留」的下载，本次清理将自动跳过它们。"
                                        } else {
                                            category.clearMessage
                                        }
                                        confirmation = StorageClearConfirmation(
                                            title = "清理${category.title}？",
                                            message = clearDetail,
                                            onConfirm = { viewModel.clear(category) },
                                        )
                                    },
                                    modifier = Modifier.testTag("storage_health_clear_${category.name.lowercase()}"),
                                )
                            },
                        )
                    }
                }
            }
            item(key = "storage_health_offline_cleanup") {
                RavenGroupedSection {
                    RavenGroupedRow(
                        title = "预览离线下载自动清理",
                        showChevron = true,
                        onClick = { showOfflineCleanup = true },
                    )
                }
            }
            item(key = "storage_health_finished") {
                RavenDangerButton(
                    text = "清理已完成超过 30 天的内容缓存",
                    onClick = {
                        confirmation = StorageClearConfirmation(
                            title = "清理已完成超过 30 天的内容缓存？",
                            message = "按观看与阅读记录清理可识别的旧图页、封面及视频缓存。离线下载、本地导入和进度记录会保留。",
                            onConfirm = viewModel::clearFinishedCaches,
                        )
                    },
                    enabled = !state.busy && state.sizes.isNotEmpty(),
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth().testTag("storage_health_clear_finished"),
                )
            }
            state.message?.let { message ->
                item(key = "storage_health_message") {
                    Text(message, style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary)
                }
            }
        }
    }

    if (showOfflineCleanup) OfflineCleanupPreview { showOfflineCleanup = false }

    confirmation?.let { request ->
        RavenConfirmDialog(
            onDismissRequest = { confirmation = null },
            title = request.title,
            message = request.message,
            confirmLabel = "清理",
            onConfirm = {
                confirmation = null
                request.onConfirm()
            },
            destructive = true,
        )
    }
}

private data class StorageClearConfirmation(val title: String, val message: String, val onConfirm: () -> Unit)

private val StorageHealthCategory.title: String
    get() = when (this) {
        StorageHealthCategory.VIDEO_DOWNLOADS -> "已下载视频"
        StorageHealthCategory.GALLERY_DOWNLOADS -> "已下载图集"
        StorageHealthCategory.LOCAL_LIBRARY -> "本地导入库"
        StorageHealthCategory.READING_CACHE -> "阅读磁盘缓存"
        StorageHealthCategory.COVER_CACHE -> "封面磁盘缓存"
        StorageHealthCategory.PLAYBACK_CACHES -> "流式与 Seek 缓存"
        StorageHealthCategory.DIAGNOSTIC_LOGS -> "诊断日志"
    }

private val StorageHealthCategory.capDescription: String?
    get() = when (this) {
        StorageHealthCategory.READING_CACHE -> "图页上限 ${GalleryPageRepository.READING_CACHE_MAX_BYTES.toMiB()} MiB"
        StorageHealthCategory.COVER_CACHE -> "上限 ${RavenImageLoaderFactory.DEFAULT_DISK_CACHE_BYTES.toMiB()} MiB"
        StorageHealthCategory.PLAYBACK_CACHES -> with(DownloadCaches.Companion) {
            "流式 ${STREAM_CACHE_MAX_BYTES.toMiB()} MiB · MP4 ${MP4_SEEK_CACHE_MAX_BYTES.toMiB()} MiB · HLS ${HLS_SEEK_CACHE_MAX_BYTES.toMiB()} MiB"
        }
        else -> null
    }

private val StorageHealthCategory.clearMessage: String
    get() = when (this) {
        StorageHealthCategory.VIDEO_DOWNLOADS -> "取消视频下载任务并删除未标记「保留」的离线副本（已标记保留的下载自动跳过）。需要离线观看时请重新下载。"
        StorageHealthCategory.GALLERY_DOWNLOADS -> "取消图集下载任务并删除未标记「保留」的离线副本（已标记保留的下载自动跳过）。需要离线阅读时请重新下载。"
        StorageHealthCategory.LOCAL_LIBRARY -> "删除应用内的导入副本及其收藏、片单条目、书签和进度记录。设备上的原始文件会保留。"
        StorageHealthCategory.READING_CACHE -> "清理临时图页与图集信息。下次在线阅读时会重新加载。"
        StorageHealthCategory.COVER_CACHE -> "下次浏览时会重新加载封面。"
        StorageHealthCategory.PLAYBACK_CACHES -> "清理流式播放数据和 Seek 会话缓存。下次播放时会重新缓冲。"
        StorageHealthCategory.DIAGNOSTIC_LOGS -> "删除已保存的运行日志和崩溃记录。"
    }

private fun Long.toMiB(): Long = this / (1024L * 1024)
