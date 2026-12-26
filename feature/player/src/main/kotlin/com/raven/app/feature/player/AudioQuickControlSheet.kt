@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenBottomSheetStyle
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSheetDetent
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.media.playback.AudioRepeatMode
import com.raven.app.core.media.playback.AudioSleepTimerState
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.koin.compose.koinInject
import kotlin.math.roundToInt
import com.raven.app.core.media.playback.toggleShuffleMode
import com.raven.app.core.media.playback.cancelSleepTimer
import com.raven.app.core.media.playback.cycleRepeatMode
import com.raven.app.core.media.playback.setSleepAfterCurrentTrack
import com.raven.app.core.media.playback.setSleepTimerMinutes
import com.raven.app.core.media.playback.setSpeed
import com.raven.app.core.media.playback.setSeekStepSeconds

/** Fraction of the window height used by the quick control sheet. */
internal const val AUDIO_QUICK_SHEET_HEIGHT_FRACTION = 0.66f

/**
 * 跨页面音声快速控制面板：点击迷你条后以 2/3 屏高上滑弹出。
 *
 * 面板顶部标明「来自哪个站点 · 正在跨页面后台播放」，让用户在浏览其他站点/页面时
 * 也能明确当前播放来源；底部提供跳转完整作品详情页的入口。
 */
