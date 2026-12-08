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
        onToggleWatchLater = actions.onToggleWatchLater,
        onToggleFavorite = actions.onToggleFavorite,
        onOpenDownloadSheet = actions.onOpenDownloadSheet,
        onOpenAddBookmark = actions.onOpenAddBookmark,
        onShareClick = {
            shareVideoText(context, uiState.title, uiState.url)
        },
        onOpenExternalPlayers = actions.onOpenExternalPlayers,
        onConfirmQueueNext = actions.onConfirmQueueNext,
        onEndQueue = actions.onEndQueue,
        onOpenQueue = actions.onOpenQueue,
        onSeekTo = actions.onSeekTo,
        onAuthorClick = actions.onAuthorClick,
        onCrossSiteWorkSearch = actions.onCrossSiteWorkSearch,
        onTagClick = actions.onTagClick,
        onTagLongClick = actions.onTagLongClick,
        onJumpBookmark = actions.onJumpBookmark,
        onEditBookmark = actions.onEditBookmark,
        onDeleteBookmark = actions.onDeleteBookmark,
        onRelatedClick = actions.onRelatedClick,
        onToggleLike = actions.onToggleLike,
        onOpenCast = actions.onOpenCast,
        onOpenShelfPicker = actions.onOpenShelfPicker,
        modifier = modifier,
    )
}
