package com.raven.app.feature.reader

import com.raven.app.core.media.reader.ReaderBufferState
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage

/** Continuous STRIP chapter and slideshow-order models split out of `ReaderState.kt`. */

enum class SlideshowOrder {
    SEQUENTIAL,
    RANDOM,
}

/**
 * Seamlessly appended serial chapter rendered below the primary chapter in continuous STRIP mode.
 */
data class SerialStripChapter(
    val mediaId: String,
    val title: String,
    val url: String,
    val detail: GalleryDetail,
    val sourceRoot: String,
    val pageNumbers: List<Int>,
    val bufferState: ReaderBufferState<LoadedReaderPage> = ReaderBufferState(),
    val pageAspectRatios: Map<Int, Float> = emptyMap(),
    val preparedPageLinks: Map<Int, GalleryPage> = emptyMap(),
    val preparedPreferOriginal: Boolean = false,
)
