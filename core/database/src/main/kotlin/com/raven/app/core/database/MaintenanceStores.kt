package com.raven.app.core.database

import com.raven.app.core.database.dao.DownloadItemDao
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.dao.ReadingProgressDao
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.entity.ReadingProgressEntity

/** Offline cleanup and scheduled maintenance consume injected DAOs directly. */
internal class MaintenanceLibraryQueries(
    private val tx: DatabaseTransactionRunner,
    private val dao: LibraryQueryDao,
) : LibraryQueryDao by dao {
    override suspend fun hasNewerDownloadsInSeries(
        siteId: String,
        seriesId: String,
        downloadId: String,
        updatedAt: Long,
        createdAt: Long,
        keepCount: Int,
    ): Boolean = tx.read(
        Select.NewerDownloadsInSeries,
        siteId, updatedAt, updatedAt, createdAt, createdAt, downloadId, seriesId, keepCount,
        native = { exists(it) },
    ) {
        dao.hasNewerDownloadsInSeries(siteId, seriesId, downloadId, updatedAt, createdAt, keepCount)
    }
}

internal class MaintenanceDownloads(
    private val tx: DatabaseTransactionRunner,
    private val dao: DownloadItemDao,
) : DownloadItemDao by dao {
    override suspend fun getById(id: String): DownloadItemEntity? =
        tx.read(Select.Download, id, native = { download(it) }) { dao.getById(id) }

    override suspend fun getAll(): List<DownloadItemEntity> =
        tx.read(Select.Downloads, native = { downloads(it) }) { dao.getAll() }

    override suspend fun autoCleanupCandidates(
        cutoff: Long,
        hiddenSites: List<String>,
        downloadId: String?,
    ): List<DownloadItemEntity> = tx.read(
        Select.CleanupCandidates,
        downloadId, downloadId, *hiddenSites.toTypedArray(), cutoff, cutoff, cutoff,
        native = { downloads(it) },
    ) { dao.autoCleanupCandidates(cutoff, hiddenSites, downloadId) }
}

internal class MaintenanceReading(
    private val tx: DatabaseTransactionRunner,
    private val dao: ReadingProgressDao,
) : ReadingProgressDao by dao {
    override suspend fun getOne(siteId: String, mediaId: String): ReadingProgressEntity? =
        tx.read(Select.Reading, siteId, mediaId, native = { reading(it) }) { dao.getOne(siteId, mediaId) }

    override suspend fun getAll(): List<ReadingProgressEntity> =
        tx.read(Select.Readings, native = { loadReadingProgress(it) }) { dao.getAll() }
}

internal class MaintenanceInbox(
    private val tx: DatabaseTransactionRunner,
    private val dao: UpdateInboxDao,
) : UpdateInboxDao by dao {
    override suspend fun prune(limit: Int) {
        tx.write(Change.PruneInbox, limit) ?: dao.prune(limit)
    }
}
