package com.raven.app.feature.reader.novel

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.model.NovelReadingDirection
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.NovelReaderPalette
import com.raven.app.core.designsystem.theme.NovelReaderTheme
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.sitespi.suspendRunCatching
import com.raven.app.feature.reader.FlingBrakeTapGuard
import com.raven.app.feature.reader.ReaderNavigator
import com.raven.app.feature.reader.ReaderWindowSession
import com.raven.app.feature.reader.observeFlingBrakePointerDown
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

internal class NovelReaderEvents {
    val seekPercent = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val scrollDelta = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val pageStep = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val pageJump = MutableSharedFlow<Int>(extraBufferCapacity = 4)
}

@Composable
fun NovelReaderScreen(
    viewModel: NovelReaderViewModel,
    onBack: () -> Unit,
    navigator: ReaderNavigator? = null,
    onOpenDirectory: (() -> Unit)? = null,
    registerVolumeKeyHandler: (((up: Boolean, isLongPress: Boolean) -> Boolean)?) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val actions = remember(viewModel) { novelReaderActions(viewModel) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val palette = NovelReaderTheme.fromId(uiState.typography.themeId).resolvePalette(LocalRavenColors.current)
    val apiPlayer = koinInject<NovelApiTtsPlayer>()
    val ttsController = remember(context, apiPlayer) { NovelTtsController(context, apiPlayer) }
    val ttsState by ttsController.state.collectAsStateWithLifecycle()
    val events = remember { NovelReaderEvents() }
    var pagedInfo by remember { mutableStateOf(0 to 1) }
    var lightboxUrl by remember { mutableStateOf<String?>(null) }

    DisposableEffect(ttsController) { onDispose { ttsController.release() } }
    NovelReadingSessionEffect(actions)
    LaunchedEffect(uiState.typography.ttsSpeechRate) { ttsController.updateSpeechRate(uiState.typography.ttsSpeechRate) }
    LaunchedEffect(uiState.typography.ttsVoiceName) { ttsController.updateVoice(uiState.typography.ttsVoiceName) }
    LaunchedEffect(uiState.showSettingsSheet) { if (!uiState.showSettingsSheet) ttsController.refreshApiSource() }
    LaunchedEffect(uiState.content?.chapterId) { if (ttsState.isActive) ttsController.stop() }
    val windowSessionKey = remember(viewModel) { Any() }
    NovelReaderWindowEffects(uiState, actions, { viewModel.uiState.value }, navigator, windowSessionKey, registerVolumeKeyHandler) { up ->
        if (uiState.typography.readingDirection == NovelReadingDirection.SCROLL) events.scrollDelta.tryEmit(if (up) -1 else 1)
        else events.pageStep.tryEmit(if (up) -1 else 1)
    }

    val exportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val text = actions.buildTxtExport() ?: return@launch
                suspendRunCatching {
                    withContext(Dispatchers.IO) {
                        val stream = context.contentResolver.openOutputStream(uri)
                            ?: error("无法打开导出文件")
                        stream.use { it.write(text.toByteArray()) }
                    }
                }.onFailure { error ->
                    RavenLog.w("NovelReader", "Failed to export novel txt (${error.javaClass.simpleName})", error)
                    viewModel._uiState.update {
                        it.copy(actionMessage = "导出失败：${error.message?.takeIf(String::isNotBlank) ?: "写入文件失败"}")
                    }
                }
            }
        }
    }
    val exportTxt: () -> Unit = { exportLauncher.launch("${uiState.novelTitle.ifBlank { "novel" }}.txt") }

    val toggleTts: () -> Unit = {
        val current = uiState.content
        if (ttsState.isActive) ttsController.stop() else if (current != null) {
            val paras = current.blocks.mapIndexedNotNull { i, b -> (b as? NovelContentBlock.Paragraph)?.text?.let { i to it } }
            ttsController.start(
                paragraphs = paras,
                startBlockIndex = uiState.initialBlockIndex,
                speechRate = uiState.typography.ttsSpeechRate,
                bookTitle = uiState.novelTitle,
                chapterTitle = current.title,
            ) { actions.navigationActions.openNextChapter() }
        }
    }

    NovelReaderStage(
        uiState, actions, palette, ttsController, ttsState, events,
        pagedInfo, { p, t -> pagedInfo = p to t }, { lightboxUrl = it }, onBack, onOpenDirectory, toggleTts, exportTxt,
    )
    NovelReaderDialogs(uiState, actions, lightboxUrl) { lightboxUrl = null }
    NovelAnnotationSheets(uiState, actions)
}

