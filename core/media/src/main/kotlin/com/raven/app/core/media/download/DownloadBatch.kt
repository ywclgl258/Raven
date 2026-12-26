package com.raven.app.core.media.download

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus

internal val ACTIVE_FILE_DOWNLOAD_STATUSES = listOf(
    DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.RETRY_WAIT,
)

/** Only the selection is batched. Each engine rechecks its live task under its own lock. */
internal enum class DownloadBatch(private val code: Int) {
    PAUSE_GALLERIES(0),
    RESUME_GALLERIES(1),
    PENDING_FILES(2),
    RESUME_FILES(3),
    RETRY_FAILED(4),
    BLOCKED_GALLERIES(5),
    ;

    fun select(tasks: List<DownloadItem>, ids: Collection<String>? = null): List<DownloadItem> =
        native(tasks, ids) ?: local(tasks, ids)

    fun native(tasks: List<DownloadItem>, ids: Collection<String>? = null): List<DownloadItem>? =
        RustParsers.request(715, {
            int(code)
            flag(ids != null)
            ids?.let(::strings)
            int(tasks.size)
            tasks.forEach {
                text(it.kind.name)
                text(it.status.name)
                if (ids != null) text(it.id)
            }
        }) {
            val order = indices(tasks.size)
            require((1 until order.size).all { order[it - 1] < order[it] })
            order.map(tasks::get)
        }

    fun local(tasks: List<DownloadItem>, ids: Collection<String>? = null): List<DownloadItem> {
        val targets = ids?.toSet()
        return tasks.filter { task ->
            when (this) {
                PAUSE_GALLERIES -> task.kind.isGallery && task.status in ACTIVE_GALLERY_DOWNLOAD_STATUSES
                RESUME_GALLERIES -> task.kind.isGallery && task.status == DownloadStatus.PAUSED
                PENDING_FILES -> task.kind.offlineMedia && task.status in ACTIVE_FILE_DOWNLOAD_STATUSES
                RESUME_FILES -> task.kind.offlineMedia && task.status == DownloadStatus.PAUSED
                RETRY_FAILED -> task.status == DownloadStatus.FAILED && (targets == null || task.id in targets)
                BLOCKED_GALLERIES -> task.kind.isGallery && task.status == DownloadStatus.QUEUED
            }
        }
    }
}