@Composable
fun AudioQuickControlSheet(
    onDismiss: () -> Unit,
    onOpenDetail: (RavenRoute.AudioWork) -> Unit,
) {
    val controller = koinInject<AudioPlaybackController>()
    val siteRegistry = koinInject<SiteRegistry>()
    val structuralPlaybackFlow = remember(controller) {
        controller.state
            .map { current ->
                if (current == null || current.positionMs == 0L) current else current.copy(positionMs = 0L)
            }
            .distinctUntilChanged()
    }
    val initialStructural = remember(controller) {
        controller.state.value?.let { current ->
            if (current.positionMs == 0L) current else current.copy(positionMs = 0L)
        }
    }
    val playback by structuralPlaybackFlow.collectAsStateWithLifecycle(initialValue = initialStructural)
    val repeatMode by controller.repeatMode.collectAsStateWithLifecycle()
    val state = playback
    if (state == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val siteName = remember(siteRegistry, state.siteId) {
        siteRegistry.get(state.siteId)?.descriptor?.displayName.orEmpty()
    }
    val windowHeight = rememberRavenWindowSize().heightDp
    var overlaySheet by rememberSaveable { mutableStateOf<AudioWorkSheet?>(null) }
    val route = remember(state.compositeKey) { state.toAudioWorkRoute() }
    val sheetStyle = remember {
        RavenBottomSheetStyle(
            tier = RavenMaterialTier.ULTRA_THICK,
            enableWindowBlur = true,
        )
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        detent = RavenSheetDetent.Fixed((windowHeight * AUDIO_QUICK_SHEET_HEIGHT_FRACTION).roundToInt().dp),
        style = sheetStyle,
    ) {
        AudioQuickSheetContent(
            state = state,
            siteName = siteName,
            repeatMode = repeatMode,
            sleepTimerFlow = controller.sleepTimer,
            controller = controller,
            onOpenOverlay = { overlaySheet = it },
            onOpenDetail = {
                onDismiss()
                onOpenDetail(route)
            },
            onStop = {
                controller.stop()
                onDismiss()
            },
        )
    }

    AudioQuickOverlaySheets(
        activeSheet = overlaySheet,
        state = state,
        sleepTimerFlow = controller.sleepTimer,
        controller = controller,
        onDismiss = { overlaySheet = null },
    )
}

@Composable
private fun AudioQuickSheetContent(
    state: AudioPlaybackState,
    siteName: String,
    repeatMode: AudioRepeatMode,
    sleepTimerFlow: StateFlow<AudioSleepTimerState>,
    controller: AudioPlaybackController,
    onOpenOverlay: (AudioWorkSheet) -> Unit,
    onOpenDetail: () -> Unit,
    onStop: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        AudioQuickHeaderRow(state = state, siteName = siteName, onStop = onStop)
        Spacer(modifier = Modifier.height(10.dp))
        AudioQuickProgressSection(controller = controller)
        Spacer(modifier = Modifier.height(2.dp))
        AudioQuickTransportSection(
            state = state,
            repeatMode = repeatMode,
            controller = controller,
        )
        Spacer(modifier = Modifier.height(6.dp))
        AudioQuickFooterSection(
            repeatMode = repeatMode,
            shuffleMode = state.shuffleMode,
            speed = state.speed,
            sleepTimerFlow = sleepTimerFlow,
            trackCount = state.trackLabels.size,
            controller = controller,
            onOpenOverlay = onOpenOverlay,
        )
        Spacer(modifier = Modifier.height(10.dp))
        if (state.trackLabels.size > 1) {
            AudioQuickTrackList(
                state = state,
                onSelectTrack = { index ->
                    controller.selectQuickTrack(index, isPlaying = state.isPlaying)
                },
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
        AudioQuickSheetActions(
            dlsiteCode = DlsiteWorkIds.extractProductCode(state.mediaId)
                ?: DlsiteWorkIds.extractProductCode(state.title),
            onOpenDetail = onOpenDetail,
        )
    }
}

@Composable
private fun AudioQuickProgressSection(controller: AudioPlaybackController) {
    val progressFlow = remember(controller) {
        controller.state
            .map { current ->
                if (current == null) {
                    AudioProgressSnapshot()
                } else {
                    AudioProgressSnapshot(positionMs = current.positionMs, durationMs = current.durationMs)
                }
            }
            .distinctUntilChanged()
    }
    val initialProgress = remember(controller) {
        controller.state.value?.let { current ->
            AudioProgressSnapshot(positionMs = current.positionMs, durationMs = current.durationMs)
        } ?: AudioProgressSnapshot()
    }
    val progress by progressFlow.collectAsStateWithLifecycle(initialValue = initialProgress)
    AudioProgressBar(
        active = true,
        positionMs = progress.positionMs,
        durationMs = progress.durationMs,
        onSeekTo = controller::seekTo,
    )
}

@Composable
private fun AudioQuickTransportSection(
    state: AudioPlaybackState,
    repeatMode: AudioRepeatMode,
    controller: AudioPlaybackController,
) {
    val canSeekBackFlow = remember(controller) {
        controller.state
            .map { current -> (current?.durationMs ?: 0L) > 0L || (current?.positionMs ?: 0L) > 0L }
            .distinctUntilChanged()
    }
    val initialCanSeekBack = remember(controller) {
        controller.state.value?.let { it.durationMs > 0L || it.positionMs > 0L } ?: false
    }
    val canSeekBack by canSeekBackFlow.collectAsStateWithLifecycle(initialValue = initialCanSeekBack)
    AudioTransportRow(
        active = true,
        isPlaying = state.isPlaying,
        isBuffering = state.isBuffering,
        isEnded = state.isEnded,
        hasStreams = true,
        capabilities = AudioTransportCapabilities(
            canSeekBack = canSeekBack,
            canSeekForward = state.durationMs > 0L,
            multiTrack = state.trackLabels.size > 1,
            canPrev = state.trackLabels.size > 1 &&
                (state.currentTrackIndex > 0 || repeatMode == AudioRepeatMode.REPEAT_ALL),
            canNext = state.trackLabels.size > 1,
        ),
        seekStepMs = controller.seekStepMs,
        onPrimaryPlayPause = controller::togglePlayPause,
        onSeekBy = controller::seekBy,
        onPrev = { controller.seekToTrack((state.currentTrackIndex - 1).coerceAtLeast(0)) },
        onNext = {
            controller.seekToTrack((state.currentTrackIndex + 1).coerceAtMost(state.trackLabels.lastIndex))
        },
    )
}

@Composable
private fun AudioQuickFooterSection(
    repeatMode: AudioRepeatMode,
    shuffleMode: Boolean,
    speed: Float,
    sleepTimerFlow: StateFlow<AudioSleepTimerState>,
    trackCount: Int,
    controller: AudioPlaybackController,
    onOpenOverlay: (AudioWorkSheet) -> Unit,
) {
    val sleepTimer by sleepTimerFlow.collectAsStateWithLifecycle()
    AudioPanelFooterRow(
        repeatMode = repeatMode,
        shuffleMode = shuffleMode,
        speed = speed,
        sleepTimer = sleepTimer,
        trackCount = trackCount,
        onCycleRepeatMode = { controller.cycleRepeatMode() },
        onToggleShuffle = { controller.toggleShuffleMode() },
        onOpenSpeedSheet = { onOpenOverlay(AudioWorkSheet.Speed) },
        onOpenSleepTimerSheet = { onOpenOverlay(AudioWorkSheet.SleepTimer) },
        onOpenPlaylist = { onOpenOverlay(AudioWorkSheet.Playlist) },
    )
}

internal fun quickSheetSubtitle(siteName: String): String = when {
    siteName.isNotBlank() -> "$siteName · 后台播放中"
    else -> "后台播放中"
}

internal fun AudioPlaybackState.toAudioWorkRoute(): RavenRoute.AudioWork = RavenRoute.AudioWork(
    siteId = siteId.value,
    mediaId = mediaId,
    url = workUrl,
    title = title,
    coverUrl = coverUrl,
    queueToken = queueToken,
)

/**
 * Selects an absolute [index] and, when paused, starts playback.
 *
 * [AudioPlaybackController.resume] restarts an ended queue at its first track, so resume must run
 * before the seek; otherwise a track chosen at end-of-list would be overridden back to track 0.
 */
internal fun AudioPlaybackController.selectQuickTrack(index: Int, isPlaying: Boolean) {
    if (!isPlaying) resume()
    seekToTrack(index)
}

/** 快速控制面板上叠层打开的倍速 / 睡眠定时 / 播放列表 Sheet。 */
@Composable
private fun AudioQuickOverlaySheets(
    activeSheet: AudioWorkSheet?,
    state: AudioPlaybackState,
    sleepTimerFlow: StateFlow<AudioSleepTimerState>,
    controller: AudioPlaybackController,
    onDismiss: () -> Unit,
) {
    when (activeSheet) {
        AudioWorkSheet.Speed -> AudioSpeedSheet(
            currentSpeed = state.speed,
            seekStepSeconds = (controller.seekStepMs / 1_000L).toInt(),
            onDismiss = onDismiss,
            onSelectSpeed = controller::setSpeed,
            onSelectSeekStep = controller::setSeekStepSeconds,
        )
        AudioWorkSheet.SleepTimer -> {
            val sleepTimer by sleepTimerFlow.collectAsStateWithLifecycle()
            AudioSleepTimerSheet(
                sleepTimer = sleepTimer,
                onDismiss = onDismiss,
                onSetMinutes = { minutes -> controller.setSleepTimerMinutes(minutes) },
                onSetAfterCurrentTrack = { controller.setSleepAfterCurrentTrack() },
                onCancelTimer = { controller.cancelSleepTimer() },
            )
        }
        AudioWorkSheet.Playlist -> AudioQuickPlaylistSheet(
            state = state,
            onDismiss = onDismiss,
            onSelectTrack = { index ->
                controller.selectQuickTrack(index, isPlaying = state.isPlaying)
            },
        )
        else -> Unit
    }
}

/** 快速控制面板头部：来源状态条 + 停止按钮 + 封面 + 标题 + 当前轨状态。 */
@Composable
private fun AudioQuickHeaderRow(
    state: AudioPlaybackState,
    siteName: String,
    onStop: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        AudioQuickSourceStrip(siteName = siteName, isPlaying = state.isPlaying, onStop = onStop)
        Spacer(modifier = Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenImage(
                url = state.coverUrl,
                siteId = state.siteId,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RavenShapes.ControlShape)
                    .border(0.5.dp, colors.hairline, RavenShapes.ControlShape),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = state.title.ifBlank { "音声作品" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = state.quickStatusLine(),
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = if (state.isPlaying) colors.crimsonText else colors.inkSecondary,
                    maxLines = 2,
                )
            }
        }
    }
}

