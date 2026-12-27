package com.raven.app.feature.player

import com.raven.app.core.media.cast.LanCastDevice
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.VideoStream

/** 队列顺序、自动连播与随机播放。 */
internal class PlayerQueueActions(
    val selectQueueItem: (Int) -> Boolean,
    val removeQueueItem: (Int) -> Boolean,
    val updateAutoContinuePreference: (Boolean) -> Unit,
    val cancelAutoContinueCountdown: () -> Unit,
    val setQueueRepeatMode: (QueueRepeatMode) -> Unit,
    val setQueueShuffle: (Boolean) -> Unit,
)

/** 局域网投屏。 */
internal class PlayerCastActions(
    val discoverCast: () -> Unit,
    val castToDevice: (LanCastDevice) -> Unit,
    val stopCast: () -> Unit,
    val toggleCastPlayback: () -> Unit,
    val castSeek: (Long) -> Unit,
    val castVolume: (Int) -> Unit,
)

/** 站点级播放偏好。 */
internal class PlayerPreferenceActions(
    val updateDefaultSpeedPreference: (Float) -> Unit,
    val updateLongPressSpeedPreference: (Float) -> Unit,
    val updateSeekStepSecondsPreference: (Int) -> Unit,
    val updateGestureSensitivitySecondsPreference: (Int) -> Unit,
    val updateAutoFullscreenPreference: (Boolean) -> Unit,
    val updateAutoDownloadPreference: (Boolean) -> Unit,
    val setVolumeBoostPercent: (Int) -> Unit,
    val resetSitePlaybackPreferences: () -> Unit,
    val updateDefaultResizeMode: (VideoResizeMode) -> Unit,
)

/** 循环片段与跳过片头规则。 */
internal class PlayerLoopActions(
    val setLoopA: (Long) -> Unit,
    val setLoopB: (Long) -> Boolean,
    val jumpToLoopStart: () -> Unit,
    val clearLoop: () -> Unit,
    val saveSkipRule: (Int, Int, Int, Boolean) -> Unit,
    val clearSkipRule: () -> Unit,
)

/** 音轨、字幕轨与字幕样式。 */
internal class PlayerSubtitleActions(
    val selectAudioTrack: (Int, Int) -> Unit,
    val selectSubtitleTrack: (Int, Int) -> Unit,
    val disableSubtitles: () -> Unit,
    val selectExternalSubtitle: () -> Unit,
    val removeExternalSubtitle: () -> Unit,
    val updateSubtitleAppearance: (Int, Int, Float) -> Unit,
    val setSubtitleOffsetSeconds: (Float) -> Unit,
    val adjustSubtitleOffsetMs: (Int) -> Unit,
)

/** 播放面板与下载弹层入口。 */
internal class PlayerSheetActions(
    val setSessionSpeed: (Float) -> Unit,
    val resetSessionSpeedToDefault: () -> Unit,
    val selectStream: (VideoStream, Boolean) -> Unit,
    val retryPlaybackSource: (String) -> Unit,
    val hasVideoDownloadSource: (SiteId?) -> Boolean,
    val deleteDownload: (DownloadItem) -> Unit,
    val enqueueDownload: (VideoStream?, String) -> Unit,
    val launchSystemExternalPlayer: () -> Boolean,
    val setLocked: (Boolean) -> Unit,
    val pipAspectRatioPair: () -> Pair<Int, Int>?,
    val currentPlaybackPositionMs: () -> Long,
    val setSleepTimerMinutes: (Int) -> Boolean,
    val cancelSleepTimer: () -> Unit,
)

/** 标签、收藏、片单与时间书签。 */
internal class PlayerLibraryActions(
    val toggleTagFavorite: (TagRef) -> Unit,
    val saveCustomTagTranslation: (TagRef, String) -> Unit,
    val setShelfMembership: (String, Boolean) -> Unit,
    val createShelfAndAdd: (String) -> Unit,
    val addTimeBookmark: (String, String, Long, Long?) -> Unit,
    val updateTimeBookmark: (TimeBookmark, String, String) -> Unit,
    val showMessage: (String) -> Unit = {},
)

/** 播放暂停、快进与诊断浮层。 */
internal class PlayerTransportActions(
    val seekPrecisely: (Long) -> Unit,
    val togglePlayPause: () -> Unit,
    val seekBy: (Long) -> Unit,
    val setDiagnosticsHudVisible: (Boolean) -> Unit,
)

