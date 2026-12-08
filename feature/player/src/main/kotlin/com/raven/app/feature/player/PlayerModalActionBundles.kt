package com.raven.app.feature.player

import com.raven.app.core.media.cast.LanCastDevice
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.VideoStream

/**
 * Action bundles for the modal-sheet and detail-pane clusters, built at the screen boundary so the
 * destinations never receive the ViewModel directly.
 */
internal class PlayerModalActions(
    val setSessionSpeed: (Float) -> Unit,
    val resetSessionSpeedToDefault: () -> Unit,
    val selectStream: (VideoStream, Boolean) -> Unit,
    val selectQueueItem: (Int) -> Boolean,
    val removeQueueItem: (Int) -> Boolean,
    val updateAutoContinuePreference: (Boolean) -> Unit,
    val cancelAutoContinueCountdown: () -> Unit,
    val setQueueRepeatMode: (QueueRepeatMode) -> Unit,
    val setQueueShuffle: (Boolean) -> Unit,
    val setDiagnosticsHudVisible: (Boolean) -> Unit,
    val hasVideoDownloadSource: (SiteId?) -> Boolean,
    val enqueueDownload: (VideoStream?, String) -> Unit,
    val discoverCast: () -> Unit,
    val castToDevice: (LanCastDevice) -> Unit,
    val stopCast: () -> Unit,
    val toggleCastPlayback: () -> Unit,
    val castSeek: (Long) -> Unit,
    val castVolume: (Int) -> Unit,
    val launchSystemExternalPlayer: () -> Boolean,
    val setLocked: (Boolean) -> Unit,
    val pipAspectRatioPair: () -> Pair<Int, Int>?,
    val currentPlaybackPositionMs: () -> Long,
    val updateDefaultSpeedPreference: (Float) -> Unit,
    val updateLongPressSpeedPreference: (Float) -> Unit,
    val updateSeekStepSecondsPreference: (Int) -> Unit,
    val updateGestureSensitivitySecondsPreference: (Int) -> Unit,
    val updateAutoFullscreenPreference: (Boolean) -> Unit,
    val updateAutoDownloadPreference: (Boolean) -> Unit,
    val setVolumeBoostPercent: (Int) -> Unit,
    val resetSitePlaybackPreferences: () -> Unit,
    val updateDefaultResizeMode: (VideoResizeMode) -> Unit,
    val setLoopA: (Long) -> Unit,
    val setLoopB: (Long) -> Boolean,
    val jumpToLoopStart: () -> Unit,
    val togglePlayPause: () -> Unit,
    val seekBy: (Long) -> Unit,
    val clearLoop: () -> Unit,
    val saveSkipRule: (Int, Int, Int, Boolean) -> Unit,
    val clearSkipRule: () -> Unit,
    val setSleepTimerMinutes: (Int) -> Boolean,
    val cancelSleepTimer: () -> Unit,
    val addTimeBookmark: (String, String, Long, Long?) -> Unit,
    val updateTimeBookmark: (TimeBookmark, String, String) -> Unit,
    val toggleTagFavorite: (TagRef) -> Unit,
    val saveCustomTagTranslation: (TagRef, String) -> Unit,
    val selectAudioTrack: (Int, Int) -> Unit,
    val selectSubtitleTrack: (Int, Int) -> Unit,
    val disableSubtitles: () -> Unit,
    val selectExternalSubtitle: () -> Unit,
    val removeExternalSubtitle: () -> Unit,
    val updateSubtitleAppearance: (Int, Int, Float) -> Unit,
    val setSubtitleOffsetSeconds: (Float) -> Unit,
    val adjustSubtitleOffsetMs: (Int) -> Unit,
    val setShelfMembership: (String, Boolean) -> Unit,
    val createShelfAndAdd: (String) -> Unit,
)

internal class PlayerDetailActions(
    val onToggleWatchLater: () -> Unit,
    val onToggleFavorite: () -> Unit,
    val onToggleLike: () -> Unit,
    val onOpenDownloadSheet: () -> Unit,
    val onOpenAddBookmark: () -> Unit,
    val onOpenExternalPlayers: () -> Unit,
    val onConfirmQueueNext: () -> Unit,
    val onEndQueue: () -> Unit,
    val onOpenQueue: () -> Unit,
    val onSeekTo: (Long) -> Unit,
    val onAuthorClick: (AuthorRef) -> Unit,
    val onTagClick: (TagRef) -> Unit,
    val onTagLongClick: (PlayerTagDisplay) -> Unit,
    val onJumpBookmark: (TimeBookmark) -> Unit,
    val onEditBookmark: (TimeBookmark) -> Unit,
    val onDeleteBookmark: (TimeBookmark) -> Unit,
    val onRelatedClick: (MediaItem) -> Unit,
    val onOpenCast: () -> Unit,
    val onOpenShelfPicker: () -> Unit,
    val onCrossSiteWorkSearch: (String) -> Unit,
)

