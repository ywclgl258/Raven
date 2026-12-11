package com.raven.app.core.media.download

import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.media.download.file.FileDownloadEngine
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager

/** 三种下载引擎。 */
data class DownloadEngines(
    val video: VideoDownloadEngine,
    val gallery: GalleryDownloadEngine,
    val file: FileDownloadEngine,
)

/** 下载协调器依赖的存储、缓存与偏好设施。 */
data class DownloadInfrastructure(
    val storageRootManager: StorageRootManager,
    val downloadCaches: DownloadCaches,
    val galleryPageRepository: GalleryPageRepository,
    val localLibraryImporter: LocalLibraryImporter,
    val settingsDataStore: SettingsDataStore,
)
