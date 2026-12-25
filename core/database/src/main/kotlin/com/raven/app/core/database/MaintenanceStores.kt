package com.raven.app.core.database

import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.entity.ReadingProgressEntity

/**
 * Rust-backed maintenance query/mutation stores exposed to `:core:media` and `:app` so
 * offline cleanup and scheduled maintenance never touch Room DAOs in production.
 */
class MaintenanceLibraryQueries(
    private val tx: DatabaseTransactionRunner,
) {
    suspend fun hasNewerDownloadsInSeries(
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
    ) { error("Rust SQLite runner required for MaintenanceLibraryQueries") }
}

class MaintenanceDownloads(
    private val tx: DatabaseTransactionRunner,
) {
    suspend fun getById(id: String): DownloadItemEntity? =
        tx.read(Select.Download, id, native = { download(it) }) {
            error("Rust SQLite runner required for MaintenanceDownloads")
        }

    suspend fun getAll(): List<DownloadItemEntity> =
        tx.read(Select.Downloads, native = { downloads(it) }) {
            error("Rust SQLite runner required for MaintenanceDownloads")
        }

    suspend fun autoCleanupCandidates(
        cutoff: Long,
        hiddenSites: List<String>,
        downloadId: String? = null,
    ): List<DownloadItemEntity> = tx.read(
        Select.CleanupCandidates,
        downloadId, downloadId, *hiddenSites.toTypedArray(), cutoff, cutoff, cutoff,
        native = { downloads(it) },
    ) { error("Rust SQLite runner required for MaintenanceDownloads") }
}

class MaintenanceReading(
    private val tx: DatabaseTransactionRunner,
) {
    suspend fun getOne(siteId: String, mediaId: String): ReadingProgressEntity? =
        tx.read(Select.Reading, siteId, mediaId, native = { reading(it) }) {
            error("Rust SQLite runner required for MaintenanceReading")
        }

    suspend fun getAll(): List<ReadingProgressEntity> =
        tx.read(Select.Readings, native = { loadReadingProgress(it) }) {
            error("Rust SQLite runner required for MaintenanceReading")
        }
}

class MaintenanceInbox(
    private val tx: DatabaseTransactionRunner,
) {
    suspend fun prune(limit: Int) {
        checkNotNull(tx.write(Change.PruneInbox, limit)) {
            "Rust SQLite runner required for MaintenanceInbox"
        }
    }
}
