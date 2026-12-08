package com.raven.app.core.media.storage

import android.content.Context
import android.content.Intent
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** Entry point for storage roots, portable download indexes, and deferred migration. */
class StorageRootManager(
    context: Context?,
    settingsDataStore: SettingsDataStore?,
    privateRootOverride: File? = null,
    sharedRootOverride: File? = null,
    sharedPermissionProvider: (() -> Boolean)? = null,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    clockMs: () -> Long = System::currentTimeMillis,
    privateLibrary: PrivateLibraryAccess? = null,
    private val downloadSpaceProvider: (File) -> Long = ::downloadAvailableBytes,
) {
    constructor(
        context: Context,
        settingsDataStore: SettingsDataStore,
        privateLibrary: PrivateLibraryAccess,
        dispatchers: AppDispatchers = DefaultAppDispatchers(),
    ) : this(
        context = context.applicationContext,
        settingsDataStore = settingsDataStore,
        privateRootOverride = null,
        sharedRootOverride = null,
        sharedPermissionProvider = null,
        dispatchers = dispatchers,
        privateLibrary = privateLibrary,
    )

    private val directories = StorageDirectories(context, privateRootOverride, sharedRootOverride, sharedPermissionProvider)
    private val location = StorageLocationState(directories, settingsDataStore, privateLibrary)
    private val knownSharedComics = LinkedHashSet<String>()
    private val sidecars = StorageSidecarIndex(context, clockMs, ::noteSharedGallery)

    val privateRoot: File get() = directories.privateRoot
    val sharedRoot: File? get() = directories.sharedRoot
    val sidecarRevision: StateFlow<Long> get() = sidecars.revision

    @Volatile
    var isMigrating: Boolean = false
        private set

    val canWriteDownloads: Boolean get() = !isMigrating && location.pending == null

    fun checkDownloadsAllowed() {
        check(!isMigrating) { "下载目录正在迁移中，请稍候" }
        check(location.pending == null) { "下载位置已准备切换，请重启应用后继续下载" }
    }

    @Synchronized
    fun beginMigration() {
        check(!isMigrating && location.pending == null) { "下载位置正在切换，请重启应用后再操作" }
        isMigrating = true
    }

    @Synchronized
    fun endMigration() {
        isMigrating = false
    }

    fun isSharedSupported(): Boolean = sharedRoot != null
    fun isSharedPermissionGranted(): Boolean = directories.isSharedPermissionGranted()
    fun isSharedWritable(createDirectories: Boolean = true): Boolean = directories.isSharedWritable(createDirectories)
    fun permissionIntent(): Intent? = directories.permissionIntent()
    fun status(): StorageStatus = location.status()
    suspend fun statusAsync(): StorageStatus = withContext(dispatchers.io) { status() }

    /** Applies the deferred root before any Media3 cache opens. */
    suspend fun applyPendingOnColdStart(): StorageStartupResult = withContext(dispatchers.io) { location.applyPending() }

    fun activeLocation(): StorageLocation = location.active
    fun layout(): StorageLayout = layoutOf(activeLocation())
    fun layoutOf(location: StorageLocation): StorageLayout = directories.layoutOf(location)
    fun ensure(location: StorageLocation = activeLocation()): StorageLayout = directories.ensure(location)
    fun readableLayouts(): List<StorageLayout> = directories.readableLayouts()

    fun resolveSourceLayout(sourceRootPath: String): StorageLayout {
        if (sourceRootPath.isBlank()) return layout()
        val canonical = File(sourceRootPath).canonicalPath
        return readableLayouts().firstOrNull { it.root.canonicalPath == canonical }
            ?: error("下载来源目录不可用，请检查存储权限")
    }

    fun isSharedSource(path: String): Boolean = directories.isSharedSource(path)
    internal suspend fun checkSharedStoragePrivacy() = location.checkSharedStoragePrivacy()
    suspend fun requestDeferredSwitch(target: StorageLocation) = location.requestDeferredSwitch(target)

    fun noteSharedGallery(relativeFolder: String) {
        if (relativeFolder.isBlank()) return
        synchronized(knownSharedComics) { knownSharedComics.add(relativeFolder) }
    }

    fun forgetSharedGallery(relativeFolder: String) {
        if (relativeFolder.isBlank()) return
        synchronized(knownSharedComics) { knownSharedComics.remove(relativeFolder) }
    }

    fun galleryRemovalLayouts(sourceRoot: String = "", knownRoot: String = "", relativeFolder: String = ""): List<StorageLayout> {
        val hasSharedCopy = if (sourceRoot.isNotBlank()) isSharedSource(sourceRoot)
            else isSharedSource(knownRoot) || hasKnownSharedGallery(relativeFolder)
        check(!hasSharedCopy || isSharedPermissionGranted()) { "公共下载目录权限不可用，请重新授权后重试删除" }
        return if (sourceRoot.isBlank()) readableLayouts() else listOf(resolveSourceLayout(sourceRoot))
    }

    private fun hasKnownSharedGallery(relativeFolder: String): Boolean {
        if (relativeFolder.isBlank()) return false
        val tracked = synchronized(knownSharedComics) { relativeFolder in knownSharedComics }
        return tracked || (sharedRoot != null && File(layoutOf(StorageLocation.SHARED).comicsDir, relativeFolder).exists())
    }

    fun videoSidecarFile(siteId: SiteId, mediaId: String, quality: String, layout: StorageLayout = ensure()): File =
        sidecars.videoFile(siteId, mediaId, quality, layout)

    fun comicSidecarFile(siteId: SiteId, mediaId: String, layout: StorageLayout = ensure()): File =
        sidecars.comicFile(siteId, mediaId, layout)

    fun writeVideoSidecar(record: DiskSidecarRecord, layout: StorageLayout? = null) = sidecars.writeVideo(record, layout ?: ensure())
    fun writeComicSidecar(record: DiskSidecarRecord, layout: StorageLayout? = null) = sidecars.writeComic(record, layout ?: ensure())
    fun removeVideoSidecar(siteId: SiteId, mediaId: String, quality: String) = sidecars.removeVideo(siteId, mediaId, quality, readableLayouts())

    fun removeComicSidecar(siteId: SiteId, mediaId: String, sourceRoot: String = "") {
        val layouts = if (sourceRoot.isBlank()) readableLayouts() else listOf(resolveSourceLayout(sourceRoot))
        sidecars.removeComic(siteId, mediaId, layouts)
    }

    fun readSidecar(file: File): DiskSidecarRecord? = sidecars.read(file)

    suspend fun scanDiskSidecars(
        isVideoCached: (cacheKey: String, sourceRoot: String) -> Boolean,
        inspectComicFolder: (siteId: SiteId, folder: File, sourceRoot: String) -> DiskSidecarRecord? = { _, _, _ -> null },
    ): List<DiskSidecarRecord> = withContext(dispatchers.io) {
        sidecars.scan(readableLayouts(), isVideoCached, inspectComicFolder)
    }

    /** Keeps the private copy and reserves the new root only after every file verifies. */
    suspend fun migratePrivateToShared(
        copyVideos: suspend () -> Unit,
        isCompleteComicBook: (File) -> Boolean = { folder -> File(folder, "complete").isFile && File(folder, "book.json").isFile },
        onProgress: (doneBytes: Long, totalBytes: Long, currentFileName: String) -> Unit = { _, _, _ -> },
    ): StorageMigrationResult = withContext(dispatchers.io) {
        check(isSharedPermissionGranted()) { "请先授予公共目录存储权限" }
        checkSharedStoragePrivacy()
        val result = migrateStorageFiles(
            source = layoutOf(StorageLocation.PRIVATE),
            destination = layoutOf(StorageLocation.SHARED),
            createDestination = { ensure(StorageLocation.SHARED) },
            copyVideos = copyVideos,
            isCompleteComicBook = isCompleteComicBook,
            readSidecar = sidecars::read,
            noteSharedGallery = ::noteSharedGallery,
            onProgress = onProgress,
        )
        requestDeferredSwitch(result.pendingLocation)
        result
    }

    internal fun atomicWriteText(
        target: File,
        text: String,
        renameFile: (from: File, to: File) -> Boolean = File::renameTo,
    ) = sidecars.atomicWriteText(target, text, renameFile)

    /** Bytes currently writable on the active download root. */
    fun availableDownloadSpace(): Long = downloadSpaceProvider(layout().root)

    /**
     * Fails fast before enqueuing a download when the active root has less than
     * [DOWNLOAD_SPACE_RESERVE_BYTES] free. The reserve keeps room for manifests, sidecars and
     * partial files so a nearly full volume does not fill up mid-transfer.
     */
    fun requireDownloadSpace(minBytes: Long = DOWNLOAD_SPACE_RESERVE_BYTES) {
        checkDownloadsAllowed()
        val available = availableDownloadSpace()
        check(available >= minBytes) {
            "可用存储空间不足：剩余 ${available / MIB} MiB，至少需要 ${minBytes / MIB} MiB 才能开始下载"
        }
    }

    companion object {
        const val SHARED_FOLDER_NAME: String = "Raven"
        const val DOWNLOAD_SPACE_RESERVE_BYTES: Long = 64L * 1024L * 1024L
        private const val MIB: Long = 1024L * 1024L

        fun directChild(parent: File, child: File): Boolean = try {
            child.canonicalFile == File(parent.canonicalFile, child.name) && child.absoluteFile.parentFile == parent.absoluteFile
        } catch (error: IOException) {
            RavenLog.w("StorageRootManager", "Unable to verify download path containment", error)
            false
        } catch (error: SecurityException) {
            RavenLog.w("StorageRootManager", "Unable to access download path", error)
            false
        }

        fun sha256Hex(raw: String): String = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8)).toDigestHex()

        fun safeFileName(raw: String): String {
            val cleaned = raw.map { if (it.isLetterOrDigit() || it in "._-") it else '_' }.joinToString("").take(64)
            return "$cleaned-${sha256Hex(raw).take(8)}"
        }
    }
}

internal fun ByteArray.toDigestHex(): String = joinToString("") { byte -> String.format(Locale.ROOT, "%02x", byte) }
