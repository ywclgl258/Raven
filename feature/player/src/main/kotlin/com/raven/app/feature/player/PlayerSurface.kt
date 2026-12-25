package com.raven.app.feature.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.raven.app.core.media.playback.PlayerExternalSubtitle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private const val FRAME_SAMPLE_PLAYING_MS: Long = 600L
private const val FRAME_SAMPLE_IDLE_MS: Long = 1_200L

@OptIn(UnstableApi::class)
@Composable
internal fun Media3PlayerSurface(
    player: ExoPlayer?,
    keepScreenOn: Boolean,
    modifier: Modifier = Modifier,
    videoRecoveryGeneration: Long = 0L,
    resizeMode: VideoResizeMode = VideoResizeMode.FIT,
    mirrored: Boolean = false,
    externalSubtitle: PlayerExternalSubtitle?,
    subtitlesEnabled: Boolean,
    subtitleAppearance: PlayerSubtitleAppearance,
    subtitleOffsetMs: Int,
    frameSamplingEnabled: Boolean = true,
    onFrameLuminance: (Float) -> Unit = {},
    transformProvider: () -> Pair<Float, Offset> = { 1f to Offset.Zero },
) {
    val sampler = remember { PlayerFrameBrightnessSampler() }
    val latestOnFrameLuminance by rememberUpdatedState(onFrameLuminance)
    val latestPlaying by rememberUpdatedState(keepScreenOn)
    DisposableEffect(Unit) { onDispose { sampler.release() } }
    LaunchedEffect(player, frameSamplingEnabled) {
        if (player == null) {
            latestOnFrameLuminance(0f)
            return@LaunchedEffect
        }
        if (!frameSamplingEnabled) return@LaunchedEffect
        while (isActive) {
            sampler.sample()?.let(latestOnFrameLuminance)
            delay(if (latestPlaying) FRAME_SAMPLE_PLAYING_MS else FRAME_SAMPLE_IDLE_MS)
        }
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val ratio = resizeMode.fixedRatio
        val surfaceModifier = if (ratio == null) {
            modifier.fillMaxSize()
        } else {
            val width = minOf(maxWidth, maxHeight * ratio)
            modifier.size(width, width / ratio)
        }
        Box(modifier = surfaceModifier) {
            Media3PlayerView(
                player = player,
                keepScreenOn = keepScreenOn,
                videoRecoveryGeneration = videoRecoveryGeneration,
                resizeMode = resizeMode,
                mirrored = mirrored,
                transformProvider = transformProvider,
                onViewReady = sampler::attach,
                modifier = Modifier.matchParentSize(),
            )
        }
        PlayerSubtitleSurface(
            player = player.takeIf { subtitlesEnabled },
            externalSubtitle = externalSubtitle,
            offsetMs = subtitleOffsetMs,
            appearance = subtitleAppearance,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun Media3PlayerView(
    player: ExoPlayer?,
    keepScreenOn: Boolean,
    videoRecoveryGeneration: Long,
    resizeMode: VideoResizeMode,
    mirrored: Boolean,
    transformProvider: () -> Pair<Float, Offset>,
    onViewReady: (PlayerView) -> Unit,
    modifier: Modifier = Modifier,
) {
    val targetResizeMode = resizeMode.toAspectRatioResizeMode()
    AndroidView(
        factory = { ctx ->
            val view = LayoutInflater.from(ctx).inflate(
                R.layout.raven_player_surface,
                FrameLayout(ctx),
                false,
            ) as PlayerView
            view.apply {
                useController = false
                this.resizeMode = targetResizeMode
                subtitleView?.visibility = View.GONE
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                // Keep PlayerView always visible (alpha = 1f) so Android HWUI guarantees
                // TextureView SurfaceTexture creation; PlayerView's native shutterView covers
                // unrendered gaps cleanly without starving surface callbacks.
                alpha = 1f
                setTag(R.id.player_recovery_generation_tag, videoRecoveryGeneration)
                this.player = player
                this.keepScreenOn = keepScreenOn
            }
            onViewReady(view)
            view
        },
        update = { view ->
            val lastRecoveryGen = view.getTag(R.id.player_recovery_generation_tag) as? Long
            if (videoRecoveryGeneration > 0L && lastRecoveryGen != videoRecoveryGeneration) {
                // Watchdog-only deterministic surface rebind when playback is running with no rendered frame.
                view.player = null
                view.player = player
                view.setTag(R.id.player_recovery_generation_tag, videoRecoveryGeneration)
            } else if (view.player !== player) {
                view.player = player
            }
            if (lastRecoveryGen == null) {
                view.setTag(R.id.player_recovery_generation_tag, videoRecoveryGeneration)
            }
            if (view.keepScreenOn != keepScreenOn) {
                view.keepScreenOn = keepScreenOn
            }
            if (view.resizeMode != targetResizeMode) {
                view.resizeMode = targetResizeMode
            }
            if (view.alpha != 1f) {
                view.alpha = 1f
            }
        },
        onRelease = { view ->
            view.player = null
            view.keepScreenOn = false
        },
        modifier = modifier
            .graphicsLayer {
                val (scale, pan) = transformProvider()
                scaleX = if (mirrored) -scale else scale
                scaleY = scale
                translationX = pan.x
                translationY = pan.y
            }
            .testTag(PlayerTestTags.PLAYER_SURFACE),
    )
}

@OptIn(UnstableApi::class)
private fun VideoResizeMode.toAspectRatioResizeMode(): Int = when (this) {
    VideoResizeMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
    VideoResizeMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    VideoResizeMode.FILL, VideoResizeMode.RATIO_16_9, VideoResizeMode.RATIO_4_3 ->
        AspectRatioFrameLayout.RESIZE_MODE_FILL
}