@Composable
private fun AudioQuickSourceStrip(
    siteName: String,
    isPlaying: Boolean,
    onStop: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (isPlaying) colors.crimson else colors.inkTertiary),
            )
            Text(
                text = quickSheetSubtitle(siteName),
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        RavenIconButton(onClick = onStop, contentDescription = "停止音声播放") {
            Icon(
                imageVector = RavenIcons.Outlined.StopCircle,
                contentDescription = null,
                tint = colors.inkSecondary,
            )
        }
    }
}

private fun AudioPlaybackState.quickStatusLine(): String {
    val trackCount = trackLabels.size
    val statusPrefix = when {
        isBuffering -> "缓冲中 · "
        errorMessage != null -> "播放出错 · "
        else -> ""
    }
    val trackPart = if (trackCount > 1) "第 ${currentTrackIndex + 1}/$trackCount 轨 · " else ""
    return "$statusPrefix$trackPart$currentTrackLabel"
}

@Composable
private fun AudioQuickSheetActions(
    dlsiteCode: String?,
    onOpenDetail: () -> Unit,
) {
    var dlsiteSheetShown by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenPrimaryButton(
            text = "完整详情",
            onClick = onOpenDetail,
            variant = RavenPrimaryButtonVariant.Cta,
            leadingIcon = RavenIcons.Outlined.Info,
            modifier = Modifier.weight(1f),
        )
        if (dlsiteCode != null) {
            RavenSecondaryButton(
                text = "DLsite",
                onClick = { dlsiteSheetShown = true },
                variant = RavenSecondaryButtonVariant.Surface2,
                leadingIcon = RavenIcons.Outlined.Public,
            )
        }
    }
    if (dlsiteSheetShown && dlsiteCode != null) {
        DlsiteDetailSheet(productCode = dlsiteCode, onDismiss = { dlsiteSheetShown = false })
    }
}
