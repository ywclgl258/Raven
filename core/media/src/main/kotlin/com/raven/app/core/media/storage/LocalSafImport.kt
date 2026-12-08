package com.raven.app.core.media.storage

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.reader.ImageStructureValidator
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.MAX_ARCHIVE_ENTRIES
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.MAX_BOOK_BYTES
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.MAX_DIRECTORY_DEPTH
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.MAX_PAGES
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.MAX_SINGLE_IMAGE_BYTES
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.MAX_VIDEO_BYTES
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.MIN_FREE_SPACE_VIDEO_BYTES
import com.raven.app.core.model.LocalMediaMetadata
import com.raven.app.core.sitespi.suspendRunCatching
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Opens user-selected SAF documents and feeds the same import writer as file/stream imports. */
internal class LocalSafImport(
    private val context: Context?,
    private val writer: LocalImportWriter,
    private val comicSources: LocalComicSources,
    private val catalog: LocalLibraryCatalog,
    private val novels: LocalNovelImporter,
) {
    suspend fun importArchive(uri: Uri, onProgress: (String) -> Unit): LocalBook {
        val resolver = resolver()
        val title = queryDisplayName(resolver, uri, "本地漫画").substringBeforeLast('.').take(LOCAL_IMPORT_TITLE_LIMIT)
        return resolver.openInputStream(uri)?.use { comicSources.importArchive(title, it, onProgress = onProgress) }
            ?: error("无法打开所选压缩包")
    }

    suspend fun importDirectory(treeUri: Uri, onProgress: (String) -> Unit): LocalBook {
        val resolver = resolver()
        val id = DocumentsContract.getTreeDocumentId(treeUri)
        val root = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
        val tree = SafComicTree(resolver, treeUri)
        tree.collect(id)
        val title = queryDisplayName(resolver, root, "本地漫画").take(LOCAL_IMPORT_TITLE_LIMIT)
        val book = writer.writeComic(title, MAX_PAGES, MAX_SINGLE_IMAGE_BYTES, MAX_BOOK_BYTES, onProgress) { addPage ->
            for ((label, uri) in tree.pages) {
                resolver.openInputStream(uri)?.use { addPage(label, it) } ?: error("无法读取 $label")
            }
        }
        return catalog.applyImportedMetadata(book, tree.metadata)
    }

    /** Imports an `.epub` or `.txt` novel into the shared local-library layout. */
    suspend fun importNovel(uri: Uri, titleHint: String, epub: Boolean, onProgress: (String) -> Unit): LocalBook {
        val resolver = resolver()
        val fallback = if (epub) "本地小说.epub" else "本地小说.txt"
        val name = queryDisplayName(resolver, uri, fallback)
        val title = titleHint.ifBlank { name.substringBeforeLast('.').take(LOCAL_IMPORT_TITLE_LIMIT) }
        return resolver.openInputStream(uri)?.use { input ->
            if (epub) novels.importEpub(title, input, onProgress) else novels.importTxt(title, input, onProgress)
        } ?: error(if (epub) "无法打开所选 EPUB" else "无法打开所选 TXT")
    }

    suspend fun importVideo(uri: Uri, onProgress: (String) -> Unit): LocalBook {
        val resolver = resolver()
        val label = queryDisplayName(resolver, uri, "本地视频.mp4")
        val ext = label.substringAfterLast('.', "").lowercase(Locale.ROOT).ifBlank { "mp4" }
        val title = label.substringBeforeLast('.').take(LOCAL_IMPORT_TITLE_LIMIT)
        return resolver.openInputStream(uri)?.use {
            writer.writeVideo(title, ext, it, MAX_VIDEO_BYTES, MIN_FREE_SPACE_VIDEO_BYTES, onProgress)
        } ?: error("无法打开所选视频")
    }

    fun displayExtension(uri: Uri): String {
        val name = queryDisplayName(resolver(), uri, "")
        return name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    }

    private fun resolver(): ContentResolver = checkNotNull(context?.contentResolver) { "Android Context required for SAF import" }

    private fun queryDisplayName(resolver: ContentResolver, uri: Uri, fallback: String): String = suspendRunCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.onFailure { RavenLog.w("LocalSafImport", "Unable to read selected document name", it) }
        .getOrNull().orEmpty().ifBlank { fallback }
}

private class SafComicTree(private val resolver: ContentResolver, private val treeUri: Uri) {
    val pages = mutableListOf<Pair<String, Uri>>()
    var metadata: LocalMediaMetadata? = null
        private set
    private var visited = 0

    suspend fun collect(docId: String, prefix: String = "", depth: Int = 0) {
        check(depth <= MAX_DIRECTORY_DEPTH) { "目录层级超过 $MAX_DIRECTORY_DEPTH 层上限" }
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val projection = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        resolver.query(children, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                currentCoroutineContext().ensureActive()
                visited += 1
                check(visited <= MAX_ARCHIVE_ENTRIES) { "目录条目超过 $MAX_ARCHIVE_ENTRIES 上限" }
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1).orEmpty()
                if (name.startsWith('.') || name == "__MACOSX") continue
                when {
                    cursor.getString(2) == Document.MIME_TYPE_DIR -> collect(id, "$prefix$name/", depth + 1)
                    depth == 0 && LocalMetadataReader.isMetadata(name) -> readMetadata(id, name)
                    ImageStructureValidator.isSupportedImageName(name) -> addPage(id, "$prefix$name")
                }
            }
        } ?: error("无法读取所选目录")
    }

    private fun readMetadata(id: String, name: String) {
        val value = resolver.openInputStream(document(id))?.use { LocalMetadataReader.readOptional(it, name) }
        if (value != null && (metadata == null || name == LocalMetadataReader.COMIC_INFO)) metadata = value
    }

    private fun addPage(id: String, label: String) {
        check(pages.size < MAX_PAGES) { "单本最多导入 $MAX_PAGES 页" }
        pages += label to document(id)
    }

    private fun document(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
}