/** Runs the foreground reading-time recorder only while the reader is resumed. */
@Composable
private fun NovelReadingSessionEffect(actions: NovelReaderActions) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { actions.sessionActions.startReadingSession() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { actions.sessionActions.stopReadingSession() }
    DisposableEffect(actions) { onDispose { actions.sessionActions.stopReadingSession() } }
}

@Composable
private fun NovelReaderStage(
    uiState: NovelReaderUiState,
    actions: NovelReaderActions,
    palette: NovelReaderPalette,
    ttsController: NovelTtsController,
    ttsState: NovelTtsState,
    events: NovelReaderEvents,
    pagedInfo: Pair<Int, Int>,
    onPagedMetrics: (Int, Int) -> Unit,
    onOpenImage: (String) -> Unit,
    onBack: () -> Unit,
    onOpenDirectory: (() -> Unit)?,
    onToggleTts: () -> Unit,
    onExportTxt: () -> Unit,
) {
    val error = uiState.errorMessage
    if (!uiState.isLoading && uiState.content == null && error != null) {
        NovelReaderErrorState(
            uiState = uiState,
            onRetry = actions.navigationActions.reloadCurrent,
            onBack = onBack,
            onOpenDirectory = onOpenDirectory,
        )
        return
    }
    val isScrollMode = uiState.typography.readingDirection == NovelReadingDirection.SCROLL
    val scrollFlingGuard = remember { FlingBrakeTapGuard() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.canvas)
            .testTag("novel_reader_viewport")
            .then(if (isScrollMode) Modifier.observeFlingBrakePointerDown(scrollFlingGuard) else Modifier)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {
                actions.navigationActions.onTouchPausesAutoScroll()
                if (!isScrollMode || !scrollFlingGuard.consumeTap()) {
                    actions.navigationActions.toggleChrome()
                }
            }),
    ) {
        val content = uiState.content
        NovelReaderBody(
            uiState, actions, content, palette, ttsState, events, onPagedMetrics, onOpenImage, onBack,
            flingGuard = if (isScrollMode) scrollFlingGuard else null,
        )
        if (content != null && uiState.typography.showStatusBar && !uiState.showChrome && !ttsState.isActive) {
            val pagedLabel = if (uiState.typography.readingDirection == NovelReadingDirection.SCROLL) null else "${pagedInfo.first + 1}/${pagedInfo.second}"
            NovelBottomStatusBar(content.title, uiState.readingPercent, pagedLabel, palette, Modifier.align(Alignment.BottomCenter))
        }
        if (ttsState.isActive && !uiState.showChrome) {
            NovelTtsFloatingBar(
                ttsState, { ttsController.skipStep(-1) }, ttsController::togglePlayPause,
                { ttsController.skipStep(1) }, ttsController::stop, Modifier.align(Alignment.BottomCenter),
            )
        }
        NovelReaderHudOverlay(
            uiState, ttsState.isActive, pagedInfo.first, pagedInfo.second, onBack, onToggleTts, onExportTxt,
            { events.seekPercent.tryEmit(it) }, { events.pageJump.tryEmit(it) }, actions,
        )
    }
}

