package com.raven.app.v2

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.shared.bridge.port.AuthBrowserPhase
import com.raven.app.shared.bridge.port.AuthBrowserPort
import com.raven.app.shared.bridge.port.AuthBrowserRequest
import com.raven.app.shared.bridge.port.AuthBrowserResult
import com.raven.app.shared.bridge.port.FileSystemPort
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android [FileSystemPort] backed by SAF document picker callbacks, `content://` + local file I/O
 * (atomic temp rename for local writes), and `FileProvider` for reveal actions.
 */
class AndroidFileSystemPort(
    private val context: Context,
    private val bookPicker: suspend (Boolean) -> String?,
    private val openPicker: (suspend (mimeTypes: Array<String>) -> String?)? = null,
    private val savePicker: (suspend (suggestedName: String) -> String?)? = null,
) : FileSystemPort {
    override suspend fun pickLocalBook(folder: Boolean): String? = bookPicker(folder)

    override suspend fun pickOpenFile(title: String, extensions: List<String>): String? {
        val picker = openPicker ?: return null
        val mimeTypes = if (extensions.isEmpty()) arrayOf("*/*") else extensions.map(::extensionToMime).toTypedArray()
        return picker(mimeTypes)
    }

    override suspend fun pickSaveFile(title: String, suggestedName: String, extension: String): String? {
        val picker = savePicker ?: return null
        val fileName = if (extension.isBlank() || suggestedName.endsWith(".$extension", ignoreCase = true)) {
            suggestedName
        } else {
            "$suggestedName.$extension"
        }
        return picker(fileName)
    }

    override suspend fun readBytes(path: String): ByteArray = withContext(Dispatchers.IO) {
        if (path.startsWith("content://")) {
            val uri = path.toUri()
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IOException("Unable to open content URI for reading: $path")
        } else {
            File(path).readBytes()
        }
    }

    override suspend fun writeBytes(path: String, bytes: ByteArray): Unit = withContext(Dispatchers.IO) {
        if (path.startsWith("content://")) {
            val uri = path.toUri()
            val out = context.contentResolver.openOutputStream(uri, "wt")
                ?: throw IOException("Unable to open content URI for writing: $path")
            out.use { it.write(bytes) }
        } else {
            val target = File(path)
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    override fun revealInFileManager(path: String): Boolean {
        return try {
            val uri = if (path.startsWith("content://")) {
                path.toUri()
            } else {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(path))
            }
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "resource/folder")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            RavenLog.w(TAG, "Unable to reveal path in file manager: $path", e)
            false
        }
    }

    private fun extensionToMime(ext: String): String = when (ext.lowercase()) {
        "cbz", "zip" -> "application/zip"
        "rvnbk", "bin", "bak" -> "application/octet-stream"
        "json" -> "application/json"
        "mp4" -> "video/mp4"
        else -> "*/*"
    }

    private companion object {
        const val TAG = "AndroidFileSystemPort"
    }
}

/**
 * Android [AuthBrowserPort] delegating isolated sign-in to v1's `SiteAuthActivity` WebView shell.
 */
class AndroidAuthBrowserPort(
    private val launchSiteAuth: suspend (siteId: SiteId) -> Boolean,
) : AuthBrowserPort {
    override suspend fun authenticate(request: AuthBrowserRequest): AuthBrowserResult {
        return try {
            val launched = launchSiteAuth(SiteId(request.siteId))
            if (launched) {
                AuthBrowserResult.Cancelled
            } else {
                AuthBrowserResult.Failed(AuthBrowserPhase.RESETTING, "未能启动站点认证页面")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            RavenLog.w(TAG, "Site auth launch failed for ${request.siteId}", e)
            AuthBrowserResult.Failed(AuthBrowserPhase.RESETTING, e.message ?: "启动认证失败")
        }
    }

    private companion object {
        const val TAG = "AndroidAuthBrowserPort"
    }
}
