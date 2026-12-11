package com.raven.app.feature.player

import android.graphics.Bitmap
import android.graphics.Rect
import android.media.AudioManager
import android.net.Uri
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.media3.exoplayer.ExoPlayer
import com.raven.app.core.media.playback.PlayerExternalSubtitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/** 媒体面相关的实时输入（字幕流、播放器实例、画面边界）。 */
internal data class PlayerFrameMediaState(
    val externalSubtitleFlow: StateFlow<PlayerExternalSubtitle?>,
    val subtitleOffsetMsFlow: StateFlow<Int>,
    val currentPlayer: () -> ExoPlayer?,
    val seekPreviewFrameFlow: StateFlow<Bitmap?>,
    val onPickedSubtitle: (String, Uri) -> Unit,
    val isInPipMode: Boolean,
    val onVideoBoundsChanged: (Rect) -> Unit,
    val resizeMode: VideoResizeMode,
    val brightness: MutableFloatState,
    val scope: CoroutineScope,
)

/** 播放器画面的状态快照。 */
internal data class PlayerFrameSurfaceState(
    val uiState: PlayerUiState,
    val overlay: PlayerOverlayState,
    val zoom: PlayerViewportState,
    val snackbarHostState: SnackbarHostState,
    val effectiveFullscreen: Boolean,
    val isTabletopPosture: Boolean,
    val audioManager: AudioManager?,
    val navigator: PlayerNavigator,
)

/** 布局阶段派生的字幕外观、可选字幕回调与可移动媒体面。 */
internal data class PlayerFrameLayoutState(
    val uiState: PlayerUiState,
    val overlay: PlayerOverlayState,
    val zoom: PlayerViewportState,
    val snackbarHostState: SnackbarHostState,
    val effectiveFullscreen: Boolean,
    val isTabletopPosture: Boolean,
    val resizeMode: VideoResizeMode,
    val audioManager: AudioManager?,
    val brightness: MutableFloatState,
    val scope: CoroutineScope,
    val subtitleAppearance: PlayerSubtitleAppearance,
    val subtitleOffsetMs: Int,
    val pickSubtitle: () -> Unit,
    val movableMediaSurface: @Composable () -> Unit,
    val seekPreviewFrameFlow: StateFlow<Bitmap?>,
    val navigator: PlayerNavigator,
)

/** 播放器各功能域的动作集合。 */
internal data class PlayerFrameActions(
    val navigation: PlayerNavigationActions,
    val viewportActions: PlayerViewportActions,
    val gestureActions: PlayerGestureActions,
    val tabletopActions: PlayerTabletopActions,
    val modalActions: PlayerModalActions,
    val detailActions: PlayerDetailActions,
)