internal fun playerModalActions(viewModel: PlayerViewModel) = PlayerModalActions(
    setSessionSpeed = viewModel::setSessionSpeed,
    resetSessionSpeedToDefault = viewModel::resetSessionSpeedToDefault,
    selectStream = viewModel::selectStream,
    selectQueueItem = viewModel::selectQueueItem,
    removeQueueItem = viewModel::removeQueueItem,
    updateAutoContinuePreference = viewModel::updateAutoContinuePreference,
    cancelAutoContinueCountdown = viewModel::cancelAutoContinueCountdown,
    setQueueRepeatMode = viewModel.playbackExtras::setQueueRepeatMode,
    setQueueShuffle = viewModel.playbackExtras::setQueueShuffle,
    setDiagnosticsHudVisible = viewModel.playbackExtras::setDiagnosticsHudVisible,
    hasVideoDownloadSource = viewModel::hasVideoDownloadSource,
    enqueueDownload = viewModel::enqueueDownload,
    discoverCast = viewModel.cast::discover,
    castToDevice = viewModel.cast::cast,
    stopCast = { viewModel.cast.stop() },
    toggleCastPlayback = viewModel.cast::toggleCastPlayback,
    castSeek = viewModel.cast::seekCastTo,
    castVolume = viewModel.cast::setCastVolume,
    launchSystemExternalPlayer = viewModel::launchSystemExternalPlayer,
    setLocked = viewModel::setLocked,
    pipAspectRatioPair = viewModel::pipAspectRatioPair,
    currentPlaybackPositionMs = viewModel::currentPlaybackPositionMs,
    updateDefaultSpeedPreference = viewModel::updateDefaultSpeedPreference,
    updateLongPressSpeedPreference = viewModel::updateLongPressSpeedPreference,
    updateSeekStepSecondsPreference = viewModel::updateSeekStepSecondsPreference,
    updateGestureSensitivitySecondsPreference = viewModel::updateGestureSensitivitySecondsPreference,
    updateAutoFullscreenPreference = viewModel::updateAutoFullscreenPreference,
    updateAutoDownloadPreference = viewModel::updateAutoDownloadPreference,
    setVolumeBoostPercent = viewModel::setVolumeBoostPercent,
    resetSitePlaybackPreferences = viewModel::resetSitePlaybackPreferences,
    updateDefaultResizeMode = viewModel::updateDefaultResizeMode,
    setLoopA = viewModel::setLoopA,
    setLoopB = viewModel::setLoopB,
    jumpToLoopStart = viewModel::jumpToLoopStart,
    togglePlayPause = viewModel::togglePlayPause,
    seekBy = viewModel::seekBy,
    clearLoop = viewModel::clearLoop,
    saveSkipRule = viewModel::saveSkipRule,
    clearSkipRule = viewModel::clearSkipRule,
    setSleepTimerMinutes = viewModel::setSleepTimerMinutes,
    cancelSleepTimer = viewModel::cancelSleepTimer,
    addTimeBookmark = viewModel::addTimeBookmark,
    updateTimeBookmark = viewModel::updateTimeBookmark,
    toggleTagFavorite = viewModel::toggleTagFavorite,
    saveCustomTagTranslation = viewModel::saveCustomTagTranslation,
    selectAudioTrack = viewModel::selectAudioTrack,
    selectSubtitleTrack = viewModel::selectSubtitleTrack,
    disableSubtitles = viewModel::disableSubtitles,
    selectExternalSubtitle = viewModel::selectExternalSubtitle,
    removeExternalSubtitle = viewModel::removeExternalSubtitle,
    updateSubtitleAppearance = viewModel::updateSubtitleAppearance,
    setSubtitleOffsetSeconds = viewModel::setSubtitleOffsetSeconds,
    adjustSubtitleOffsetMs = viewModel::adjustSubtitleOffsetMs,
    setShelfMembership = viewModel::setShelfMembership,
    createShelfAndAdd = viewModel::createShelfAndAdd,
)

internal fun playerDetailActions(
    viewModel: PlayerViewModel,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
) = PlayerDetailActions(
    onToggleWatchLater = viewModel::toggleWatchLater,
    onToggleFavorite = viewModel::toggleFavorite,
    onToggleLike = viewModel::toggleLike,
    onOpenDownloadSheet = { overlay.activeSheet = PlayerSheet.Download },
    onOpenAddBookmark = {
        overlay.activeSheet = PlayerSheet.BookmarkEditor(
            initialPositionMs = viewModel.currentPlaybackPositionMs(),
        )
    },
    onOpenExternalPlayers = { overlay.activeSheet = PlayerSheet.ExternalPlayers },
    onConfirmQueueNext = { viewModel.confirmAdvanceQueue() },
    onEndQueue = viewModel::endQueue,
    onOpenQueue = { overlay.activeSheet = PlayerSheet.Queue },
    onSeekTo = viewModel::seekTo,
    onAuthorClick = { author -> uiState.siteId?.let { navigator.openAuthorFeed(it, author) } },
    onTagClick = { tag -> uiState.siteId?.let { navigator.openTagFeed(it, tag) } },
    onTagLongClick = { tagDisplay -> overlay.activeSheet = PlayerSheet.TagActions(tagDisplay) },
    onJumpBookmark = viewModel::jumpToTimeBookmark,
    onEditBookmark = { bookmark -> overlay.activeSheet = PlayerSheet.BookmarkEditor(editingBookmark = bookmark) },
    onDeleteBookmark = { bookmark -> viewModel.deleteTimeBookmark(bookmark.id) },
    onRelatedClick = { item ->
        if (item.kind.isVideo) {
            viewModel.selectRelatedVideo(item)
        } else {
            navigator.openGallery(item.siteId, item.id, item.url)
        }
    },
    onOpenCast = {
        viewModel.cast.discover()
        overlay.activeSheet = PlayerSheet.Cast
    },
    onOpenShelfPicker = { overlay.activeSheet = PlayerSheet.ShelfPicker },
    onCrossSiteWorkSearch = { query -> uiState.siteId?.let { navigator.openCrossSiteWorkSearch(it, query) } },
)
