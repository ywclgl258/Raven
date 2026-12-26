package com.raven.app.core.media.storage

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.dao.LocalMediaMetadataDao
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.media.reader.ImageStructureValidator
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.MAX_PAGES
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.MAX_SINGLE_IMAGE_BYTES
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.THUMB_FILE_NAME
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.THUMB_JPEG_FILE_NAME
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.VIDEO_EXTENSIONS
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.buildLocalUri
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.LocalMediaMetadata
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.suspendRunCatching
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json

/** The portable `book.json` manifest in each local import. */
@Serializable
data class LocalBook(
    val id: String,
    val title: String,
    val files: List<String>,
    val bytes: Long,
    val importedAt: Long,
    val kind: MediaKind = MediaKind.COMIC,
    val thumbFileName: String = "",
    @Transient val metadata: LocalMediaMetadata? = null,
)

internal val LOCAL_BOOK_ID = Regex("^[a-f0-9]{64}$")
private val PAGE_FILE_REGEX = Regex("^\\d+\\.image$")
private val NOVEL_CHAPTER_REGEX = Regex("^chapter_\\d+\\.json$")
private val NOVEL_COVER_REGEX = Regex("^cover\\.[A-Za-z0-9]{2,5}$")
private const val MAX_MANIFEST_BYTES = 2L * 1024L * 1024L