/**
 * Action bundles for the modal-sheet and detail-pane clusters, built at the screen boundary so the
 * destinations never receive the ViewModel directly.
 */
internal class PlayerModalActions(
    val queue: PlayerQueueActions,
    val cast: PlayerCastActions,
    val preferences: PlayerPreferenceActions,
    val loop: PlayerLoopActions,
    val subtitles: PlayerSubtitleActions,
    val sheets: PlayerSheetActions,
    val library: PlayerLibraryActions,
    val transport: PlayerTransportActions,
)

/** 详情面板的收藏、片单与投屏入口。 */
internal class PlayerDetailCollectionActions(
    val onToggleWatchLater: () -> Unit,
    val onToggleFavorite: () -> Unit,
    val onToggleLike: () -> Unit,
    val onOpenShelfPicker: () -> Unit,
    val onCrossSiteWorkSearch: (String) -> Unit,
    val onOpenCast: () -> Unit,
)

/** 详情面板的下载、书签与队列入口。 */
internal class PlayerDetailQueueActions(
    val onOpenDownloadSheet: () -> Unit,
    val onOpenAddBookmark: () -> Unit,
    val onConfirmQueueNext: () -> Unit,
    val onEndQueue: () -> Unit,
    val onOpenQueue: () -> Unit,
)

/** 详情面板的元数据跳转。 */
internal class PlayerDetailMetadataActions(
    val onOpenExternalPlayers: () -> Unit,
    val onSeekTo: (Long) -> Unit,
    val onAuthorClick: (AuthorRef) -> Unit,
    val onTagClick: (TagRef) -> Unit,
    val onTagLongClick: (PlayerTagDisplay) -> Unit,
    val onAuthorLongClick: (AuthorRef) -> Unit = {},
)

/** 详情面板的时间书签与相关推荐。 */
internal class PlayerDetailBookmarkActions(
    val onJumpBookmark: (TimeBookmark) -> Unit,
    val onEditBookmark: (TimeBookmark) -> Unit,
    val onDeleteBookmark: (TimeBookmark) -> Unit,
    val onRelatedClick: (MediaItem) -> Unit,
)

internal class PlayerDetailActions(
    val collection: PlayerDetailCollectionActions,
    val queue: PlayerDetailQueueActions,
    val metadata: PlayerDetailMetadataActions,
    val bookmarks: PlayerDetailBookmarkActions,
)

