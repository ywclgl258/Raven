package com.raven.app.feature.player

import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.download.OfflineMediaHandle
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Adds the current audio work to the shared offline download system (one unit per track). */
internal class AudioWorkLibraryDownload(
    private val coordinatorProvider: (() -> DownloadCoordinator)?,
    private val downloads: AudioWorkDownloads,
    private val detail: () -> VideoDetail?,
    private val scope: CoroutineScope,
    private val message: suspend (String) -> Unit,
) {
    val available: Boolean get() = coordinatorProvider != null

    /** Swaps online track URLs for completed offline files when this work was downloaded. */
    suspend fun offlineDetail(detail: VideoDetail, siteId: SiteId): VideoDetail {
        val coordinator = coordinatorProvider?.invoke() ?: return detail
        val handle = coordinator.findOfflineHandle(siteId, detail.item.id, MediaKind.AUDIO)
            as? OfflineMediaHandle.OfflineAudio ?: return detail
        if (handle.files.isEmpty()) return detail
        return detail.copy(streams = handle.files.map { path ->
            val file = File(path)
            VideoStream(
                quality = file.extension.lowercase().ifBlank { "audio" },
                label = file.nameWithoutExtension,
                url = android.net.Uri.fromFile(file).toString(),
            )
        })
    }

    fun enqueue() {
        val coordinator = coordinatorProvider?.invoke() ?: return
        val spec = downloads.librarySpec(detail()) ?: run {
            scope.launch { message("暂无可下载的音轨") }
            return
        }
        scope.launch {
            runCatching { coordinator.enqueueFile(spec) }
                .onSuccess { message("已加入下载：${spec.title}") }
                .onFailure { message(it.message?.takeIf(String::isNotBlank) ?: "加入下载失败") }
        }
    }
}
