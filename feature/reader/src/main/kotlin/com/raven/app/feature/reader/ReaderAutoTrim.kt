package com.raven.app.feature.reader

import android.graphics.Bitmap
import com.raven.app.core.media.reader.AutoMarginBitmapScanner
import com.raven.app.core.media.reader.NormalizedCropRect
import com.raven.app.core.media.reader.ReaderBufferState
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Keeps the crop and layout ratio after the decoder buffer releases its bitmap. */
class ReaderPageTrim internal constructor(bitmap: Bitmap, val rect: NormalizedCropRect) {
    private val source = WeakReference(bitmap)

    internal fun matches(bitmap: Bitmap): Boolean = source.get() === bitmap
}

/** Adds trim metadata at the end of the buffer's decode path and scans already-loaded pages on enable. */
internal class ReaderAutoTrim(
    private val state: StateFlow<ReaderUiState>,
    private val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
) {
    fun observe(scope: CoroutineScope) {
        scope.launch {
            state.distinctUntilChanged { previous, next ->
                previous.preferences.autoTrimMargins == next.preferences.autoTrimMargins &&
                    previous.bufferState === next.bufferState &&
                    previous.appendedChapters === next.appendedChapters &&
                    previous.activeStripChapterId == next.activeStripChapterId
            }.collect { snapshot ->
                if (!snapshot.preferences.autoTrimMargins) return@collect
                val primary = snapshot.bufferState
                val activeChapter = snapshot.appendedChapters.firstOrNull { it.mediaId == snapshot.activeStripChapterId }
                scanLoaded(
                    activeChapter?.mediaId ?: snapshot.mediaId,
                    activeChapter?.bufferState ?: primary,
                )
                if (activeChapter != null) scanLoaded(snapshot.mediaId, primary)
                for (chapter in snapshot.appendedChapters) {
                    if (chapter !== activeChapter) scanLoaded(chapter.mediaId, chapter.bufferState)
                }
            }
        }
    }

    suspend fun onDecoded(chapterId: String, pageNumber: Int, page: LoadedReaderPage) {
        val bitmap = page.bitmap ?: return
        scan(chapterId, pageNumber, bitmap)
    }

    private suspend fun scanLoaded(chapterId: String, buffer: ReaderBufferState<LoadedReaderPage>) {
        buffer.pages[buffer.anchorPage]?.bitmap?.let { bitmap ->
            scan(chapterId, buffer.anchorPage, bitmap, onlyIfLoaded = true)
        }
        for ((pageNumber, page) in buffer.pages) {
            if (pageNumber == buffer.anchorPage) continue
            val bitmap = page.bitmap ?: continue
            scan(chapterId, pageNumber, bitmap, onlyIfLoaded = true)
        }
    }

    private suspend fun scan(chapterId: String, pageNumber: Int, bitmap: Bitmap, onlyIfLoaded: Boolean = false) {
        val current = state.value
        if (!current.preferences.autoTrimMargins ||
            current.pageTrims[chapterId]?.get(pageNumber)?.matches(bitmap) == true ||
            (onlyIfLoaded && current.loadedBitmap(chapterId, pageNumber) !== bitmap)
        ) return
        val trim = ReaderPageTrim(bitmap, AutoMarginBitmapScanner.detect(bitmap))
        update { latest ->
            val chapterTrims = latest.pageTrims[chapterId].orEmpty()
            if (chapterTrims[pageNumber]?.matches(bitmap) == true ||
                (onlyIfLoaded && latest.loadedBitmap(chapterId, pageNumber) !== bitmap)
            ) {
                return@update latest
            }
            latest.copy(pageTrims = latest.pageTrims + (chapterId to (chapterTrims + (pageNumber to trim))))
        }
    }

    private fun ReaderUiState.loadedBitmap(chapterId: String, pageNumber: Int): Bitmap? =
        if (chapterId == mediaId) {
            bufferState.pages[pageNumber]?.bitmap
        } else {
            appendedChapters.firstOrNull { it.mediaId == chapterId }?.bufferState?.pages?.get(pageNumber)?.bitmap
        }
}
