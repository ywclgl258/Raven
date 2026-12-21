package com.raven.app.feature.settings

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.ResponseStreams
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Storage Access Framework I/O behind URI strings so the backup ViewModel can run in JVM tests. */
interface BackupSafBridge {
    suspend fun writeBytes(documentUri: String, bytes: ByteArray)
    suspend fun readBytes(documentUri: String, maxBytes: Int): ByteArray
    fun releaseUriGrant(documentUri: String)
}

class AndroidBackupSafBridge(
    private val context: Context,
    private val dispatchers: AppDispatchers,
) : BackupSafBridge {

    override suspend fun writeBytes(documentUri: String, bytes: ByteArray) = withContext(dispatchers.io) {
        val uri = documentUri.toUri()
        val resolver = context.applicationContext.contentResolver
        val out = resolver.openOutputStream(uri, "wt")
            ?: throw IOException("无法打开所选目标文件进行写入")
        out.use { stream ->
            stream.write(bytes)
            stream.flush()
        }
    }

    override suspend fun readBytes(documentUri: String, maxBytes: Int): ByteArray = withContext(dispatchers.io) {
        val uri = documentUri.toUri()
        val resolver = context.applicationContext.contentResolver
        val input = resolver.openInputStream(uri)
            ?: throw IOException("无法读取所选备份文件")
        val jobContext = currentCoroutineContext()
        input.use { stream ->
            ResponseStreams.readBounded(stream, maxBytes, "备份文件超过最大体积上限，已停止读取") {
                jobContext.ensureActive()
            }
        }
    }

    override fun releaseUriGrant(documentUri: String) {
        runCatching {
            val uri = documentUri.toUri()
            val resolver = context.applicationContext.contentResolver
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            resolver.releasePersistableUriPermission(uri, flags)
        }
    }
}