@Composable
internal fun NovelReaderErrorState(
    uiState: NovelReaderUiState,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onOpenDirectory: (() -> Unit)?,
) {
    val canOpenDirectory = uiState.chapterMissing && onOpenDirectory != null
    RavenErrorState(
        title = if (uiState.chapterMissing) "章节不存在" else "无法打开章节",
        message = uiState.errorMessage.orEmpty(),
        onRetry = onRetry,
        secondaryActionLabel = if (canOpenDirectory) "回目录" else "返回",
        onSecondaryActionClick = if (canOpenDirectory) onOpenDirectory else onBack,
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
    )
}

@Composable
private fun NovelReaderDialogs(
    uiState: NovelReaderUiState,
    actions: NovelReaderActions,
    lightboxImageUrl: String?,
    onCloseLightbox: () -> Unit,
) {
    if (uiState.showTocSheet) {
        NovelTocBottomSheet(
            volumes = uiState.volumes,
            currentChapterId = uiState.content?.chapterId,
            cachedChapterIds = uiState.cachedChapterIds,
            chapterProgress = uiState.chapterProgress,
            loadingVolumeIds = uiState.loadingVolumeIds,
            volumeErrors = uiState.volumeErrors,
            isReversed = uiState.isTocReversed,
            onToggleOrder = actions.tocActions.toggleTocOrder,
            onExpandVolume = actions.sessionActions.ensureVolumeLoaded,
            onSelectChapter = actions.navigationActions.openChapter,
            onDismiss = { actions.tocActions.setTocSheetVisible(false) },
        )
    }
    if (uiState.search.isOpen) {
        NovelSearchSheet(
            search = uiState.search,
            onQueryChange = actions.tocActions.setSearchQuery,
            onSelectHit = actions.tocActions.jumpToHit,
            onDismiss = actions.tocActions.closeSearch,
        )
    }
    val current = uiState.content
    if (lightboxImageUrl != null && current != null) {
        val urls = remember(current.chapterId) { current.blocks.filterIsInstance<NovelContentBlock.Image>().map { it.url } }
        NovelImageLightbox(urls.ifEmpty { listOf(lightboxImageUrl) }, urls.indexOf(lightboxImageUrl).coerceAtLeast(0), current.siteId, onCloseLightbox)
    }
}

@Composable
private fun NovelReaderWindowEffects(
    uiState: NovelReaderUiState,
    actions: NovelReaderActions,
    currentUiState: () -> NovelReaderUiState,
    navigator: ReaderNavigator?,
    sessionKey: Any,
    registerVolumeKeyHandler: (((up: Boolean, isLongPress: Boolean) -> Boolean)?) -> Unit,
    onVolumeTurn: (up: Boolean) -> Unit,
) {
    val token = remember(sessionKey) { "novel_reader_${UUID.randomUUID()}" }
    var session by remember(sessionKey, navigator) { mutableStateOf<ReaderWindowSession?>(null) }

    DisposableEffect(sessionKey, navigator) {
        val acquired = navigator?.acquireWindowSession(token, registerVolumeKeyHandler)
        session = acquired
        acquired?.setSystemBarsVisible(currentUiState().showChrome)
        acquired?.setKeepScreenOn(currentUiState().typography.keepScreenOn)
        onDispose {
            actions.sessionActions.flushProgress()
            acquired?.release()
            if (session === acquired) session = null
        }
    }
    LaunchedEffect(uiState.showChrome, session) { session?.setSystemBarsVisible(uiState.showChrome) }
    LaunchedEffect(uiState.typography.keepScreenOn, session) { session?.setKeepScreenOn(uiState.typography.keepScreenOn) }
    LaunchedEffect(uiState.brightnessFraction, session) { session?.setReaderBrightness(uiState.brightnessFraction) }
    LaunchedEffect(uiState.typography.volumeKeyPageTurn, session) {
        session?.registerVolumeKeyHandler(if (uiState.typography.volumeKeyPageTurn) { up, _ -> onVolumeTurn(up); true } else null)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { actions.sessionActions.flushProgress() }
}
