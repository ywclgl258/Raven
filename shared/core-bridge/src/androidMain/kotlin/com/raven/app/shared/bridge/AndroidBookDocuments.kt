package com.raven.app.shared.bridge

import android.content.ContentResolver
import android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.CancellationException
import uniffi.raven_core.CoreFfiException
import uniffi.raven_core.FfiDocumentChild
import uniffi.raven_core.FfiDocumentInfo
import uniffi.raven_core.FfiDocumentPort

/** Only explicit selections acquire grants. Never turn a stored URI into a filesystem path. */
internal class AndroidBookDocuments(private val resolver: ContentResolver) : FfiDocumentPort {
    private inline fun <T> access(block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: CoreFfiException) {
        throw e
    } catch (e: Exception) {
        // Provider errors may contain the private document ID or path.
        throw CoreFfiException.InvalidInput("文档读取失败，请检查文件和访问权限后重新选择")
    }

    private fun selection(raw: String): Uri = Uri.parse(raw).also { uri ->
        require(uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank())
        require(uri.query == null && uri.fragment == null && uri.userInfo == null)
        val parts = uri.pathSegments
        require(parts.size == 2 && (parts[0] == "document" || parts[0] == "tree") && parts[1].isNotBlank())
    }

    private fun granted(uri: Uri): Boolean =
        resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    override fun persistRead(uri: String): Boolean = access {
        val root = selection(uri)
        if (granted(root)) return@access false
        resolver.takePersistableUriPermission(root, FLAG_GRANT_READ_URI_PERMISSION)
        true
    }

    override fun releaseRead(uri: String) = access {
        val root = selection(uri)
        if (granted(root)) resolver.releasePersistableUriPermission(root, FLAG_GRANT_READ_URI_PERMISSION)
    }

    override fun hasRead(uri: String): Boolean = access { granted(selection(uri)) }

    override fun describe(uri: String, limit: UInt): FfiDocumentInfo = access {
        val root = selection(uri)
        check(granted(root))
        val treeId = if (DocumentsContract.isTreeUri(root)) DocumentsContract.getTreeDocumentId(root) else null
        val document = if (treeId == null) root else DocumentsContract.buildDocumentUriUsingTree(root, treeId)
        val name = resolver.query(document, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            check(it.moveToFirst())
            checkNotNull(it.getString(0))
        } ?: error("Missing document")
        if (treeId == null) return@access FfiDocumentInfo(name, null)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(root, treeId)
        val columns = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE,
        )
        val entries = resolver.query(children, columns, null, null, null)?.use { cursor ->
            val id = cursor.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
            val display = cursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
            val mime = cursor.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
            val sizeColumn = cursor.getColumnIndexOrThrow(Document.COLUMN_SIZE)
            buildList<FfiDocumentChild> {
                while (cursor.moveToNext()) {
                    if (cursor.position.toUInt() >= limit) throw CoreFfiException.InvalidInput("文件夹内项目过多")
                    if (cursor.getString(mime) == Document.MIME_TYPE_DIR) continue
                    val length: ULong? = if (cursor.isNull(sizeColumn)) null else {
                        cursor.getLong(sizeColumn).takeIf { it >= 0L }?.toULong()
                    }
                    add(FfiDocumentChild(checkNotNull(cursor.getString(id)), checkNotNull(cursor.getString(display)), length))
                }
            }
        } ?: error("Missing directory")
        FfiDocumentInfo(name, entries)
    }

    override fun detachRead(uri: String, childId: String?): Int = access {
        val root = selection(uri)
        check(granted(root))
        val document = if (DocumentsContract.isTreeUri(root)) {
            DocumentsContract.buildDocumentUriUsingTree(root, checkNotNull(childId))
        } else {
            require(childId == null)
            root
        }
        val handle = checkNotNull(resolver.openFileDescriptor(document, "r"))
        handle.use { it.detachFd() }
    }
}
