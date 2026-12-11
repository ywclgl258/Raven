package com.raven.app.feature.player

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

private fun shareVideoText(context: Context, title: String, url: String) {
    val body = buildString {
        if (title.isNotBlank()) {
            append(title)
            if (url.isNotBlank()) append('\n')
        }
        append(url)
    }.trim()
    if (body.isEmpty()) return
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, body)
    }
    runCatching {
        context.startActivity(Intent.createChooser(sendIntent, "分享视频"))
    }
}

@Composable
internal fun PlayerDetailBindings(
    actions: PlayerDetailActions,
    uiState: PlayerUiState,
    compactRelated: Boolean,
    modifier: Modifier,
) {
    val context = LocalContext.current
    PlayerDetailPane(
        uiState = uiState,
        compactRelatedList = compactRelated,
        onToggleWatchLater = actions.collection.onToggleWatchLater,
        onToggleFavorite = actions.collection.onToggleFavorite,
        onOpenDownloadSheet = actions.queue.onOpenDownloadSheet,
        onOpenAddBookmark = actions.queue.onOpenAddBookmark,
        onShareClick = {
            shareVideoText(context, uiState.title, uiState.url)
        },
        onOpenExternalPlayers = actions.metadata.onOpenExternalPlayers,
        onConfirmQueueNext = actions.queue.onConfirmQueueNext,
        onEndQueue = actions.queue.onEndQueue,
        onOpenQueue = actions.queue.onOpenQueue,
        onSeekTo = actions.metadata.onSeekTo,
        onAuthorClick = actions.metadata.onAuthorClick,
        onCrossSiteWorkSearch = actions.collection.onCrossSiteWorkSearch,
        onTagClick = actions.metadata.onTagClick,
        onTagLongClick = actions.metadata.onTagLongClick,
        onJumpBookmark = actions.bookmarks.onJumpBookmark,
        onEditBookmark = actions.bookmarks.onEditBookmark,
        onDeleteBookmark = actions.bookmarks.onDeleteBookmark,
        onRelatedClick = actions.bookmarks.onRelatedClick,
        onToggleLike = actions.collection.onToggleLike,
        onOpenCast = actions.collection.onOpenCast,
        onOpenShelfPicker = actions.collection.onOpenShelfPicker,
        modifier = modifier,
    )
}
