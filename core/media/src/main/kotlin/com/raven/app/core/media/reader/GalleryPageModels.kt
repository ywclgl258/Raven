package com.raven.app.core.media.reader

import android.graphics.Bitmap
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import java.io.IOException

class GalleryStorageException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

data class RenderedGalleryPage(
    val page: GalleryPage,
    val bitmap: Bitmap,
    val fromCache: Boolean,
    val aiEnhanced: Boolean = false,
    val fellBackFromOriginal: Boolean = false,
)

data class OriginalGalleryPage(
    val page: GalleryPage,
    val bytes: ByteArray,
    val fromCache: Boolean,
    val fellBackFromOriginal: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OriginalGalleryPage) return false
        return page == other.page &&
            bytes.contentEquals(other.bytes) &&
            fromCache == other.fromCache &&
            fellBackFromOriginal == other.fellBackFromOriginal
    }

    override fun hashCode(): Int {
        var result = page.hashCode()
        result = 31 * result + bytes.contentHashCode()
        result = 31 * result + fromCache.hashCode()
        result = 31 * result + fellBackFromOriginal.hashCode()
        return result
    }
}

data class GalleryAudit(
    val totalPages: Int,
    val validPages: List<Int>,
    val missingPages: List<Int>,
    val corruptPages: List<Int>,
    val totalBytes: Long,
) {
    val isComplete: Boolean get() = totalPages > 0 && validPages.size == totalPages
}

data class OfflineGallerySnapshot(
    val detail: GalleryDetail,
    val downloadedPages: List<Int>,
    val requestedPages: List<Int>,
    val sourceRoot: String,
    val isComplete: Boolean,
)
