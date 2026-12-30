package com.raven.app.shared.bridge

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document

/** Private to the self-targeting APK. Never interprets a caller's document ID as a path. */
class BookTestProvider : ContentProvider() {
    override fun onCreate() = true

    private val directory get() = checkNotNull(context).cacheDir.resolve("document-contract")
    private val filenames = mapOf(
        "p10" to "10.png", "p2" to "2.png", "archive" to "RavenReader.cbz", "broken" to "broken.png",
    )

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val columns = checkNotNull(projection).toList()
        val result = MatrixCursor(columns.toTypedArray())
        fun row(id: String) {
            val file = filenames[id]?.let { directory.resolve(it) }
            val values = mapOf(
                Document.COLUMN_DOCUMENT_ID to id,
                Document.COLUMN_DISPLAY_NAME to (file?.name ?: "RavenFolder"),
                Document.COLUMN_MIME_TYPE to if (file == null) Document.MIME_TYPE_DIR else "image/png",
                Document.COLUMN_SIZE to file?.length(),
            )
            result.addRow(columns.map { values[it] })
        }
        if (uri.lastPathSegment == "children") {
            check(DocumentsContract.getTreeDocumentId(uri) == "folder")
            listOf("p10", "nested", "p2").forEach(::row)
        } else {
            row(DocumentsContract.getDocumentId(uri))
        }
        return result
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        check(mode == "r")
        val id = DocumentsContract.getDocumentId(uri)
        if (DocumentsContract.isTreeUri(uri)) {
            check(DocumentsContract.getTreeDocumentId(uri) == "folder" && id in setOf("p2", "p10"))
        }
        val file = directory.resolve(filenames.getValue(id))
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "application/octet-stream"
    override fun insert(uri: Uri, values: ContentValues?): Uri = error("read-only")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        error("read-only")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = error("read-only")
}
