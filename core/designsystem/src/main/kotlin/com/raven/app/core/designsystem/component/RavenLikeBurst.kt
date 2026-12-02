package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val LIKE_PEAK_SCALE = 1.3f
private const val LIKE_STIFFNESS = 300f
private const val LIKE_DAMPING = 10f
private const val LIKE_DOT_COUNT = 8
private val likeRecoil = spring(
    dampingRatio = LIKE_DAMPING / (2f * sqrt(LIKE_STIFFNESS)),
    stiffness = LIKE_STIFFNESS,
    visibilityThreshold = 0.002f,
)
private val likeDotDirections = List(LIKE_DOT_COUNT) { index ->
    val angle = 2 * PI * (index + 0.5) / LIKE_DOT_COUNT
    Offset(cos(angle).toFloat(), sin(angle).toFloat())
}

/** Feedback driven by the action, so restoring a saved or liked item never replays it. */
@Stable
class RavenLikeBurstState internal constructor(private val scope: CoroutineScope) {
    internal val iconScale = Animatable(1f)
    internal val spread = Animatable(1f)
    private var animation: Job? = null

    fun play() {
        animation?.cancel()
        animation = scope.launch {
            launch {
                iconScale.animateTo(LIKE_PEAK_SCALE, tween(72))
                iconScale.animateTo(1f, likeRecoil)
            }
            spread.snapTo(0f)
            spread.animateTo(1f, tween(340, easing = RavenMotion.HarmonyDecelerationEasing))
        }
    }
}

@Composable
fun rememberRavenLikeBurst(enabled: Boolean = true): RavenLikeBurstState? {
    if (!enabled || LocalMotionReduced.current) return null
    val scope = rememberCoroutineScope()
    return remember(scope) { RavenLikeBurstState(scope) }
}

/** Apply to the icon itself so its label, hit target, and surrounding layout stay fixed. */
fun Modifier.ravenLikeBurst(burst: RavenLikeBurstState?, color: Color): Modifier {
    if (burst == null) return this
    return drawWithContent {
        scale(burst.iconScale.value) { this@drawWithContent.drawContent() }
        val progress = burst.spread.value
        if (progress > 0f && progress < 1f) {
            val envelope = ravenBurstSparkEnvelope(progress)
            val distance = size.minDimension * (0.45f + 0.30f * progress)
            val dotColor = color.copy(alpha = envelope * 0.95f)
            for (direction in likeDotDirections) {
                drawCircle(
                    color = dotColor,
                    radius = (1.25.dp * envelope).toPx(),
                    center = center + direction * distance,
                )
            }
        }
    }
}
