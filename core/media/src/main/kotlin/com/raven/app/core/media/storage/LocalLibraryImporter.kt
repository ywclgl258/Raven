package com.raven.app.core.media.storage

import android.content.Context
import android.net.Uri
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.dao.LocalMediaMetadataDao
import com.raven.app.core.media.reader.ImageStructureValidator
import com.raven.app.core.model.LocalMediaMetadata
import com.raven.app.core.sitespi.NovelSource
import com.raven.app.core.model.MediaItem
import com.raven.app.core.sitespi.suspendRunCatching
import java.io.File
import java.io.InputStream
import java.util.Locale
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** Imports archives, folders, and videos and exposes the app-owned local library. */
class LocalLibraryImporter(
    context: Context?,
    rootDir: File,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    requireAndroidImageDecoder: Boolean = true,
    private val freeSpaceProvider: (File) -> Long = ::availableStorageBytes,
    videoThumbExtractor: ((File, File) -> Boolean)? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
    metadataDao: LocalMediaMetadataDao? = null,
) {
    constructor(
        context: Context,
        dispatchers: AppDispatchers = DefaultAppDispatchers(),
        metadataDao: LocalMediaMetadataDao? = null,
    ) : this(
        context = context.applicationContext,
        rootDir = File(context.applicationContext.filesDir, "local-library"),
        dispatchers = dispatchers,
        metadataDao = metadataDao,
    )

    private val catalog = LocalLibraryCatalog(rootDir, clockMs, requireAndroidImageDecoder, metadataDao)
    private val localNovels = LocalNovelStore(catalog)
    private val writer = LocalImportWriter(catalog, freeSpaceProvider, requireAndroidImageDecoder, videoThumbExtractor, clockMs)
    private val comics = LocalComicSources(writer, catalog)
    private val novels = LocalNovelImporter(catalog, clockMs)
    private val saf = LocalSafImport(context, writer, comics, catalog, novels)
    val libraryRoot: File get() = catalog.root
    val books: StateFlow<List<LocalBook>> get() = catalog.books

    fun availableSpaceBytes(): Long = freeSpaceProvider(libraryRoot)

    fun reclaimOrphanedImportStaging(
        nowMs: Long = clockMs(),
        minAgeMs: Long = OrphanedImportStaging.MIN_ORPHAN_AGE_MS,
    ): OrphanedImportStaging.ReclaimResult {
        val result = suspendRunCatching { OrphanedImportStaging.reclaim(libraryRoot, nowMs, minAgeMs) }
            .onFailure { RavenLog.w("LocalLibraryImporter", "Unable to reclaim abandoned import staging", it) }
            .getOrDefault(OrphanedImportStaging.ReclaimResult(0, 0L))
        if (result.removedFolders > 0) refreshBooksSnapshot()
        return result
    }

    suspend fun hydrateMetadata() = withContext(dispatchers.io) { catalog.hydrateMetadata() }
    suspend fun updateMetadata(value: LocalMediaMetadata) = withContext(dispatchers.io) { catalog.updateMetadata(value) }
    fun refreshBooksSnapshot(): List<LocalBook> = catalog.refresh()
    fun listBooks(): List<LocalBook> = catalog.listBooks()
    fun getBook(id: String): LocalBook? = catalog.getBook(id)
    fun getPageFile(bookId: String, pageIndex: Int): File = catalog.pageFile(bookId, pageIndex)
    fun getVideoFile(bookId: String): File? = catalog.videoFile(bookId)
    fun getThumbnailFile(bookId: String): File? = catalog.thumbnailFile(bookId)
    fun isLocalVideoComplete(bookId: String, path: String? = null): Boolean = catalog.isVideoComplete(bookId, path)
    fun hasLocalComicManifest(bookId: String): Boolean = catalog.hasComicManifest(bookId)
    fun isLocalNovelComplete(bookId: String): Boolean = catalog.isNovelComplete(bookId)
    fun localNovelSource(bookId: String): NovelSource? = localNovels.asSource(bookId)
    fun resolveLocalNovelSource(url: String): NovelSource? = localNovels.resolveSource(url)
    /** The local novel reader shared with [LocalLibraryImporter.localNovelSource]. */
    fun novelStore(): LocalNovelStore = localNovels
    fun isLocalComicComplete(bookId: String): Boolean = catalog.isComicComplete(bookId)
    fun toMediaItem(book: LocalBook): MediaItem = catalog.toMediaItem(book)
    suspend fun removeBook(bookId: String) = withContext(dispatchers.io) { catalog.removeBook(bookId) }

    suspend fun importArchive(uri: Uri, onProgress: (String) -> Unit = {}): MediaItem =
        withContext(dispatchers.io) { toMediaItem(saf.importArchive(uri, onProgress)) }

    suspend fun importDirectory(treeUri: Uri, onProgress: (String) -> Unit = {}): MediaItem =
        withContext(dispatchers.io) { toMediaItem(saf.importDirectory(treeUri, onProgress)) }

    suspend fun importVideo(uri: Uri, onProgress: (String) -> Unit = {}): MediaItem =
        withContext(dispatchers.io) { toMediaItem(saf.importVideo(uri, onProgress)) }

    /** Lower-case extension of the user-picked novel file (`txt` / `epub`), resolved via SAF. */
    fun novelExtension(uri: Uri): String = saf.displayExtension(uri)

    suspend fun importEpub(uri: Uri, title: String, onProgress: (String) -> Unit = {}): MediaItem =
        withContext(dispatchers.io) { toMediaItem(saf.importNovel(uri, title, epub = true, onProgress)) }

    suspend fun importTxt(uri: Uri, title: String, onProgress: (String) -> Unit = {}): MediaItem =
        withContext(dispatchers.io) { toMediaItem(saf.importNovel(uri, title, epub = false, onProgress)) }

    suspend fun importArchiveStream(
        title: String,
        inputStream: InputStream,
        maxEntries: Int = MAX_ARCHIVE_ENTRIES,
        maxPages: Int = MAX_PAGES,
        maxSingleImageBytes: Long = MAX_SINGLE_IMAGE_BYTES,
        maxBookBytes: Long = MAX_BOOK_BYTES,
        onProgress: (String) -> Unit = {},
    ): LocalBook = withContext(dispatchers.io) {
        comics.importArchive(title, inputStream, maxEntries, maxPages, maxSingleImageBytes, maxBookBytes, onProgress)
    }

    suspend fun importLocalDirectory(
        directory: File, title: String = directory.name, onProgress: (String) -> Unit = {},
    ): LocalBook = withContext(dispatchers.io) { comics.importDirectory(directory, title, onProgress) }

    suspend fun importVideoStream(
        title: String,
        extension: String,
        inputStream: InputStream,
        maxVideoBytes: Long = MAX_VIDEO_BYTES,
        minFreeSpaceBytes: Long = MIN_FREE_SPACE_VIDEO_BYTES,
        onProgress: (String) -> Unit = {},
    ): LocalBook = withContext(dispatchers.io) {
        writer.writeVideo(title, extension, inputStream, maxVideoBytes, minFreeSpaceBytes, onProgress)
    }

    internal fun duplicateBookCandidates(shouldStop: () -> Boolean = { false }): List<DuplicateBookCandidate> =
        catalog.duplicateCandidates(shouldStop)

    companion object {
        const val LOCAL_URI_SCHEME: String = "ravenlocal"
        const val LEGACY_LOCAL_URI_SCHEME: String = "r34local"
        const val THUMB_FILE_NAME: String = "thumb.png"
        const val THUMB_JPEG_FILE_NAME: String = "thumb.jpg"
        const val MAX_ARCHIVE_ENTRIES: Int = 10_000
        const val MAX_PAGES: Int = 2_000
        const val MAX_SINGLE_IMAGE_BYTES: Long = 50L * 1024L * 1024L
        const val MAX_BOOK_BYTES: Long = 1024L * 1024L * 1024L
        const val MAX_DIRECTORY_DEPTH: Int = 8
        const val MAX_VIDEO_BYTES: Long = 8L * 1024L * 1024L * 1024L
        const val MIN_FREE_SPACE_VIDEO_BYTES: Long = 1024L * 1024L * 1024L
        const val MIN_FREE_SPACE_BOOK_BYTES: Long = 16L * 1024L * 1024L

        val VIDEO_EXTENSIONS: Set<String> = setOf("mp4", "webm", "mkv", "m4v", "mov", "3gp", "ts")

        fun buildLocalUri(id: String): String = "$LOCAL_URI_SCHEME://$id"

        fun parseLocalBookId(uri: String): String? {
            val trimmed = uri.trim()
            val scheme = listOf(LOCAL_URI_SCHEME, LEGACY_LOCAL_URI_SCHEME).firstOrNull {
                trimmed.startsWith("$it://", ignoreCase = true)
            } ?: return null
            val candidate = trimmed.substring(scheme.length + 3).substringBefore('/').substringBefore('?')
                .substringBefore('#').lowercase(Locale.ROOT)
            return candidate.takeIf(LOCAL_BOOK_ID::matches)
        }

        /** Ignores macOS metadata directories, hidden names, and entries that are not images. */
        fun shouldIncludeArchiveEntry(rawName: String): Boolean {
            val normalized = rawName.replace('\\', '/').trimStart('/')
            if (normalized.isEmpty() || normalized.endsWith('/')) return false
            val segments = normalized.split('/')
            if (segments.any { it.isEmpty() || it.startsWith('.') || it.equals("__MACOSX", ignoreCase = true) }) return false
            return ImageStructureValidator.isSupportedImageName(segments.last())
        }

        fun formatHumanBytes(bytes: Long): String = when {
            bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f GB", bytes / 1_073_741_824.0)
            bytes >= 1024L * 1024L -> "${bytes / (1024L * 1024L)} MB"
            else -> "${bytes / 1024L} KB"
        }
    }
}
