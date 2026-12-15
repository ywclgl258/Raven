package com.raven.app.feature.reader

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Stable
import com.raven.app.core.designsystem.theme.ReaderBackgroundPalette
import com.raven.app.core.media.reader.ExportMode
import com.raven.app.core.media.reader.PreparedExport
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.ReaderColorFilter
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** 阅读器的状态流与命令通道。 */
@Stable
internal class ReaderStreams(
    val pendingCommands: StateFlow<List<ReaderPendingCommand<ReaderEvent>>>,
    val stripScrollRequests: StateFlow<StripScrollRequest?>,
    val events: SharedFlow<ReaderEvent>,
    val scrubPreviewState: StateFlow<ReaderScrubPreview?>,
    val handleCommand: suspend (Long, suspend (ReaderEvent) -> Unit) -> Unit,
)

/** 章节、队列与页面跳转。 */
@Stable
internal class ReaderNavigationActions(
    val navigateAdjacentPage: (forward: Boolean) -> Boolean,
    val jumpToPage: (page: Int, scrollOffsetPx: Int, closeOverlays: Boolean, chapterId: String) -> Unit,
    val jumpToBookmark: (PageBookmark) -> Unit,
    val openPreviousChapter: () -> Unit,
    val openNextChapter: () -> Unit,
    val openChapter: (MediaItem) -> Unit,
    val refreshChapters: () -> Unit,
    val advanceQueue: () -> Unit,
    val dismissQueueNextCard: () -> Unit,
    val endQueueSession: () -> Unit,
    val openQueuedItem: suspend (ReaderEvent.OpenNextQueueItem, suspend () -> Boolean) -> Unit,
    val onChapterNavigationFailed: () -> Unit,
)

/** 画面加载、失败重试与阅读区交互。 */
@Stable
internal class ReaderPageActions(
    val reloadGallery: () -> Unit,
    val toggleChrome: () -> Unit,
    val handleVolumeKey: (up: Boolean, isLongPress: Boolean) -> Boolean,
    val deletePageBookmark: (String) -> Unit,
    val retryPage: (Int) -> Unit,
    val retryAppendedChapterPage: (chapterMediaId: String, pageNumber: Int) -> Unit,
    val retryAppendNextChapter: () -> Unit,
    val onInteractionStateChanged: (Boolean) -> Unit,
    val onLogicalPageChanged: (page: Int, half: WidePageHalf) -> Unit,
    val onSpreadSheetChanged: (List<Int>) -> Unit,
    val onStripEndReached: () -> Unit,
    val onStripChapterPullReleased: () -> Unit,
)

/** 视口尺寸、滚动与缩略图。 */
@Stable
internal class ReaderViewportActions(
    val onStripViewportProgress: StripProgressListener,
    val onViewportSizeChanged: (widthPx: Int, heightPx: Int) -> Unit,
    val onViewportOrientationChanged: (isLandscape: Boolean) -> Unit,
    val resumeStripScrollAfterTouch: () -> Boolean,
    val previewScrubPage: (Int) -> Unit,
    val endScrubPreview: () -> Unit,
    val loadThumbnailBitmap: suspend (pageNumber: Int, targetSizePx: Int) -> Bitmap?,
)

/** 面板、书签、提示条与新手引导。 */
@Stable
internal class ReaderPanelActions(
    val openSheet: (ReaderSheet) -> Unit,
    val dismissSheet: () -> Unit,
    val toggleQuickPanel: (ReaderQuickPanel) -> Unit,
    val toggleSpreadPageOffset: () -> Unit,
    val toggleCurrentPageBookmark: () -> Unit,
    val toggleCurrentPageImageFavorite: ((Boolean) -> Unit) -> Unit,
    val undoAutoWebtoonSwitch: () -> Unit,
    val dismissAutoWebtoonBanner: () -> Unit,
    val clearSnackbar: () -> Unit,
    val completeReaderTutorial: () -> Unit,
    val skipAllTutorials: () -> Unit,
)

