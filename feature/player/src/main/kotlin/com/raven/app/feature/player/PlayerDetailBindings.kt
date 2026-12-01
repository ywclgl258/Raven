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
    viewModel: PlayerViewModel,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    compactRelated: Boolean,
    paneModifier: Modifier,
) {
    val context = LocalContext.current
    PlayerDetailPane(
        uiState = uiState,
        compactRelatedList = compactRelated,
        onToggleWatchLater = { viewModel.toggleWatchLater() },
        onToggleFavorite = { viewModel.toggleFavorite() },
        onOpenDownloadSheet = { overlay.activeSheet = PlayerSheet.Download },
        onOpenAddBookmark = {
            overlay.activeSheet = PlayerSheet.BookmarkEditor(
                initialPositionMs = viewModel.currentPlaybackPositionMs(),
            )
        },
        onShareClick = {
            shareVideoText(context, uiState.title, uiState.url)
        },
        onOpenExternalPlayers = { overlay.activeSheet = PlayerSheet.ExternalPlayers },
        onConfirmQueueNext = { viewModel.confirmAdvanceQueue() },
        onEndQueue = { viewModel.endQueue() },
        onOpenQueue = { overlay.activeSheet = PlayerSheet.Queue },
        onSeekTo = { positionMs -> viewModel.seekTo(positionMs) },
        onAuthorClick = { author ->
            uiState.siteId?.let { siteId -> navigator.openAuthorFeed(siteId, author) }
        },
        onCrossSiteWorkSearch = { query ->
            uiState.siteId?.let { siteId -> navigator.openCrossSiteWorkSearch(siteId, query) }
        },
        onTagClick = { tag ->
            uiState.siteId?.let { siteId -> navigator.openTagFeed(siteId, tag) }
        },
        onTagLongClick = { tagDisplay ->
            overlay.activeSheet = PlayerSheet.TagActions(tagDisplay)
        },
        onJumpBookmark = { bookmark -> viewModel.jumpToTimeBookmark(bookmark) },
        onEditBookmark = { bookmark ->
            overlay.activeSheet = PlayerSheet.BookmarkEditor(editingBookmark = bookmark)
        },
        onDeleteBookmark = { bookmark -> viewModel.deleteTimeBookmark(bookmark.id) },
        onRelatedClick = { item ->
            if (item.kind.isVideo) {
                viewModel.selectRelatedVideo(item)
            } else {
                navigator.openGallery(item.siteId, item.id, item.url)
            }
        },
        onToggleLike = viewModel::toggleLike,
        onOpenCast = {
            viewModel.discoverCastDevices()
            overlay.activeSheet = PlayerSheet.Cast
        },
        onOpenShelfPicker = { overlay.activeSheet = PlayerSheet.ShelfPicker },
        modifier = paneModifier,
    )
}
