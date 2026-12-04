package com.raven.app.core.media.storage

import com.raven.app.core.media.reader.ImageStructureValidator
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.MAX_ARCHIVE_ENTRIES
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.MAX_BOOK_BYTES
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.MAX_DIRECTORY_DEPTH
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.MAX_PAGES
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.MAX_SINGLE_IMAGE_BYTES
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.shouldIncludeArchiveEntry
import com.raven.app.core.model.LocalMediaMetadata
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Adapts folders and bounded archive streams to the shared comic import writer. */
internal class LocalComicSources(private val writer: LocalImportWriter, private val catalog: LocalLibraryCatalog) {
    suspend fun importArchive(
        title: String,
        input: InputStream,
        maxEntries: Int = MAX_ARCHIVE_ENTRIES,
        maxPages: Int = MAX_PAGES,
        maxSingleImageBytes: Long = MAX_SINGLE_IMAGE_BYTES,
        maxBookBytes: Long = MAX_BOOK_BYTES,
        onProgress: (String) -> Unit,
    ): LocalBook {
        var metadata: LocalMediaMetadata? = null
        val book = writer.writeComic(title, maxPages, maxSingleImageBytes, maxBookBytes, onProgress) { addPage ->
            val quota = ArchiveQuota(maxEntries, maxSingleImageBytes, maxBookBytes)
            val drainBuffer = ByteArray(64 * 1024)
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val entry = zip.nextEntry ?: break
                    val stream = quota.trackEntry(zip)
                    if (!entry.isDirectory && shouldIncludeArchiveEntry(entry.name)) {
                        addPage(entry.name, stream)
                    } else {
                        if (!entry.isDirectory && LocalMetadataReader.isMetadata(entry.name)) {
                            val value = LocalMetadataReader.readOptional(stream, entry.name)
                            if (value != null && (metadata == null || LocalMetadataReader.isComicInfo(entry.name))) metadata = value
                        }
                        while (stream.read(drainBuffer) >= 0) currentCoroutineContext().ensureActive()
                    }
                    zip.closeEntry()
                }
            }
        }
        return catalog.applyImportedMetadata(book, metadata)
    }

    suspend fun importDirectory(directory: File, title: String, onProgress: (String) -> Unit): LocalBook {
        require(directory.isDirectory) { "目标不是目录：${directory.path}" }
        val entries = collectImages(directory)
        val directFiles = directory.listFiles().orEmpty().filter { it.isFile && StorageRootManager.directChild(directory, it) }
        val metadata = listOf(LocalMetadataReader.COMIC_INFO, LocalMetadataReader.INFO_JSON).firstNotNullOfOrNull { target ->
            val file = directFiles.firstOrNull { it.name.equals(target, ignoreCase = true) }
            file?.inputStream()?.use { LocalMetadataReader.readOptional(it, file.name) }
        }
        val book = writer.writeComic(title.take(LOCAL_IMPORT_TITLE_LIMIT), MAX_PAGES, MAX_SINGLE_IMAGE_BYTES, MAX_BOOK_BYTES, onProgress) { addPage ->
            for ((label, file) in entries) file.inputStream().use { addPage(label, it) }
        }
        return catalog.applyImportedMetadata(book, metadata)
    }

    private suspend fun collectImages(root: File): List<Pair<String, File>> {
        val entries = mutableListOf<Pair<String, File>>()
        var visited = 0
        suspend fun walk(directory: File, prefix: String, depth: Int) {
            check(depth <= MAX_DIRECTORY_DEPTH) { "目录层级超过 $MAX_DIRECTORY_DEPTH 层上限" }
            val children = directory.listFiles() ?: error("无法读取所选目录")
            for (child in children) {
                currentCoroutineContext().ensureActive()
                visited += 1
                check(visited <= MAX_ARCHIVE_ENTRIES) { "目录条目超过 $MAX_ARCHIVE_ENTRIES 上限" }
                if (child.name.startsWith('.') || child.name == "__MACOSX") continue
                val label = "$prefix${child.name}"
                if (child.isDirectory) {
                    walk(child, "$label/", depth + 1)
                } else if (child.isFile && ImageStructureValidator.isSupportedImageName(child.name)) {
                    check(entries.size < MAX_PAGES) { "单本最多导入 $MAX_PAGES 页" }
                    entries += label to child
                }
            }
        }
        walk(root, "", 0)
        return entries
    }
}

/** Counts unpacked bytes even when an archive entry is ignored or contains optional metadata. */
private class ArchiveQuota(private val maxEntries: Int, private val maxEntryBytes: Long, private val maxBytes: Long) {
    private var visited = 0
    private var total = 0L

    fun trackEntry(zip: ZipInputStream): InputStream {
        visited += 1
        check(visited <= maxEntries) { "压缩包条目过多（上限 $maxEntries）" }
        return object : FilterInputStream(zip) {
            private var entry = 0L

            private fun track(count: Int) {
                if (count <= 0) return
                entry += count
                total += count
                check(entry <= maxEntryBytes && total <= maxBytes) {
                    "压缩包解压大小超过上限（单页 ${maxEntryBytes / (1024 * 1024)} MiB，整本 ${maxBytes / (1024 * 1024)} MiB）"
                }
            }

            override fun read(): Int = super.read().also { if (it >= 0) track(1) }
            override fun read(b: ByteArray, off: Int, len: Int): Int = zip.read(b, off, len).also(::track)
        }
    }
}