/** 版式偏好。 */
@Stable
internal class ReaderLayoutPreferences(
    val setReadingMode: (ReaderMode) -> Unit,
    val setReaderFit: (ReaderFit) -> Unit,
    val setCropPercent: (Int) -> Unit,
    val setAutoTrimMargins: (Boolean) -> Unit,
    val setCombineCover: (Boolean) -> Unit,
    val setSpreadSoloWidePages: (Boolean) -> Unit,
    val setSpreadRtl: (Boolean) -> Unit,
    val toggleSpreadPageShift: () -> Unit,
    val setStripPageGapDp: (Int) -> Unit,
    val setSmartEdgeBackground: (Boolean) -> Unit,
    val setAutoWebtoonDetect: (Boolean) -> Unit,
    val setShowStatusBar: (Boolean) -> Unit,
)

/** 图像与色彩偏好。 */
@Stable
internal class ReaderPagePreferences(
    val setAutoSplitWidePages: (Boolean) -> Unit,
    val setImageUpscaleMode: (ImageUpscaleMode) -> Unit,
    val setPreferOriginalImages: (Boolean) -> Unit,
    val setPerBookOverride: (Boolean) -> Unit,
    val resetToSiteDefault: () -> Unit,
    val setPageAnimation: (ReaderPageAnimation) -> Unit,
    val setColorFilter: (ReaderColorFilter) -> Unit,
    val setColorFilterIntensity: (Int) -> Unit,
    val setBrightnessPercent: (Int) -> Unit,
    val setKeepScreenOn: (Boolean) -> Unit,
    val setSlideshowOrder: (SlideshowOrder) -> Unit,
)

/** 自动化播放与交互区偏好。 */
@Stable
internal class ReaderAutomationPreferences(
    val setSmoothStripScroll: (Boolean) -> Unit,
    val setAutoScrollSpeedDp: (Int) -> Unit,
    val setAutoPageInterval: (Int) -> Unit,
    val setResumeStripScrollAfterTouch: (Boolean) -> Unit,
    val setVolumeKeyPaging: (Boolean) -> Unit,
    val setReverseVolumeKeys: (Boolean) -> Unit,
    val setMemoryBudgetMb: (Int) -> Unit,
    val setTapZonePreset: (TapZonePreset) -> Unit,
    val setTapZonesReversed: (Boolean) -> Unit,
    val setTapZonesEnabled: (Boolean) -> Unit,
    val setTapZoneActions: (TapZoneActionsMap?) -> Unit,
    val setBackgroundPalette: (ReaderBackgroundPalette) -> Unit,
)

/** 导出与分享。 */
@Stable
internal class ReaderExportActions(
    val exportCurrentPage: (ExportMode) -> Unit,
    val exportCbz: (String?) -> Unit,
    val completeSafExport: (Context, PreparedExport, Uri?, Boolean) -> Unit,
    val prepareShareUris: (Context, String, PreparedExport) -> List<Uri>,
    val protectOpenDownloads: () -> () -> Unit,
)

/** 会话与生命周期。 */
@Stable
internal class ReaderSessionActions(
    val flushProgress: () -> Unit,
    val setAutoPagePausedByLifecycle: (Boolean) -> Unit,
    val onScreenStarted: () -> Unit,
    val startReadingSession: () -> Unit,
    val stopReadingSession: () -> Unit,
)

/**
 * Immutable event sink for the reader screen. Built once in [ReaderScreen] from the ViewModel and
 * threaded through child composables so they never see the ViewModel itself.
 */
