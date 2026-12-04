package com.raven.app.core.media.reader

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Writes into SAF, rolling back only children created by this export. */
internal suspend fun writeSafExport(
    prepared: PreparedExport,
    targetUri: Uri,
    isTree: Boolean,
    resolver: ContentResolver,
    onProgress: (String) -> Unit,
): SafSaveOutcome {
    val parent = if (isTree) {
        DocumentsContract.buildDocumentUriUsingTree(targetUri, DocumentsContract.getTreeDocumentId(targetUri))
    } else {
        require(prepared.files.size == 1) { "单文件保存模式仅支持 1 个输出文件" }
        null
    }
    val created = mutableListOf<Uri>()
    try {
        prepared.files.forEachIndexed { index, file ->
            currentCoroutineContext().ensureActive()
            onProgress("正在保存 ${index + 1} / ${prepared.files.size}")
            val destination = if (parent == null) targetUri else createSafChild(resolver, parent, file, created)
            resolver.openOutputStream(destination, "wt")?.use { output ->
                GalleryExporter.copyFileChunked(file.file, output)
            } ?: error("目标位置无法写入")
        }
        currentCoroutineContext().ensureActive()
        return SafSaveOutcome(savedCount = prepared.files.size)
    } catch (failure: Throwable) {
        withContext(NonCancellable) { rollbackSafChildren(resolver, created) }
        throw failure
    }
}

private fun createSafChild(resolver: ContentResolver, parent: Uri, file: ExportFile, created: MutableList<Uri>): Uri =
    DocumentsContract.createDocument(resolver, parent, file.mimeType, file.file.name)?.also(created::add)
        ?: error("无法在目标目录创建文件：${file.file.name}")

private fun rollbackSafChildren(resolver: ContentResolver, created: List<Uri>) {
    for (uri in created) {
        val deleted = suspendRunCatching { DocumentsContract.deleteDocument(resolver, uri) }
            .onFailure { RavenLog.w("GalleryExporter", "Unable to delete incomplete SAF export", it) }
            .getOrNull()
        if (deleted == false) RavenLog.w("GalleryExporter", "Provider refused to delete incomplete SAF export")
    }
}
