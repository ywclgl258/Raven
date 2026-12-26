package com.raven.app.feature.reader

import android.content.ContentResolver
import android.net.Uri
import com.raven.app.core.media.reader.PreparedExport
import kotlinx.coroutines.flow.update

/**
 * GalleryDetailViewModel actions as same-package extensions; call sites are unchanged.
 */

internal fun GalleryDetailViewModel.exportCbz(selectedPages: List<Int>? = null) = exporter.exportCbz(selectedPages)

internal fun GalleryDetailViewModel.completeSafExport(prepared: PreparedExport, targetUri: Uri?, contentResolver: ContentResolver) =
        exporter.completeSafExport(prepared, targetUri, contentResolver)

internal fun GalleryDetailViewModel.clearSnackbar(eventId: Long? = null) = update {
    if (eventId == null || it.snackbarEventId == eventId) {
        it.copy(snackbarMessage = null)
    } else {
        it
    }
}
