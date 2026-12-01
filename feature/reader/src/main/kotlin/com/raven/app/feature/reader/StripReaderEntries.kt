package com.raven.app.feature.reader

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.key

@Composable
internal fun rememberStripEntries(uiState: ReaderUiState, pageNumbers: List<Int>): List<StripFeedEntry> {
    val stripEntries = remember(uiState.mediaId, pageNumbers, uiState.appendedChapters) {
        buildList {
            for (p in pageNumbers) {
                add(StripFeedEntry.PrimaryPage(uiState.mediaId, p))
            }
            for (chapter in uiState.appendedChapters) {
                add(StripFeedEntry.ChapterDivider(chapter.mediaId, chapter.title, chapter.pageNumbers.size))
                for (p in chapter.pageNumbers) {
                    add(StripFeedEntry.AppendedPage(chapter.mediaId, p))
                }
            }
        }
    }
    return stripEntries
}

@Composable
internal fun rememberStripListState(uiState: ReaderUiState, pageNumbers: List<Int>): LazyListState {
    val initialIndex = remember(pageNumbers) {
        pageNumbers.indexOf(uiState.currentPage).coerceAtLeast(0)
    }
    val initialOffset = remember(pageNumbers) { uiState.stripScrollOffsetPx.coerceAtLeast(0) }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialIndex,
        initialFirstVisibleItemScrollOffset = initialOffset,
    )
    return listState
}

internal sealed interface StripFeedEntry {
    val key: String

    sealed interface Page : StripFeedEntry {
        val chapterId: String
        val pageNumber: Int
    }

    data class PrimaryPage(
        override val chapterId: String,
        override val pageNumber: Int,
    ) : Page {
        override val key: String = "strip_page_$pageNumber"
    }

    data class ChapterDivider(
        val chapterId: String,
        val title: String,
        val pageCount: Int,
    ) : StripFeedEntry {
        override val key: String = "strip_sep_$chapterId"
    }

    data class AppendedPage(
        override val chapterId: String,
        override val pageNumber: Int,
    ) : Page {
        override val key: String = "strip_chap_${chapterId}_p_$pageNumber"
    }
}

internal fun resolveStripIndex(entries: List<StripFeedEntry>, chapterId: String?, page: Int): Int {
    return entries.indexOfFirst { entry ->
        entry is StripFeedEntry.Page && (chapterId == null || entry.chapterId == chapterId) && entry.pageNumber == page
    }
}
