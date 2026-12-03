package com.raven.app.feature.settings.lansync

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.AtomicFiles
import java.io.File
import java.io.IOException

/** Restores the previous disk index when writing the new index or committing its Room row fails. */
internal suspend fun publishLanMediaSidecar(sidecar: File, write: () -> Unit, commitRow: suspend () -> Unit) {
    val backup = if (sidecar.isFile) File.createTempFile(".lan-sidecar-", ".part", sidecar.parentFile) else null
    var retainBackup = false
    try {
        backup?.let { sidecar.copyTo(it, overwrite = true) }
        try {
            write()
            commitRow()
        } catch (failure: Throwable) {
            try {
                restoreSidecar(sidecar, backup)
            } catch (restoreFailure: Exception) {
                retainBackup = backup != null
                failure.addSuppressed(restoreFailure)
            }
            throw failure
        }
    } finally {
        if (!retainBackup && backup?.exists() == true && !backup.delete()) {
            RavenLog.w("LanMediaSidecar", "Could not remove import sidecar staging")
        }
    }
}

private fun restoreSidecar(sidecar: File, backup: File?) {
    if (sidecar.exists() && !sidecar.isFile) {
        throw IOException("离线下载索引路径已被占用：${sidecar.path}")
    }
    if (backup != null) {
        AtomicFiles.publish(backup, sidecar)
    } else if (sidecar.exists() && !sidecar.delete()) {
        throw IOException("无法移除未提交的离线下载索引：${sidecar.path}")
    }
}
