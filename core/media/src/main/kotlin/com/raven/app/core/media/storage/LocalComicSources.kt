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
import java.io.InputStream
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
        val context = currentCoroutineContext()
        return withIndexedArchive(input, maxBookBytes.coerceAtMost(MAX_BOOK_BYTES), { context.ensureActive() }) { archive ->
            val entries = archive.archiveOperation(746, {
                int(maxEntries)
                long(maxSingleImageBytes)
                long(maxBookBytes)
            }) { List(count(20)) { archiveEntry() } }
            var metadata: LocalMediaMetadata? = null
            for (entry in entries) {
                if (!LocalMetadataReader.isMetadata(entry.name) || entry.size > LocalMetadataReader.MAX_BYTES) continue
                context.ensureActive()
                val value = entry.read(archive) { file ->
                    file.inputStream().use { LocalMetadataReader.readOptional(it, entry.name) }
                }
                if (value != null && (metadata == null || LocalMetadataReader.isComicInfo(entry.name))) metadata = value
            }
            val pages = entries.filter { shouldIncludeArchiveEntry(it.name) }
            val book = writer.writeArchive(title, archive, pages, maxPages, maxSingleImageBytes, onProgress)
            catalog.applyImportedMetadata(book, metadata)
        }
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