/** Reads local manifests, projects Room-owned metadata, and publishes the local library snapshot. */
class LocalLibraryCatalog(
    private val rootDir: File,
    private val clockMs: () -> Long,
    private val requireAndroidImageDecoder: Boolean,
    private val metadataDao: LocalMediaMetadataDao?,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private data class CachedManifest(val lastModified: Long, val length: Long, val book: LocalBook)

    val root: File get() = rootDir.apply { mkdirs() }
    private val metadata = ConcurrentHashMap<String, LocalMediaMetadata>()
    private val manifestCache = ConcurrentHashMap<String, CachedManifest>()
    private val _books = MutableStateFlow<List<LocalBook>>(emptyList())
    val books: StateFlow<List<LocalBook>> = _books.asStateFlow()

    suspend fun hydrateMetadata(): Unit? = metadataDao?.getAll()?.forEach { metadata.putIfAbsent(it.localId, it.toDomain()) }

    suspend fun updateMetadata(value: LocalMediaMetadata): List<LocalBook> {
        val book = requireNotNull(getBook(value.localId)) { "本地内容不存在" }
        val saved = value.copy(
            title = value.title?.trim()?.take(256)?.takeIf(String::isNotBlank),
            customCoverPage = value.customCoverPage?.takeIf { book.kind.isGallery && it in 1..book.files.size },
            tags = value.tags.map(String::trim).filter(String::isNotBlank).distinct().take(256),
            updatedAt = clockMs(),
        )
        metadataDao?.upsert(saved.toEntity())
        metadata[saved.localId] = saved
        return refresh()
    }

    suspend fun applyImportedMetadata(book: LocalBook, imported: LocalMediaMetadata?): LocalBook {
        if (imported != null && !metadata.containsKey(book.id) && metadataDao?.getById(book.id) == null) {
            updateMetadata(imported.copy(localId = book.id))
        }
        return getBook(book.id) ?: book
    }

    fun refresh(): List<LocalBook> = listBooks().also { _books.value = it }

    internal fun listBooksFromDisk(): List<LocalBook> = children()
        .filter { it.isDirectory && !it.name.startsWith(OrphanedImportStaging.PREFIX) }
        .mapNotNull { getBook(it.name) }
        .sortedByDescending { it.importedAt }

    fun listBooks(): List<LocalBook> {
        val cached = HashMap(manifestCache)
        // A stamp costs 84 bytes. Libraries larger than a packet use per-book reads.
        if (cached.size > 24_000) return listBooksFromDisk()
        val (size, rows) = checkNotNull(RustParsers.request(748, {
            text(root.absolutePath)
            int(cached.size)
            cached.forEach { (id, entry) ->
                text(id)
                long(entry.length)
                long(entry.lastModified)
            }
        }) {
            val size = int()
            require(size in -2..((16 shl 20) / 76))
            size to List(size.coerceAtLeast(0)) {
                val id = text()
                val length = long()
                if (length == 0L) {
                    requireNotNull(cached[id])
                } else {
                    require(length in 1..MAX_MANIFEST_BYTES && LOCAL_BOOK_ID.matches(id))
                    val modified = long()
                    val title = text()
                    val bytes = long()
                    val importedAt = long()
                    val kind = MediaKind.valueOf(text())
                    val thumb = text()
                    val files = List(count(4).also { require(it in 1..MAX_PAGES) }) { text() }
                    CachedManifest(modified, length, LocalBook(id, title, files, bytes, importedAt, kind, thumb))
                }
            }
        }) { "Invalid library scan result" }
        if (size == -1) return listBooksFromDisk()
        if (size == -2) {
            RavenLog.w("LocalLibraryCatalog", "Unable to list local library")
            return emptyList()
        }

        // Publish only a fully decoded frame. Avoid overwriting a newer single-book read.
        val present = rows.mapTo(HashSet()) { it.book.id }
        cached.forEach { (id, entry) -> if (id !in present) manifestCache.remove(id, entry) }
        return rows.map { entry ->
            val id = entry.book.id
            val old = cached[id]
            if (old == null) manifestCache.putIfAbsent(id, entry)
            else if (old !== entry) manifestCache.replace(id, old, entry)
            withMetadata(entry.book)
        }.sortedByDescending { it.importedAt }
    }

    private fun withMetadata(book: LocalBook): LocalBook {
        val info = metadata[book.id]
        return book.copy(title = info?.title ?: book.title, metadata = info)
    }

    fun getBook(id: String): LocalBook? = suspendRunCatching {
        if (!LOCAL_BOOK_ID.matches(id)) return null
        val dir = bookFolder(id)
        val manifest = File(dir, "book.json")
        if (!StorageRootManager.directChild(root, dir) || !StorageRootManager.directChild(dir, manifest) ||
            !manifest.isFile
        ) {
            manifestCache.remove(id)
            return null
        }
        val length = manifest.length()
        if (length !in 1L..MAX_MANIFEST_BYTES) {
            manifestCache.remove(id)
            return null
        }
        val lastModified = manifest.lastModified()
        val cached = manifestCache[id]?.takeIf { it.lastModified == lastModified && it.length == length }
        val book = if (cached != null) {
            cached.book
        } else {
            val decoded = json.decodeFromString(LocalBook.serializer(), manifest.readText())
            if (decoded.id != id || decoded.title.isBlank() || decoded.files.size !in 1..MAX_PAGES) {
                manifestCache.remove(id)
                return null
            }
            if (decoded.files.any { !StorageRootManager.directChild(dir, File(dir, it)) } || !hasExpectedFiles(decoded, dir)) {
                manifestCache.remove(id)
                return null
            }
            manifestCache[id] = CachedManifest(lastModified, length, decoded)
            decoded
        }
        withMetadata(book)
    }.onFailure { RavenLog.w("LocalLibraryCatalog", "Unable to read local library manifest", it) }.getOrNull()

    private fun hasExpectedFiles(book: LocalBook, dir: File): Boolean {
        if (book.kind.isNovel) {
            val cover = book.thumbFileName
            val validCover = cover.isBlank() || (NOVEL_COVER_REGEX.matches(cover) && StorageRootManager.directChild(dir, File(dir, cover)))
            return validCover && book.files.all { NOVEL_CHAPTER_REGEX.matches(it) && File(dir, it).isFile }
        }
        if (book.kind != MediaKind.VIDEO) {
            return book.thumbFileName.isBlank() && book.files.all { PAGE_FILE_REGEX.matches(it) && File(dir, it).isFile }
        }
        val name = book.files.singleOrNull() ?: return false
        val thumbnail = book.thumbFileName
        val validThumbnail = thumbnail.isBlank() || ((thumbnail == THUMB_FILE_NAME || thumbnail == THUMB_JPEG_FILE_NAME) &&
            StorageRootManager.directChild(dir, File(dir, thumbnail)))
        return name.substringAfterLast('.', "").lowercase(Locale.ROOT) in VIDEO_EXTENSIONS && File(dir, name).isFile && validThumbnail
    }

    fun pageFile(id: String, pageIndex: Int): File {
        val book = getBook(id) ?: error("本地内容不存在，请重新导入")
        require(book.kind != MediaKind.VIDEO && !book.kind.isNovel) { "该条目不包含图页" }
        require(pageIndex in 1..book.files.size) { "页码超出范围：$pageIndex / ${book.files.size}" }
        return File(bookFolder(id), book.files[pageIndex - 1])
    }

    fun videoFile(id: String): File? {
        val book = getBook(id)?.takeIf { it.kind == MediaKind.VIDEO } ?: return null
        val file = File(bookFolder(id), book.files.single())
        return file.takeIf { it.isFile && it.canRead() && it.length() > 0L && (book.bytes <= 0L || it.length() == book.bytes) }
    }

    fun thumbnailFile(id: String): File? {
        val book = getBook(id) ?: return null
        val name = when {
            book.kind == MediaKind.VIDEO -> book.thumbFileName.takeIf(String::isNotBlank)
            book.kind.isNovel -> book.thumbFileName.takeIf(String::isNotBlank)
            else -> book.files.getOrNull((book.metadata?.customCoverPage ?: 1) - 1)
        }
        val dir = bookFolder(id)
        return name?.let { File(dir, it) }?.takeIf { it.isFile && StorageRootManager.directChild(dir, it) }
    }

    fun isVideoComplete(id: String, path: String?): Boolean = suspendRunCatching {
        val book = getBook(id)?.takeIf { it.kind == MediaKind.VIDEO } ?: return false
        val imported = File(bookFolder(id), book.files.single()).canonicalFile
        val target = path?.takeIf(String::isNotBlank)?.let { File(it).canonicalFile } ?: imported
        target == imported && target.isFile && target.canRead() && target.length() > 0L && book.bytes == target.length()
    }.onFailure { RavenLog.w("LocalLibraryCatalog", "Unable to check local video", it) }.getOrDefault(false)

    fun hasComicManifest(id: String): Boolean = getBook(id)?.kind?.let { it != MediaKind.VIDEO && !it.isNovel } == true

    fun isNovelComplete(id: String): Boolean {
        val book = getBook(id)?.takeIf { it.kind.isNovel } ?: return false
        val dir = bookFolder(id)
        var bytes = 0L
        for (name in book.files) {
            val file = File(dir, name)
            if (!file.isFile || !file.canRead() || file.length() <= 0L) return false
            bytes += file.length()
        }
        return book.bytes <= 0L || bytes == book.bytes
    }

    fun isComicComplete(id: String): Boolean {
        val book = getBook(id)?.takeIf { it.kind != MediaKind.VIDEO && !it.kind.isNovel } ?: return false
        val dir = bookFolder(id)
        var bytes = 0L
        for (name in book.files) {
            val file = File(dir, name)
            if (!file.isFile || !file.canRead() || file.length() <= 0L || !validImage(file)) return false
            bytes += file.length()
        }
        return book.bytes <= 0L || bytes == book.bytes
    }

    fun toMediaItem(book: LocalBook): MediaItem {
        val cover = thumbnailFile(book.id)?.let { if (book.kind == MediaKind.VIDEO) it.absolutePath else it.toURI().toString() }
        return MediaItem(
            siteId = SiteId.LOCAL,
            id = book.id,
            url = buildLocalUri(book.id),
            kind = book.kind,
            title = book.title,
            coverUrl = cover.orEmpty(),
            author = book.metadata?.author?.let { AuthorRef(it, it) },
            language = book.metadata?.language,
            tags = book.metadata?.tags.orEmpty().map { TagRef(it) },
            pageCount = if (book.kind == MediaKind.VIDEO) null else book.files.size,
            extra = buildMap {
                put("bytes", book.bytes.toString())
                if (book.kind == MediaKind.VIDEO) videoFile(book.id)?.let { put("localVideoPath", it.absolutePath) }
            },
        )
    }

    suspend fun removeBook(id: String): List<LocalBook> {
        deleteFolder(bookFolder(id))
        metadataDao?.deleteById(id)
        metadata.remove(id)
        manifestCache.remove(id)
        return refresh()
    }

    fun duplicateCandidates(shouldStop: () -> Boolean): List<DuplicateBookCandidate> = buildList {
        for (dir in children()) {
            if (shouldStop()) return emptyList()
            val book = getBook(dir.name)?.takeIf { it.kind != MediaKind.VIDEO && !it.kind.isNovel } ?: continue
            add(DuplicateBookCandidate(
                source = DuplicateSource.LOCAL,
                id = book.id,
                siteId = SiteId.LOCAL,
                mediaId = book.id,
                title = book.title,
                pageFiles = book.files.map { File(dir, it) },
                validatePage = { StorageRootManager.directChild(dir, it) && validImage(it) },
                sourceRoot = root.absolutePath,
            ))
        }
    }

    fun bookFolder(id: String): File {
        require(LOCAL_BOOK_ID.matches(id)) { "无效的本地内容 ID" }
        return File(root, id)
    }

    fun deleteFolder(dir: File) {
        check(StorageRootManager.directChild(root, dir)) { "禁止删除非本地库目录" }
        check(!dir.exists() || dir.deleteRecursively()) { "本地文件无法移除，请重试" }
        manifestCache.remove(dir.name)
    }

    fun writeManifest(staging: File, book: LocalBook) {
        File(staging, "book.json").writeText(json.encodeToString(LocalBook.serializer(), book))
        manifestCache.remove(book.id)
    }

    private fun children(): Array<out File> {
        val dir = root
        val files = dir.listFiles()
        if (files == null && dir.isDirectory) RavenLog.w("LocalLibraryCatalog", "Unable to list local library")
        return files.orEmpty()
    }

    private fun validImage(file: File): Boolean = ImageStructureValidator.isValidImageFile(file, MAX_SINGLE_IMAGE_BYTES, requireAndroidImageDecoder)
}
