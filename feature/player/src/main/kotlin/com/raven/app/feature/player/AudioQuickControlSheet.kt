@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenSheetDetent
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.media.playback.AudioRepeatMode
import com.raven.app.core.media.playback.AudioSleepTimerState
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.sitespi.SiteRegistry
import org.koin.compose.koinInject
import kotlin.math.roundToInt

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
    val playback by controller.state.collectAsStateWithLifecycle()
    val repeatMode by controller.repeatMode.collectAsStateWithLifecycle()
    val sleepTimer by controller.sleepTimer.collectAsStateWithLifecycle()
    val state = playback
    if (state == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val siteName = siteRegistry.get(state.siteId)?.descriptor?.displayName.orEmpty()
    val windowHeight = rememberRavenWindowSize().heightDp
    var overlaySheet by rememberSaveable { mutableStateOf<AudioWorkSheet?>(null) }
    val route = remember(state.compositeKey) { state.toAudioWorkRoute() }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        detent = RavenSheetDetent.Fixed((windowHeight * AUDIO_QUICK_SHEET_HEIGHT_FRACTION).roundToInt().dp),
        tier = RavenMaterialTier.ULTRA_THICK,
        enableWindowBlur = true,
    ) {
        AudioQuickSheetContent(
            state = state,
            siteName = siteName,
            repeatMode = repeatMode,
            sleepTimer = sleepTimer,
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
        sleepTimer = sleepTimer,
        controller = controller,
        onDismiss = { overlaySheet = null },
    )
}

@Composable
private fun AudioQuickSheetContent(
    state: AudioPlaybackState,
    siteName: String,
    repeatMode: AudioRepeatMode,
    sleepTimer: AudioSleepTimerState,
    controller: AudioPlaybackController,
    onOpenOverlay: (AudioWorkSheet) -> Unit,
    onOpenDetail: () -> Unit,
    onStop: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        AudioQuickHeaderRow(state = state, siteName = siteName, onStop = onStop)
        Spacer(modifier = Modifier.height(10.dp))
        AudioProgressBar(
            active = true,
            positionMs = state.positionMs,
            durationMs = state.durationMs,
            onSeekTo = controller::seekTo,
        )
        Spacer(modifier = Modifier.height(2.dp))
        AudioTransportRow(
            active = true,
            isPlaying = state.isPlaying,
            isBuffering = state.isBuffering,
            isEnded = state.isEnded,
            hasStreams = true,
            canSeekBack = state.durationMs > 0L || state.positionMs > 0L,
            canSeekForward = state.durationMs > 0L,
            multiTrack = state.trackLabels.size > 1,
            canPrev = state.trackLabels.size > 1 &&
                (state.currentTrackIndex > 0 || repeatMode == AudioRepeatMode.REPEAT_ALL),
            canNext = state.trackLabels.size > 1,
            seekStepMs = controller.seekStepMs,
            onPrimaryPlayPause = controller::togglePlayPause,
            onSeekBy = controller::seekBy,
            onPrev = { controller.seekToTrack((state.currentTrackIndex - 1).coerceAtLeast(0)) },
            onNext = {
                controller.seekToTrack((state.currentTrackIndex + 1).coerceAtMost(state.trackLabels.lastIndex))
            },
        )
        Spacer(modifier = Modifier.height(6.dp))
        AudioPanelFooterRow(
            repeatMode = repeatMode,
            shuffleMode = state.shuffleMode,
            speed = state.speed,
            sleepTimer = sleepTimer,
            trackCount = state.trackLabels.size,
            onCycleRepeatMode = { controller.cycleRepeatMode() },
            onToggleShuffle = { controller.toggleShuffleMode() },
            onOpenSpeedSheet = { onOpenOverlay(AudioWorkSheet.Speed) },
            onOpenSleepTimerSheet = { onOpenOverlay(AudioWorkSheet.SleepTimer) },
            onOpenPlaylist = { onOpenOverlay(AudioWorkSheet.Playlist) },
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
