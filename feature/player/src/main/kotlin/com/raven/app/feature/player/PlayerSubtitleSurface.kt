@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.feature.player

import android.graphics.Color as AndroidColor
import android.util.TypedValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.playback.PlayerExternalSubtitle
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun PlayerSubtitleView(appearance: PlayerSubtitleAppearance, modifier: Modifier, cues: List<Cue>) {
    AndroidView(
        factory = { context ->
            object : android.widget.FrameLayout(context) {
                val subtitles = SubtitleView(context).apply {
                    setUserDefaultStyle()
                    setBottomPaddingFraction(0f)
                }
                var appearance = PlayerSubtitleAppearance()
                    set(value) {
                        if (field == value) return
                        field = value
                        applyAppearance(height)
                    }

                init {
                    addView(subtitles, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                }

                override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                    super.onSizeChanged(w, h, oldw, oldh)
                    applyAppearance(h)
                }

                private fun applyAppearance(height: Int) {
                    if (height <= 0) return
                    val fontScale = resources.configuration.fontScale
                    val sizePx = height * SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * appearance.sizePercent / 100f * fontScale
                    val clampedAlpha = appearance.strokeAlpha.coerceIn(0f, 1f)
                    val bgAlphaInt = (clampedAlpha * 185f).roundToInt().coerceIn(0, 255)
                    val edgeAlphaInt = ((0.45f + clampedAlpha * 0.55f).coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
                    subtitles.setStyle(
                        CaptionStyleCompat(
                            AndroidColor.WHITE,
                            AndroidColor.argb(bgAlphaInt, 9, 9, 11),
                            AndroidColor.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                            AndroidColor.argb(edgeAlphaInt, 0, 0, 0),
                            null,
                        ),
                    )
                    subtitles.setApplyEmbeddedFontSizes(appearance.sizePercent == 100)
                    subtitles.setFixedTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx)
                    setPadding(0, 0, 0, (height * appearance.bottomPercent / 100f).roundToInt())
                }
            }
        },
        update = { view ->
            view.appearance = appearance
            view.subtitles.setCues(cues)
        },
        onRelease = { view ->
            view.subtitles.setCues(null)
        },
        modifier = modifier,
    )
}

internal data class PlayerSubtitleAppearance(
    val sizePercent: Int = 100,
    val bottomPercent: Int = 8,
    val strokeAlpha: Float = AppSettings.DEFAULT_SUBTITLE_STROKE_ALPHA,
)

/** Draws captions separately from video zoom and mirroring. Timed wakeups only run for a visible subtitle track. */
@Composable
internal fun PlayerSubtitleSurface(
    player: Player?,
    externalSubtitle: PlayerExternalSubtitle?,
    offsetMs: Int,
    appearance: PlayerSubtitleAppearance,
    modifier: Modifier = Modifier,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var cues by remember(player) { mutableStateOf<List<Cue>>(emptyList()) }
    LaunchedEffect(lifecycle, player, externalSubtitle, offsetMs) {
        if (player == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val updates = Channel<Unit>(Channel.CONFLATED)
            val listener = object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    updates.trySend(Unit)
                }
            }
            player.addListener(listener)
            try {
                while (isActive) {
                    val position = player.currentPosition
                    val hasActiveTimeline = player.playbackState != Player.STATE_IDLE &&
                        player.playbackState != Player.STATE_ENDED
                    cues = when {
                        !hasActiveTimeline -> emptyList()
                        externalSubtitle != null -> externalSubtitle.cuesAt(position, offsetMs)
                        else -> player.currentCues.cues.orEmpty()
                    }
                    val timeToChange = if (player.isPlaying && externalSubtitle != null) {
                        externalSubtitle.timeToNextCueChangeMs(position, offsetMs)
                    } else {
                        null
                    }
                    if (timeToChange == null) {
                        updates.receive()
                    } else {
                        val wallTime = ceil(timeToChange / player.playbackParameters.speed.toDouble()).toLong()
                        withTimeoutOrNull(wallTime.coerceAtLeast(16L)) { updates.receive() }
                    }
                }
            } finally {
                player.removeListener(listener)
                updates.close()
            }
        }
    }

    PlayerSubtitleView(appearance, modifier, cues)
}
