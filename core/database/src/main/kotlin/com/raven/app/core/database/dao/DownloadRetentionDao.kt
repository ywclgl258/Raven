package com.raven.app.core.database.dao

/** Looks for the Nth newer download in one series, including pinned chapters. */
fun interface DownloadRetentionDao {
    suspend fun hasNewerDownloadsInSeries(
        siteId: String,
        seriesId: String,
        downloadId: String,
        updatedAt: Long,
        createdAt: Long,
        keepCount: Int,
    ): Boolean
}
