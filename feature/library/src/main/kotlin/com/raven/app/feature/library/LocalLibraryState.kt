package com.raven.app.feature.library

import com.raven.app.core.common.NaturalSortComparator
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.media.storage.LocalBook
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind

enum class LocalLibraryKindFilter(val label: String, val kind: MediaKind?) {
    ALL("全部", null),
    COMIC("漫画 / 图集", MediaKind.COMIC),
    VIDEO("视频", MediaKind.VIDEO),
    NOVEL("小说", MediaKind.NOVEL),
}

enum class LocalLibrarySort(val label: String) {
    RECENT("最新导入"),
    TITLE("标题 A-Z"),
    SIZE("体积最大"),
}

data class LocalLibraryUiState(
    val searchQuery: String = "",
    val kindFilter: LocalLibraryKindFilter = LocalLibraryKindFilter.ALL,
    val sort: LocalLibrarySort = LocalLibrarySort.RECENT,
    val totalCount: Int = 0,
    val totalBytes: Long = 0L,
    val availableBytes: Long? = null,
    val books: List<LocalBook> = emptyList(),
    val mediaItems: Map<String, MediaItem> = emptyMap(),
    val shelves: List<ShelfWithSummary> = emptyList(),
    val selectionMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val importState: LocalImportState = LocalImportState(),
    val message: String? = null,
)

internal data class LocalLibraryControls(
    val searchQuery: String = "",
    val kindFilter: LocalLibraryKindFilter = LocalLibraryKindFilter.ALL,
    val sort: LocalLibrarySort = LocalLibrarySort.RECENT,
    val selectionMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val importState: LocalImportState = LocalImportState(),
    val availableBytes: Long? = null,
    val message: String? = null,
)

internal fun LocalLibraryControls.toUiState(
    allBooks: List<LocalBook>,
    shelves: List<ShelfWithSummary>,
    localLibraryImporter: LocalLibraryImporter,
): LocalLibraryUiState {
    val query = searchQuery.trim().lowercase()
    val filtered = allBooks.filter { book ->
        val meta = book.metadata
        val matchesQuery = query.isEmpty() ||
            book.title.lowercase().contains(query) ||
            meta?.title?.lowercase()?.contains(query) == true ||
            meta?.author?.lowercase()?.contains(query) == true ||
            meta?.series?.lowercase()?.contains(query) == true ||
            meta?.tags?.any { it.lowercase().contains(query) } == true
        val matchesKind = when (kindFilter) {
            LocalLibraryKindFilter.ALL -> true
            LocalLibraryKindFilter.COMIC -> book.kind.isGallery
            LocalLibraryKindFilter.VIDEO -> book.kind == MediaKind.VIDEO
            LocalLibraryKindFilter.NOVEL -> book.kind == MediaKind.NOVEL
        }
        matchesQuery && matchesKind
    }
    val sorted = when (sort) {
        LocalLibrarySort.RECENT -> filtered.sortedByDescending { it.importedAt }
        LocalLibrarySort.TITLE -> filtered.sortedWith { a, b ->
            NaturalSortComparator.compare(a.title, b.title)
        }
        LocalLibrarySort.SIZE -> filtered.sortedByDescending { it.bytes }
    }
    val mediaMap = sorted.associate { book -> book.id to localLibraryImporter.toMediaItem(book) }
    val validIds = sorted.mapTo(mutableSetOf()) { it.id }

    return LocalLibraryUiState(
        searchQuery = searchQuery,
        kindFilter = kindFilter,
        sort = sort,
        totalCount = allBooks.size,
        totalBytes = allBooks.sumOf { it.bytes },
        availableBytes = availableBytes,
        books = sorted,
        mediaItems = mediaMap,
        shelves = shelves,
        selectionMode = selectionMode,
        selectedIds = selectedIds.intersect(validIds),
        importState = importState,
        message = message,
    )
}
