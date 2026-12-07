package com.raven.app.core.media.storage

import com.raven.app.core.model.StorageLocation
import java.io.File

/** Concrete filesystem layout for a [StorageLocation], including the legacy private names. */
data class StorageLayout(val location: StorageLocation, val root: File) {
    val videosDir: File get() = if (location == StorageLocation.PRIVATE) root else File(root, "videos")
    val videoCacheDir: File get() = if (location == StorageLocation.PRIVATE) File(root, "downloads") else File(videosDir, "cache")
    val videoMetaDir: File get() = if (location == StorageLocation.PRIVATE) File(root, "download-meta") else File(videosDir, "meta")
    val comicsDir: File get() = if (location == StorageLocation.PRIVATE) File(root, "gallery-downloads") else File(root, "comics")
    /** Offline audio tracks (ASMR): one folder per `site/media`. */
    val audioDir: File get() = if (location == StorageLocation.PRIVATE) File(root, "audio-downloads") else File(root, "audio")
    /** Offline light-novel chapters (JSON), one folder per `site/novel`. */
    val novelDir: File get() = if (location == StorageLocation.PRIVATE) File(root, "novel-downloads") else File(root, "novels")
    val mediaOfflineDirs: List<File> get() = listOf(comicsDir, audioDir, novelDir)
    val localLibraryDir: File get() = File(root, "local-library")
    val manifestFile: File get() = File(root, "library.json")
}

data class StorageStatus(
    val activeLocation: StorageLocation,
    val configuredLocation: StorageLocation,
    val pendingLocation: StorageLocation?,
    val sharedPermissionGranted: Boolean,
    val sharedWritable: Boolean,
    val activePath: String,
    val sharedPath: String?,
    val note: String = "",
)

data class StorageStartupResult(
    val activeLocation: StorageLocation,
    val appliedPending: Boolean = false,
    val adoptedSharedLibrary: Boolean = false,
    val notice: String? = null,
)

/** Media3 cache verification is reported by the cache owner separately from gallery files and sidecars. */
data class StorageMigrationResult(
    val copiedFiles: Int,
    val skippedFiles: Int,
    val totalBytes: Long,
    val pendingLocation: StorageLocation,
    val summary: String,
    val videoCachesVerified: Boolean = false,
)
