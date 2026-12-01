package com.raven.app.feature.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.raven.app.core.common.AppDispatchers
import java.io.ByteArrayOutputStream
import java.io.IOException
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
        val uri = Uri.parse(documentUri)
        val resolver = context.applicationContext.contentResolver
        val out = resolver.openOutputStream(uri, "wt")
            ?: throw IOException("无法打开所选目标文件进行写入")
        out.use { stream ->
            stream.write(bytes)
            stream.flush()
        }
    }

    override suspend fun readBytes(documentUri: String, maxBytes: Int): ByteArray = withContext(dispatchers.io) {
        val uri = Uri.parse(documentUri)
        val resolver = context.applicationContext.contentResolver
        val input = resolver.openInputStream(uri)
            ?: throw IOException("无法读取所选备份文件")
        input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (out.size() + read > maxBytes) {
                    throw IOException("备份文件超过最大体积上限，已停止读取")
                }
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
    }

    override fun releaseUriGrant(documentUri: String) {
        runCatching {
            val uri = Uri.parse(documentUri)
            val resolver = context.applicationContext.contentResolver
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            resolver.releasePersistableUriPermission(uri, flags)
        }
    }
}
