package com.raven.app.feature.settings.lansync

import com.raven.app.core.common.log.RavenLog
import java.io.File
import java.io.IOException

/** Restores the disk index if publishing the corresponding Room row fails. */
internal suspend fun publishLanMediaSidecar(sidecar: File, write: () -> Unit, commitRow: suspend () -> Unit) {
    val backup = if (sidecar.isFile) File.createTempFile(".lan-sidecar-", ".part", sidecar.parentFile) else null
    var retainBackup = false
    try {
        backup?.let { sidecar.copyTo(it, overwrite = true) }
        write()
        try {
            commitRow()
        } catch (failure: Throwable) {
            val restored = if (backup == null) !sidecar.exists() || sidecar.delete() else backup.renameTo(sidecar)
            if (!restored) {
                retainBackup = true
                failure.addSuppressed(IOException("无法还原原有离线下载索引"))
            }
            throw failure
        }
    } finally {
        if (!retainBackup && backup?.exists() == true && !backup.delete()) {
            RavenLog.w("LanMediaSidecar", "Could not remove import sidecar staging")
        }
    }
}
