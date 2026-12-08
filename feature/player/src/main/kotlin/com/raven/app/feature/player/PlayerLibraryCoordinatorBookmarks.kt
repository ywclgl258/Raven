package com.raven.app.feature.player

import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.model.TimeBookmark
import kotlinx.coroutines.launch

internal fun PlayerLibraryCoordinator.addTimeBookmark(
    label: String,
    groupName: String,
    positionMs: Long,
    durationMs: Long,
    endPositionMs: Long? = null,
) {
    val item = session.currentMediaItem() ?: return
    val cleanLabel = label.trim().take(BookmarkRepository.MAX_TIME_BOOKMARK_LABEL_LENGTH)
    val cleanGroup = groupName.trim().take(BookmarkRepository.MAX_TIME_BOOKMARK_GROUP_LENGTH)
    session.scope.launch {
        bookmarks.saveTimeBookmark(
            TimeBookmark(
                id = "",
                siteId = item.siteId,
                mediaId = item.id,
                url = item.url,
                title = item.title,
                coverUrl = item.coverUrl,
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs,
                label = cleanLabel,
                groupName = cleanGroup,
                createdAt = session.clockMs(),
                endPositionMs = endPositionMs,
            ),
        )
        session.sideEffects.tryEmit(
            PlayerSideEffect.ShowMessage(
                "已添加书签 ${formatBookmarkPosition(positionMs.coerceAtLeast(0L), endPositionMs)}",
            ),
        )
    }
}

internal fun PlayerLibraryCoordinator.updateTimeBookmark(
    bookmark: TimeBookmark,
    label: String,
    groupName: String,
) {
    val cleanLabel = label.trim().take(BookmarkRepository.MAX_TIME_BOOKMARK_LABEL_LENGTH)
    val cleanGroup = groupName.trim().take(BookmarkRepository.MAX_TIME_BOOKMARK_GROUP_LENGTH)
    session.scope.launch {
        bookmarks.saveTimeBookmark(
            bookmark.copy(
                label = cleanLabel,
                groupName = cleanGroup,
            ),
        )
        session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("书签已更新"))
    }
}

internal fun PlayerLibraryCoordinator.deleteTimeBookmark(bookmarkId: String) {
    session.scope.launch {
        bookmarks.deleteTimeBookmark(bookmarkId)
        session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("书签已删除"))
    }
}
