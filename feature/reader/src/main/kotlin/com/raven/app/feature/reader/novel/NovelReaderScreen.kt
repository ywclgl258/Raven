package com.raven.app.feature.reader.novel

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.model.NovelReadingDirection
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.NovelReaderPalette
import com.raven.app.core.designsystem.theme.NovelReaderTheme
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.feature.reader.ReaderNavigator
import com.raven.app.feature.reader.ReaderWindowSession
import java.util.UUID
import kotlinx.coroutines.flow.MutableSharedFlow

private class NovelReaderEvents {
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
    registerVolumeKeyHandler: (((up: Boolean, isLongPress: Boolean) -> Boolean)?) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val actions = remember(viewModel) { novelReaderActions(viewModel) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val palette = NovelReaderTheme.fromId(uiState.typography.themeId).resolvePalette(LocalRavenColors.current)
    val apiPlayer = remember(context) { org.koin.java.KoinJavaComponent.get<NovelApiTtsPlayer>(NovelApiTtsPlayer::class.java) }
    val ttsController = remember(context) { NovelTtsController(context, apiPlayer) }
    val ttsState by ttsController.state.collectAsStateWithLifecycle()
    val events = remember { NovelReaderEvents() }
    var pagedInfo by remember { mutableStateOf(0 to 1) }
    var lightboxUrl by remember { mutableStateOf<String?>(null) }

    DisposableEffect(ttsController) { onDispose { ttsController.release() } }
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
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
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
            ttsController.start(paras, uiState.initialBlockIndex, uiState.typography.ttsSpeechRate) { actions.openNextChapter() }
        }
    }

    NovelReaderStage(
        uiState, actions, palette, ttsController, ttsState, events,
        pagedInfo, { p, t -> pagedInfo = p to t }, { lightboxUrl = it }, onBack, toggleTts, exportTxt,
    )
    NovelReaderDialogs(uiState, actions, lightboxUrl) { lightboxUrl = null }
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
    onToggleTts: () -> Unit,
    onExportTxt: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.canvas)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {
                actions.onTouchPausesAutoScroll()
                actions.toggleChrome()
            }),
    ) {
        val content = uiState.content
        when {
            uiState.isLoading && content == null -> NovelCenteredLoading(message = "正在加载章节正文…")
            uiState.errorMessage != null && content == null -> RavenErrorState(uiState.errorMessage, actions.reloadCurrent)
            content != null && uiState.typography.readingDirection == NovelReadingDirection.SCROLL -> NovelScrollContentView(
                content = content,
                typography = uiState.typography,
                palette = palette,
                initialBlockIndex = uiState.initialBlockIndex,
                ttsBlockIndex = ttsState.currentBlockIndex,
                highlightBlockIndex = uiState.highlightBlockIndex,
                autoScrollEnabled = uiState.autoScrollEnabled,
                autoScrollSpeedDp = uiState.typography.autoScrollSpeedDp,
                seekPercentEvents = events.seekPercent,
                scrollDeltaEvents = events.scrollDelta,
                onProgressChanged = actions.reportReadingPosition,
                onOpenImage = onOpenImage,
                onPrevChapter = actions.openPreviousChapter,
                onNextChapter = actions.openNextChapter,
            )
            content != null -> NovelPagedContentView(
                content, uiState.typography, palette, uiState.initialBlockIndex, events.pageStep, events.pageJump,
                actions.toggleChrome,
                { blockIdx, pct, page, total -> onPagedMetrics(page, total); actions.reportReadingPosition(blockIdx, pct) },
                onOpenImage, actions.openPreviousChapter, actions.openNextChapter,
            )
        }
        if (content != null && uiState.typography.showStatusBar && !uiState.showChrome) {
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
            onToggleOrder = actions.toggleTocOrder,
            onExpandVolume = actions.ensureVolumeLoaded,
            onSelectChapter = actions.openChapter,
            onDismiss = { actions.setTocSheetVisible(false) },
        )
    }
    if (uiState.search.isOpen) {
        NovelSearchSheet(
            search = uiState.search,
            onQueryChange = actions.setSearchQuery,
            onSelectHit = actions.jumpToHit,
            onDismiss = actions.closeSearch,
        )
    }
    if (uiState.showSettingsSheet) {
        NovelSettingsBottomSheet(
            uiState.typography, uiState.activeSettingsTab, actions.selectSettingsTab,
            actions.updateTypography, { actions.setSettingsSheetVisible(false) },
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
            actions.flushProgress()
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
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { actions.flushProgress() }
}
