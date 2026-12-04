package com.raven.app.core.media.storage

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.sitespi.suspendRunCatching
import java.io.File

/** Android volume discovery, permissions, and filesystem layout. */
internal class StorageDirectories(
    private val context: Context?,
    privateRootOverride: File?,
    private val sharedRootOverride: File?,
    private val sharedPermissionProvider: (() -> Boolean)?,
) {
    val privateRoot: File = privateRootOverride
        ?: checkNotNull(context?.applicationContext?.filesDir) { "Context or privateRootOverride required" }
    val sharedRoot: File? = sharedRootOverride ?: externalRoot()?.let { File(it, StorageRootManager.SHARED_FOLDER_NAME) }

    @Suppress("DEPRECATION")
    private fun externalRoot(): File? = suspendRunCatching { Environment.getExternalStorageDirectory() }
        .onFailure { RavenLog.d("StorageDirectories", "External storage volume unavailable (${it.javaClass.simpleName})") }
        .getOrNull()

    fun layoutOf(location: StorageLocation): StorageLayout = StorageLayout(
        location, if (location == StorageLocation.SHARED) sharedRoot ?: privateRoot else privateRoot,
    )

    fun readableLayouts(): List<StorageLayout> = buildList {
        if (isSharedPermissionGranted() && sharedRoot != null) add(layoutOf(StorageLocation.SHARED))
        add(layoutOf(StorageLocation.PRIVATE))
    }.distinctBy { it.root.canonicalPath }

    fun isSharedPermissionGranted(): Boolean {
        if (sharedRoot == null) return false
        sharedPermissionProvider?.let { return it() }
        if (sharedRootOverride != null) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return suspendRunCatching { Environment.isExternalStorageManager() }
                .onFailure { RavenLog.d("StorageDirectories", "Shared permission check failed (${it.javaClass.simpleName})") }
                .getOrDefault(false)
        }
        return context != null && ContextCompat.checkSelfPermission(
            context, Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isSharedSource(path: String): Boolean {
        val root = sharedRoot ?: return false
        if (path.isBlank()) return false
        return suspendRunCatching { root.canonicalFile == File(path).canonicalFile }
            .onFailure { RavenLog.w("StorageDirectories", "Unable to resolve shared download root", it) }
            .getOrDefault(false)
    }

    fun ensure(location: StorageLocation): StorageLayout {
        val target = layoutOf(location)
        val directories = if (location == StorageLocation.SHARED) {
            listOf(target.root, target.videosDir, target.videoCacheDir, target.videoMetaDir, target.comicsDir)
        } else {
            listOf(target.videoCacheDir, target.videoMetaDir, target.comicsDir, target.localLibraryDir)
        }
        directories.forEach { dir -> check(dir.mkdirs() || dir.isDirectory) { "无法创建下载目录：${dir.path}" } }
        if (location == StorageLocation.SHARED) {
            val nomedia = File(target.root, ".nomedia")
            if (!nomedia.isFile) {
                suspendRunCatching { nomedia.writeText("") }
                    .onFailure { RavenLog.w("StorageDirectories", "Unable to create shared storage media-scan marker", it) }
            }
        }
        return target
    }

    fun isSharedWritable(createDirectories: Boolean): Boolean = suspendRunCatching {
        if (!isSharedPermissionGranted() || sharedRoot == null) return false
        val target = if (createDirectories) ensure(StorageLocation.SHARED) else layoutOf(StorageLocation.SHARED)
        val dirs = listOf(target.root, target.videoCacheDir, target.videoMetaDir, target.comicsDir)
        for (dir in dirs) {
            if (!dir.isDirectory) return false
            val probe = File.createTempFile(".raven-write-probe-", null, dir)
            try {
                probe.writeText("1")
            } finally {
                if (!probe.delete() && probe.exists()) RavenLog.w("StorageDirectories", "Unable to remove write probe")
            }
        }
        true
    }.onFailure { RavenLog.w("StorageDirectories", "Unable to write to shared storage", it) }.getOrDefault(false)

    fun permissionIntent(): Intent? {
        val appContext = context?.applicationContext ?: return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val packageUri = Uri.fromParts("package", appContext.packageName, null)
        val appSpecific = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri)
        return appSpecific.takeIf { it.resolveActivity(appContext.packageManager) != null }
            ?: Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
    }
}
