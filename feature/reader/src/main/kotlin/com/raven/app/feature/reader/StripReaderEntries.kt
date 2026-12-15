package com.raven.app.feature.reader

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

@Composable
internal fun rememberStripEntries(uiState: ReaderUiState, discussions: Boolean): List<StripFeedEntry> {
    val primary = uiState.detail?.item
    val pageNumbers = uiState.pageNumbers
    return remember(uiState.mediaId, pageNumbers, uiState.appendedChapters, primary, uiState.chapters, discussions) {
        buildList<StripFeedEntry> {
            fun addDiscussion(url: String, title: String) {
                val page = lastOrNull() as? StripFeedEntry.Page ?: return
                if (url.isNotBlank()) add(StripFeedEntry.Discussion(page, url, title))
            }
            pageNumbers.mapTo(this) { StripFeedEntry.PrimaryPage(uiState.mediaId, it) }
            if (discussions && primary != null) {
                addDiscussion(uiState.primaryDiscussionUrl, primary.extra["chapterName"].orEmpty().ifBlank { primary.title })
            }
            uiState.appendedChapters.forEach { chapter ->
                add(StripFeedEntry.ChapterDivider(chapter.mediaId, chapter.title, chapter.pageNumbers.size))
                chapter.pageNumbers.mapTo(this) { StripFeedEntry.AppendedPage(chapter.mediaId, it) }
                if (discussions) addDiscussion(chapter.url, chapter.title)
            }
        }
    }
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

    data class Discussion(val lastPage: Page, val url: String, val title: String) : StripFeedEntry {
        override val key = "strip_comments_${lastPage.chapterId}"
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