@Stable
internal class ReaderScreenActions(
    val loadComments: LoadWorkComments?,
    val streams: ReaderStreams,
    val navigationActions: ReaderNavigationActions,
    val pageActions: ReaderPageActions,
    val viewportActions: ReaderViewportActions,
    val panelActions: ReaderPanelActions,
    val layoutPreferences: ReaderLayoutPreferences,
    val pagePreferences: ReaderPagePreferences,
    val automationPreferences: ReaderAutomationPreferences,
    val exportActions: ReaderExportActions,
    val sessionActions: ReaderSessionActions,
)

/** Builds the immutable reader event sink from the screen's ViewModel. */
internal fun readerScreenActions(viewModel: ReaderViewModel): ReaderScreenActions = ReaderScreenActions(
    loadComments = viewModel.loadComments,
    streams = ReaderStreams(
        pendingCommands = viewModel.pendingCommands,
        stripScrollRequests = viewModel.stripScrollRequests,
        events = viewModel.events,
        scrubPreviewState = viewModel.scrubPreviewState,
        handleCommand = viewModel::handleCommand,
    ),
    navigationActions = ReaderNavigationActions(
        navigateAdjacentPage = viewModel::navigateAdjacentPage,
        jumpToPage = { page, scrollOffsetPx, closeOverlays, chapterId ->
            viewModel.jumpToPage(page, scrollOffsetPx, closeOverlays, chapterId)
        },
        jumpToBookmark = { bookmark ->
            viewModel.jumpToPage(
                page = bookmark.page,
                scrollOffsetPx = bookmark.scrollOffsetPx,
                closeOverlays = true,
                chapterId = bookmark.mediaId,
            )
        },
        openPreviousChapter = { viewModel.openPreviousChapter() },
        openNextChapter = { viewModel.openNextChapter() },
        openChapter = viewModel::openChapter,
        refreshChapters = viewModel::refreshChapters,
        advanceQueue = { viewModel.advanceQueue() },
        dismissQueueNextCard = { viewModel.dismissQueueNextCard() },
        endQueueSession = { viewModel.endQueueSession() },
        openQueuedItem = viewModel::openQueuedItem,
        onChapterNavigationFailed = viewModel::onChapterNavigationFailed,
    ),
    pageActions = ReaderPageActions(
        reloadGallery = { viewModel.loadGallery(forceRefresh = true) },
        toggleChrome = viewModel::toggleChrome,
        handleVolumeKey = viewModel::handleVolumeKey,
        deletePageBookmark = viewModel::deletePageBookmark,
        retryPage = viewModel::retryPage,
        retryAppendedChapterPage = viewModel::retryAppendedChapterPage,
        retryAppendNextChapter = viewModel::retryAppendNextChapter,
        onInteractionStateChanged = viewModel::onInteractionStateChanged,
        onLogicalPageChanged = viewModel::onLogicalPageChanged,
        onSpreadSheetChanged = viewModel::onSpreadSheetChanged,
        onStripEndReached = viewModel::onStripEndReached,
        onStripChapterPullReleased = viewModel::onStripChapterPullReleased,
    ),
    viewportActions = ReaderViewportActions(
        onStripViewportProgress = viewModel::onStripViewportProgress,
        onViewportSizeChanged = viewModel::onViewportSizeChanged,
        onViewportOrientationChanged = viewModel::onViewportOrientationChanged,
        resumeStripScrollAfterTouch = { viewModel.uiState.value.resumeStripScrollAfterTouch },
        previewScrubPage = viewModel::previewScrubPage,
        endScrubPreview = viewModel::endScrubPreview,
        loadThumbnailBitmap = viewModel::loadThumbnailBitmap,
    ),
    panelActions = ReaderPanelActions(
        openSheet = viewModel::openSheet,
        dismissSheet = viewModel::dismissSheet,
        toggleQuickPanel = viewModel::toggleQuickPanel,
        toggleSpreadPageOffset = viewModel::toggleSpreadPageOffset,
        toggleCurrentPageBookmark = { viewModel.toggleCurrentPageBookmark() },
        toggleCurrentPageImageFavorite = viewModel::toggleCurrentPageImageFavorite,
        undoAutoWebtoonSwitch = viewModel::undoAutoWebtoonSwitch,
        dismissAutoWebtoonBanner = viewModel::dismissAutoWebtoonBanner,
        clearSnackbar = viewModel::clearSnackbar,
        completeReaderTutorial = viewModel::completeReaderTutorial,
        skipAllTutorials = viewModel::skipAllTutorials,
    ),
    layoutPreferences = ReaderLayoutPreferences(
        setReadingMode = viewModel::setReadingMode,
        setReaderFit = viewModel::setReaderFit,
        setCropPercent = viewModel::setCropPercent,
        setAutoTrimMargins = viewModel::setAutoTrimMargins,
        setCombineCover = viewModel::setCombineCover,
        setSpreadSoloWidePages = viewModel::setSpreadSoloWidePages,
        setSpreadRtl = viewModel::setSpreadRtl,
        toggleSpreadPageShift = viewModel::toggleSpreadPageShift,
        setStripPageGapDp = viewModel::setStripPageGapDp,
        setSmartEdgeBackground = viewModel::setSmartEdgeBackground,
        setAutoWebtoonDetect = viewModel::setAutoWebtoonDetect,
        setShowStatusBar = viewModel::setShowStatusBar,
    ),
    pagePreferences = ReaderPagePreferences(
        setAutoSplitWidePages = viewModel::setAutoSplitWidePages,
        setImageUpscaleMode = viewModel::setImageUpscaleMode,
        setPreferOriginalImages = viewModel::setPreferOriginalImages,
        setPerBookOverride = viewModel::setPerBookOverride,
        resetToSiteDefault = viewModel::resetToSiteDefault,
        setPageAnimation = viewModel::setPageAnimation,
        setColorFilter = viewModel::setColorFilter,
        setColorFilterIntensity = viewModel::setColorFilterIntensity,
        setBrightnessPercent = viewModel::setBrightnessPercent,
        setKeepScreenOn = viewModel::setKeepScreenOn,
        setSlideshowOrder = viewModel::setSlideshowOrder,
    ),
    automationPreferences = ReaderAutomationPreferences(
        setSmoothStripScroll = viewModel::setSmoothStripScroll,
        setAutoScrollSpeedDp = viewModel::setAutoScrollSpeedDp,
        setAutoPageInterval = viewModel::setAutoPageInterval,
        setResumeStripScrollAfterTouch = viewModel::setResumeStripScrollAfterTouch,
        setVolumeKeyPaging = viewModel::setVolumeKeyPaging,
        setReverseVolumeKeys = viewModel::setReverseVolumeKeys,
        setMemoryBudgetMb = viewModel::setMemoryBudgetMb,
        setTapZonePreset = viewModel::setTapZonePreset,
        setTapZonesReversed = viewModel::setTapZonesReversed,
        setTapZonesEnabled = viewModel::setTapZonesEnabled,
        setTapZoneActions = viewModel::setTapZoneActions,
        setBackgroundPalette = viewModel::setBackgroundPalette,
    ),
    exportActions = ReaderExportActions(
        exportCurrentPage = viewModel::exportCurrentPage,
        exportCbz = viewModel::exportCbz,
        completeSafExport = { context, prepared, uri, tree ->
            viewModel.completeSafExport(prepared, uri, tree, context.contentResolver)
        },
        prepareShareUris = viewModel::prepareShareUris,
        protectOpenDownloads = viewModel::protectOpenDownloads,
    ),
    sessionActions = ReaderSessionActions(
        flushProgress = viewModel::flushProgress,
        setAutoPagePausedByLifecycle = viewModel::setAutoPagePausedByLifecycle,
        onScreenStarted = viewModel::onScreenStarted,
        startReadingSession = viewModel::startReadingSession,
        stopReadingSession = viewModel::stopReadingSession,
    ),
)
