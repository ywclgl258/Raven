package com.raven.app.feature.settings

import coil3.ImageLoader
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.sitespi.SiteRegistry

/** [StorageHealthRepository] 的仓储、诊断与清理依赖。 */
internal data class StorageHealthDependencies(
    val storage: StorageRootManager,
    val downloads: DownloadCoordinator?,
    val downloadState: DownloadStateRepository,
    val localLibrary: LocalLibraryImporter,
    val history: HistoryRepository,
    val shelves: ShelfRepository,
    val reader: GalleryPageRepository,
    val playback: DownloadCaches?,
    val imageLoader: ImageLoader?,
    val siteRegistry: SiteRegistry,
    val diagnostics: FeedbackDiagnosticSource,
    val clearDiagnosticLogs: () -> Unit,
    val dispatchers: AppDispatchers,
    val deleteDownloadForCleanup: suspend (id: String) -> Boolean,
    val privateLibrary: PrivateLibraryAccess? = null,
    val favorites: FavoriteRepository? = null,
    val bookmarks: BookmarkRepository? = null,
    val syncDownloadsFromDisk: suspend () -> Unit = { downloads?.syncFromDisk() },
)