internal fun playerModalActions(viewModel: PlayerViewModel) = PlayerModalActions(
    queue = PlayerQueueActions(
        selectQueueItem = viewModel::selectQueueItem,
        removeQueueItem = viewModel::removeQueueItem,
        updateAutoContinuePreference = viewModel::updateAutoContinuePreference,
        cancelAutoContinueCountdown = viewModel::cancelAutoContinueCountdown,
        setQueueRepeatMode = viewModel.playbackExtras::setQueueRepeatMode,
        setQueueShuffle = viewModel.playbackExtras::setQueueShuffle,
    ),
    cast = PlayerCastActions(
        discoverCast = viewModel.cast::discover,
        castToDevice = viewModel.cast::cast,
        stopCast = { viewModel.cast.stop() },
        toggleCastPlayback = viewModel.cast::toggleCastPlayback,
        castSeek = viewModel.cast::seekCastTo,
        castVolume = viewModel.cast::setCastVolume,
    ),
    preferences = PlayerPreferenceActions(
        updateDefaultSpeedPreference = viewModel::updateDefaultSpeedPreference,
        updateLongPressSpeedPreference = viewModel::updateLongPressSpeedPreference,
        updateSeekStepSecondsPreference = viewModel::updateSeekStepSecondsPreference,
        updateGestureSensitivitySecondsPreference = viewModel::updateGestureSensitivitySecondsPreference,
        updateAutoFullscreenPreference = viewModel::updateAutoFullscreenPreference,
        updateAutoDownloadPreference = viewModel::updateAutoDownloadPreference,
        setVolumeBoostPercent = viewModel::setVolumeBoostPercent,
        resetSitePlaybackPreferences = viewModel::resetSitePlaybackPreferences,
        updateDefaultResizeMode = viewModel::updateDefaultResizeMode,
    ),
    loop = PlayerLoopActions(
        setLoopA = viewModel::setLoopA,
        setLoopB = viewModel::setLoopB,
        jumpToLoopStart = viewModel::jumpToLoopStart,
        clearLoop = viewModel::clearLoop,
        saveSkipRule = viewModel::saveSkipRule,
        clearSkipRule = viewModel::clearSkipRule,
    ),
    subtitles = PlayerSubtitleActions(
        selectAudioTrack = viewModel::selectAudioTrack,
        selectSubtitleTrack = viewModel::selectSubtitleTrack,
        disableSubtitles = viewModel::disableSubtitles,
        selectExternalSubtitle = viewModel::selectExternalSubtitle,
        removeExternalSubtitle = viewModel::removeExternalSubtitle,
        updateSubtitleAppearance = viewModel::updateSubtitleAppearance,
        setSubtitleOffsetSeconds = viewModel::setSubtitleOffsetSeconds,
        adjustSubtitleOffsetMs = viewModel::adjustSubtitleOffsetMs,
    ),
    sheets = PlayerSheetActions(
        setSessionSpeed = viewModel::setSessionSpeed,
        resetSessionSpeedToDefault = viewModel::resetSessionSpeedToDefault,
        selectStream = viewModel::selectStream,
        retryPlaybackSource = viewModel.mediaLoader::retryPlaybackSource,
        hasVideoDownloadSource = viewModel::hasVideoDownloadSource,
        deleteDownload = viewModel::deleteDownload,
        enqueueDownload = viewModel::enqueueDownload,
        launchSystemExternalPlayer = viewModel::launchSystemExternalPlayer,
        setLocked = viewModel::setLocked,
        pipAspectRatioPair = viewModel::pipAspectRatioPair,
        currentPlaybackPositionMs = viewModel::currentPlaybackPositionMs,
        setSleepTimerMinutes = viewModel::setSleepTimerMinutes,
        cancelSleepTimer = viewModel::cancelSleepTimer,
    ),
    library = PlayerLibraryActions(
        toggleTagFavorite = viewModel::toggleTagFavorite,
        saveCustomTagTranslation = viewModel::saveCustomTagTranslation,
        setShelfMembership = viewModel::setShelfMembership,
        createShelfAndAdd = viewModel::createShelfAndAdd,
        addTimeBookmark = viewModel::addTimeBookmark,
        updateTimeBookmark = viewModel::updateTimeBookmark,
        showMessage = viewModel::showMessage,
    ),
    transport = PlayerTransportActions(
        seekPrecisely = { viewModel.transport.seekTo(it, exact = true) },
        togglePlayPause = viewModel::togglePlayPause,
        seekBy = viewModel::seekBy,
        setDiagnosticsHudVisible = viewModel.playbackExtras::setDiagnosticsHudVisible,
    ),
)

internal fun playerDetailActions(
    viewModel: PlayerViewModel,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
) = PlayerDetailActions(
    collection = PlayerDetailCollectionActions(
        onToggleWatchLater = viewModel::toggleWatchLater,
        onToggleFavorite = viewModel::toggleFavorite,
        onToggleLike = viewModel::toggleLike,
        onOpenShelfPicker = { overlay.activeSheet = PlayerSheet.ShelfPicker },
        onCrossSiteWorkSearch = { query -> uiState.siteId?.let { navigator.openCrossSiteWorkSearch(it, query) } },
        onOpenCast = {
            viewModel.cast.discover()
            overlay.activeSheet = PlayerSheet.Cast
        },
    ),
    queue = PlayerDetailQueueActions(
        onOpenDownloadSheet = { overlay.activeSheet = PlayerSheet.Download },
        onOpenAddBookmark = {
            overlay.activeSheet = PlayerSheet.BookmarkEditor(
                initialPositionMs = viewModel.currentPlaybackPositionMs(),
            )
        },
        onConfirmQueueNext = { viewModel.confirmAdvanceQueue() },
        onEndQueue = viewModel::endQueue,
        onOpenQueue = { overlay.activeSheet = PlayerSheet.Queue },
    ),
    metadata = PlayerDetailMetadataActions(
        onOpenExternalPlayers = { overlay.activeSheet = PlayerSheet.ExternalPlayers },
        onSeekTo = viewModel::seekTo,
        onAuthorClick = { author -> uiState.siteId?.let { navigator.openAuthorFeed(it, author) } },
        onTagClick = { tag -> uiState.siteId?.let { navigator.openTagFeed(it, tag) } },
        onTagLongClick = { tagDisplay -> overlay.activeSheet = PlayerSheet.TagActions(tagDisplay) },
        onAuthorLongClick = { author -> overlay.activeSheet = PlayerSheet.AuthorActions(author) },
    ),
    bookmarks = PlayerDetailBookmarkActions(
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
    ),
)
