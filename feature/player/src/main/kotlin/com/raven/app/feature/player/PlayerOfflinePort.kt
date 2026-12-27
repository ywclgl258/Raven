package com.raven.app.feature.player

import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.download.OfflineMediaHandle
import com.raven.app.core.media.storage.LocalBook
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import java.io.File
import kotlinx.coroutines.flow.Flow

/**
 * Abstraction over [DownloadCoordinator] and [LocalLibraryImporter] for offline lookup,
 * video download enqueueing, and local imported video resolution.
 */
interface PlayerOfflinePort {
    suspend fun deleteCompleted(item: DownloadItem): Boolean

    fun observeDownloadsByMedia(siteId: SiteId, mediaId: String): Flow<List<DownloadItem>>

    suspend fun findOfflineHandle(siteId: SiteId, mediaId: String, kind: MediaKind): OfflineMediaHandle?

    fun enqueueVideo(
        item: MediaItem,
        stream: VideoStream,
        groupName: String = "",
        authors: List<AuthorRef> = emptyList(),
        description: String = "",
    ): String

    suspend fun enqueueVideoWithPreferredQuality(
        item: MediaItem,
        groupName: String = "",
        authors: List<AuthorRef> = emptyList(),
        description: String = "",
    ): String

    fun getLocalBook(bookId: String): LocalBook?

    fun getLocalVideoFile(bookId: String): File?

    fun localBookToMediaItem(book: LocalBook): MediaItem
}

class CoordinatorPlayerOfflinePort(
    private val downloadCoordinator: DownloadCoordinator,
    private val localLibraryImporter: LocalLibraryImporter,
) : PlayerOfflinePort {
    override suspend fun deleteCompleted(item: DownloadItem): Boolean = downloadCoordinator.deleteCompleted(item)

    override fun observeDownloadsByMedia(siteId: SiteId, mediaId: String): Flow<List<DownloadItem>> =
        downloadCoordinator.observeByMedia(siteId, mediaId)

    override suspend fun findOfflineHandle(
        siteId: SiteId,
        mediaId: String,
        kind: MediaKind,
    ): OfflineMediaHandle? = downloadCoordinator.findOfflineHandle(siteId, mediaId, kind)

    override fun enqueueVideo(
        item: MediaItem,
        stream: VideoStream,
        groupName: String,
        authors: List<AuthorRef>,
        description: String,
    ): String = downloadCoordinator.enqueueVideo(item, stream, groupName = groupName, authors = authors, description = description)

    override suspend fun enqueueVideoWithPreferredQuality(
        item: MediaItem,
        groupName: String,
        authors: List<AuthorRef>,
        description: String,
    ): String = downloadCoordinator.enqueueVideoWithPreferredQuality(
        item,
        groupName = groupName,
        authors = authors,
        description = description,
    )

    override fun getLocalBook(bookId: String): LocalBook? = localLibraryImporter.getBook(bookId)

    override fun getLocalVideoFile(bookId: String): File? = localLibraryImporter.getVideoFile(bookId)

    override fun localBookToMediaItem(book: LocalBook): MediaItem =
        localLibraryImporter.toMediaItem(book)
}
