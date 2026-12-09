package com.raven.app.core.media.storage

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.sitespi.suspendRunCatching
import java.io.File
import java.io.IOException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Owns the active root and persisted cold-start switch reservation. */
internal class StorageLocationState(
    private val directories: StorageDirectories,
    private val settings: SettingsDataStore?,
    private val privateLibrary: PrivateLibraryAccess?,
) {
    private data class Binding(
        val active: StorageLocation = StorageLocation.PRIVATE,
        val configured: StorageLocation = StorageLocation.PRIVATE,
        val pending: StorageLocation? = null,
        val notice: String? = null,
    )

    @Volatile
    private var binding = Binding()
    private val updates = Mutex()
    val active: StorageLocation get() = binding.active
    val pending: StorageLocation? get() = binding.pending

    suspend fun applyPending(): StorageStartupResult = updates.withLock {
        val persisted = settings?.readPersistedSettings()
        val current = binding
        val storedLocation = persisted?.storageLocation ?: current.configured
        val storedPending = if (persisted == null) current.pending else persisted.pendingStorageLocation
        if (storedPending != null) return@withLock applyPending(storedPending)

        val adopt = storedLocation == StorageLocation.PRIVATE && canAdoptShared() && !sharedStorageBlockedByPrivacy()
        val active = when {
            adopt -> StorageLocation.SHARED
            storedLocation == StorageLocation.SHARED && !directories.isSharedWritable(true) -> StorageLocation.PRIVATE
            else -> storedLocation
        }
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            if (adopt) settings?.downloads?.setStorageLocation(StorageLocation.SHARED)
            binding = binding.copy(active = active, configured = if (adopt) StorageLocation.SHARED else storedLocation, pending = null)
        }
        StorageStartupResult(active, adoptedSharedLibrary = adopt)
    }

    private suspend fun applyPending(target: StorageLocation): StorageStartupResult {
        val blockedByPrivacy = target == StorageLocation.SHARED && sharedStorageBlockedByPrivacy()
        val writable = target == StorageLocation.PRIVATE || (!blockedByPrivacy && directories.isSharedWritable(true))
        val resolved = if (writable) target else StorageLocation.PRIVATE
        val notice = when {
            blockedByPrivacy -> "$SHARED_PRIVACY_NOTICE。已继续使用应用内存储。"
            !writable -> SWITCH_FAILED_NOTICE
            else -> null
        }
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            settings?.downloads?.setStorageLocation(resolved)
            settings?.downloads?.setPendingStorageLocation(null)
            binding = Binding(resolved, resolved, notice = notice)
        }
        return StorageStartupResult(resolved, appliedPending = writable, notice = notice)
    }

    fun status(): StorageStatus {
        val granted = directories.isSharedPermissionGranted()
        val writable = granted && directories.isSharedWritable(false)
        val (active, configured, pending, startupNotice) = binding
        val note = when {
            startupNotice != null -> startupNotice
            directories.sharedRoot == null -> "未检测到可写的外部存储卷"
            pending != null -> "已准备好切换到${if (pending == StorageLocation.SHARED) "公共目录" else "应用内存储"}，重启应用后生效"
            configured == StorageLocation.SHARED && !granted -> "所有文件访问权限已被撤销，请重新授权或切回应用内存储"
            configured == StorageLocation.SHARED && !writable -> "公共目录不可写，已暂存至应用内存储"
            else -> ""
        }
        return StorageStatus(active, configured, pending, granted, writable, directories.layoutOf(active).root.path, directories.sharedRoot?.path, note)
    }

    suspend fun checkSharedStoragePrivacy() {
        check(!sharedStorageBlockedByPrivacy()) { SHARED_PRIVACY_NOTICE }
    }

    suspend fun requestDeferredSwitch(target: StorageLocation) = updates.withLock {
        if (target == StorageLocation.SHARED) {
            check(directories.isSharedPermissionGranted()) { "请先授予公共目录存储权限" }
            checkSharedStoragePrivacy()
        }
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            settings?.downloads?.setPendingStorageLocation(target)
            binding = binding.copy(pending = target)
        }
    }

    // A combined Media3 cache can contain private spans without a Room projection row.
    private suspend fun sharedStorageBlockedByPrivacy(): Boolean = privateLibrary?.hasPersistedPrivateData()
        ?: (settings?.readPersistedSettings()?.hiddenSiteIds?.isNotEmpty() == true)

    private fun canAdoptShared(): Boolean = suspendRunCatching {
        directories.isSharedPermissionGranted() &&
            !hasLibraryContent(directories.layoutOf(StorageLocation.PRIVATE), includeVideoSpans = true) &&
            hasLibraryContent(directories.layoutOf(StorageLocation.SHARED), includeVideoSpans = false)
    }.onFailure { RavenLog.w("StorageLocationState", "Unable to inspect library for storage adoption", it) }.getOrDefault(false)

    private fun hasLibraryContent(layout: StorageLayout, includeVideoSpans: Boolean): Boolean {
        val videoMeta = layout.videoMetaDir.listFiles()
        if (videoMeta == null && layout.videoMetaDir.isDirectory) throw IOException("Unable to list video index")
        return layout.comicsDir.walkTopDown().onFail { _, error -> throw error }.any { it.isFile && it.name == "book.json" } ||
            videoMeta.orEmpty().any { it.isFile && it.name.endsWith(".json") } ||
            (includeVideoSpans && layout.videoCacheDir.walkTopDown().onFail { _, error -> throw error }.any { it.isFile && it.extension == "exo" })
    }

    private companion object {
        const val SHARED_PRIVACY_NOTICE = "当前隐私设置不允许将下载迁移至公共目录"
        const val SWITCH_FAILED_NOTICE = "公共目录不可用，已继续使用应用内存储。现有文件保留，可在下载位置中重试。"
    }
}
