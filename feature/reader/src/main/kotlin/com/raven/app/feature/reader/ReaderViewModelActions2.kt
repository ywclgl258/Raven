package com.raven.app.feature.reader

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.raven.app.core.media.reader.ExportMode
import com.raven.app.core.media.reader.PreparedExport
import kotlinx.coroutines.flow.update

/**
 * ReaderViewModel actions as same-package extensions; call sites are unchanged.
 */

internal fun ReaderViewModel.setChromeVisible(visible: Boolean) = presentation.setChromeVisible(visible)

internal fun ReaderViewModel.openSheet(sheet: ReaderSheet) = presentation.openSheet(sheet)

internal fun ReaderViewModel.dismissSheet() = presentation.dismissSheet()

internal fun ReaderViewModel.toggleQuickPanel(panel: ReaderQuickPanel) = presentation.toggleQuickPanel(panel)

internal fun ReaderViewModel.clearSnackbar(eventId: Long? = null) = session.update {
    if (eventId == null || it.snackbarEventId == eventId) {
        it.copy(snackbarMessage = null)
    } else {
        it
    }
}

internal fun ReaderViewModel.completeReaderTutorial() = preferences.completeReaderTutorial()

internal fun ReaderViewModel.skipAllTutorials() = preferences.skipAllTutorials()

internal fun ReaderViewModel.toggleSpreadPageOffset() {
        preferences.updatePreferences {
            val next = if (it.isSpreadShiftedByOne()) 0 else 1
            it.copy(spreadPageOffset = next, spreadPageShift = next)
        }
        viewport.refreshSpreadWindow()
    }

internal fun ReaderViewModel.setSpreadSoloWidePages(enabled: Boolean) {
        preferences.updatePreferences { it.copy(spreadSoloWidePages = enabled) }
        viewport.refreshSpreadWindow()
    }

internal fun ReaderViewModel.setAutoPageInterval(seconds: Int) = controllers.setAutoPageInterval(seconds)

internal fun ReaderViewModel.setSmoothStripScroll(enabled: Boolean) = controllers.setSmoothStripScroll(enabled)

internal fun ReaderViewModel.setResumeStripScrollAfterTouch(enabled: Boolean) = session.update { it.copy(resumeStripScrollAfterTouch = enabled) }

internal fun ReaderViewModel.setAutoPagePausedByLifecycle(paused: Boolean) = controllers.setAutoPagePausedByLifecycle(paused)

internal fun ReaderViewModel.setSlideshowOrder(order: SlideshowOrder) = session.update { it.copy(slideshowOrder = order) }

internal fun ReaderViewModel.toggleCurrentPageBookmark(note: String = "") = controllers.bookmarks.toggleCurrentPageBookmark(note)

internal fun ReaderViewModel.deletePageBookmark(bookmarkId: String) = controllers.bookmarks.deletePageBookmark(bookmarkId)

internal fun ReaderViewModel.toggleCurrentPageImageFavorite(onChanged: ((Boolean) -> Unit)? = null) =
        controllers.bookmarks.toggleCurrentPageImageFavorite(onChanged)

internal fun ReaderViewModel.exportCurrentPage(mode: ExportMode) = exporter.exportCurrentPage(mode)

internal fun ReaderViewModel.exportCbz(rawRangeInput: String? = null) = exporter.exportCbz(rawRangeInput)

internal fun ReaderViewModel.exportPages(pages: List<Int>, mode: ExportMode, followActiveChapter: Boolean = false) =
        exporter.exportPages(pages, mode, followActiveChapter)

internal fun ReaderViewModel.prepareShareUris(context: Context, authority: String, prepared: PreparedExport): List<Uri> =
        exporter.prepareShareUris(context, authority, prepared)

internal fun ReaderViewModel.completeSafExport(prepared: PreparedExport, targetUri: Uri?, isTree: Boolean, contentResolver: ContentResolver) =
        exporter.completeSafExport(prepared, targetUri, isTree, contentResolver)

internal suspend fun ReaderViewModel.loadThumbnailBitmap(pageNumber: Int, targetSizePx: Int = 360): Bitmap? =
        controllers.thumbnails.loadThumbnailBitmap(pageNumber, targetSizePx)

internal fun ReaderViewModel.dismissQueueNextCard() = queue.dismissQueueNextCard()

internal fun ReaderViewModel.endQueueSession() = queue.endQueueSession()

internal fun ReaderViewModel.advanceQueue(): Boolean = queue.advanceQueue()

internal fun ReaderViewModel.flushProgress() = controllers.progress.flush()

    /** Foreground reading-time tracking; the repository drops incognito sites. */
internal fun ReaderViewModel.startReadingSession() = controllers.sessionRecorder.start()

internal fun ReaderViewModel.stopReadingSession() = controllers.sessionRecorder.stop()
