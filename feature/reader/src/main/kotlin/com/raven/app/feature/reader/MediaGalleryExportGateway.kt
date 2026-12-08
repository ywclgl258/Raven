package com.raven.app.feature.reader

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import com.raven.app.core.media.reader.ExportMode
import com.raven.app.core.media.reader.GalleryExporter
import com.raven.app.core.media.reader.PreparedExport
import com.raven.app.core.media.reader.SafSaveOutcome

/**
 * Production [GalleryExportGateway] backed directly by [GalleryExporter].
 */
class MediaGalleryExportGateway(
    private val exporter: GalleryExporter,
) : GalleryExportGateway {
    override suspend fun prepare(
        title: String,
        pages: List<Int>,
        mode: ExportMode,
        loadPageBytes: suspend (pageIndex: Int) -> ByteArray,
        onProgress: (String) -> Unit,
    ): PreparedExport = exporter.prepare(
        title = title,
        pages = pages,
        mode = mode,
        loadPageBytes = loadPageBytes,
        onProgress = onProgress,
    )

    override suspend fun saveToSaf(
        prepared: PreparedExport,
        targetUri: Uri,
        isTree: Boolean,
        contentResolver: ContentResolver,
        onProgress: (String) -> Unit,
    ): SafSaveOutcome = exporter.saveToSaf(
        prepared = prepared,
        targetUri = targetUri,
        isTree = isTree,
        contentResolver = contentResolver,
        onProgress = onProgress,
    )

    override fun prepareShareUris(context: Context, authority: String, prepared: PreparedExport): List<Uri> =
        exporter.prepareShareUris(context = context, authority = authority, prepared = prepared)
    override fun removeStagingFolder(folder: java.io.File) = exporter.removeStagingFolder(folder)
}
