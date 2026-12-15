package com.raven.app.feature.reader

import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.media.reader.PreparedExport
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute

/**
 * One-shot side effects emitted by [ReaderViewModel] for programmatic scrolls, SAF export,
 * image sharing, sequential queue transitions, and serial chapter advancement.
 */
sealed interface ReaderEvent {
    data class ScrollToPage(
        val page: Int,
        val scrollOffsetPx: Int = 0,
        val chapterId: String? = null,
        val wideHalf: WidePageHalf = WidePageHalf.FULL,
    ) : ReaderEvent

    data class RequestSaveDocument(
        val prepared: PreparedExport,
        val suggestedFileName: String,
        val mimeType: String,
    ) : ReaderEvent

    data class RequestOpenDocumentTree(
        val prepared: PreparedExport,
    ) : ReaderEvent

    data class RequestShareExport(
        val prepared: PreparedExport,
        val subject: String,
    ) : ReaderEvent

    data class OpenNextQueueItem(
        val previous: PlaybackQueueSession,
        val replacement: PlaybackQueueSession,
        val nextItem: MediaItem,
    ) : ReaderEvent

    data class OpenChapter(
        val nextItem: MediaItem,
        val parent: RavenRoute.ReaderParent? = null,
    ) : ReaderEvent

    data class OpenDirectory(val item: MediaItem) : ReaderEvent
}

internal fun ReaderEvent.preparedExport(): PreparedExport? = when (this) {
    is ReaderEvent.RequestSaveDocument -> prepared
    is ReaderEvent.RequestOpenDocumentTree -> prepared
    is ReaderEvent.RequestShareExport -> prepared
    else -> null
}
