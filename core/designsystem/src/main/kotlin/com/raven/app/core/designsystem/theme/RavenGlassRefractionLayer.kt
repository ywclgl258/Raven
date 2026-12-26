package com.raven.app.core.designsystem.theme

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.RAVEN_AGSL_MIN_SDK
import com.raven.app.core.designsystem.motion.RAVEN_GLASS_TOUCH_HIGHLIGHT_MAX_ALPHA
import com.raven.app.core.designsystem.motion.RAVEN_LIVE_BACKDROP_MAX_BLUR
import com.raven.app.core.designsystem.motion.RavenBackdropBlurCache
import com.raven.app.core.designsystem.motion.RavenGlassRefractionShader
import com.raven.app.core.designsystem.motion.applyRavenGlassRefractionEffect
import com.raven.app.core.designsystem.motion.createRavenGlassRefractionShader
import com.raven.app.core.designsystem.motion.resolveGlassRefractionUniforms
import com.raven.app.core.designsystem.motion.shouldUseLiveGlassRefraction

/**
 * Live AGSL refraction state for one glass surface: the compiled API 33+ shader, API 31–32 blur
 * cache, pointer observer, draw-phase touch readers, and LTPO frame-rate activity flag.
 */
internal class RavenGlassRefractionState(
    val shader: RavenGlassRefractionShader?,
    val blurCache: RavenBackdropBlurCache,
    val touchObserver: Modifier,
    val touchPosition: () -> Offset,
    val touchStrength: () -> Float,
    val isAnimating: () -> Boolean,
    val allowNativeBlur: Boolean,
)

@Composable
internal fun rememberRavenGlassRefractionState(
    liveGlass: Boolean,
    frosted: Boolean,
    reduceTransparency: Boolean,
    motionReduced: Boolean,
): RavenGlassRefractionState {
    val shader = remember(liveGlass, frosted, reduceTransparency) {
        if (frosted && shouldUseLiveGlassRefraction(reduceTransparency = reduceTransparency, liveGlass = liveGlass)) {
            createRavenGlassRefractionShader(reduceTransparency = reduceTransparency)
        } else {
            null
        }
    }
    val blurCache = remember { RavenBackdropBlurCache() }
    var touchPosition by remember { mutableStateOf(Offset.Zero) }
    var touchPressed by remember { mutableStateOf(false) }
    val touchStrength = remember { Animatable(0f) }
    LaunchedEffect(touchPressed, motionReduced) {
        val target = if (touchPressed) RAVEN_GLASS_TOUCH_HIGHLIGHT_MAX_ALPHA else 0f
        if (motionReduced) {
            touchStrength.snapTo(target)
        } else {
            touchStrength.animateTo(target, tween(RavenDuration.Micro, easing = RavenMotion.FluidEaseOut))
        }
    }
    val observer = remember(shader) {
        if (shader != null) {
            Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    touchPosition = down.position
                    touchPressed = true
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        touchPosition = change.position
                    }
                    touchPressed = false
                }
            }
        } else {
            Modifier
        }
    }
    val allowNativeBlur = liveGlass && frosted && RavenMotion.supportsNativeBlur(reduceTransparency = reduceTransparency)
    return remember(shader, blurCache, observer, allowNativeBlur) {
        RavenGlassRefractionState(
            shader = shader,
            blurCache = blurCache,
            touchObserver = observer,
            touchPosition = { touchPosition },
            touchStrength = { touchStrength.value },
            isAnimating = { touchPressed },
            allowNativeBlur = allowNativeBlur,
        )
    }
}

/**
 * Attaches the live AGSL refraction + chained backdrop blur [android.graphics.RenderEffect]
 * (API 33+) or cached native backdrop blur (API 31–32) to the glass backdrop layer so foreground
 * content stays razor-sharp while underlying pixels blur and refract around the rim.
 */
internal fun Modifier.ravenGlassRefractionLayer(
    state: RavenGlassRefractionState,
    cornerRadius: Dp,
    highlightColor: Color,
    blurRadius: Dp = 0.dp,
    shape: Shape = RectangleShape,
): Modifier {
    val shader = state.shader
    val cappedBlur = blurRadius.coerceAtMost(RAVEN_LIVE_BACKDROP_MAX_BLUR)
    if (shader == null && (!state.allowNativeBlur || cappedBlur <= 0.dp)) return this.clip(shape)
    return graphicsLayer {
        this.clip = true
        this.shape = shape
        val blurPx = if (state.allowNativeBlur) cappedBlur.toPx() else 0f
        if (shader != null && Build.VERSION.SDK_INT >= RAVEN_AGSL_MIN_SDK) {
            shader.updateUniforms(
                resolveGlassRefractionUniforms(
                    width = size.width,
                    height = size.height,
                    cornerRadiusPx = cornerRadius.toPx(),
                    touch = state.touchPosition(),
                    touchStrength = state.touchStrength(),
                    highlightColor = highlightColor,
                    blurRadiusPx = blurPx,
                ),
            )
            applyRavenGlassRefractionEffect(this, shader)
        } else if (state.allowNativeBlur && blurPx > 0.5f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            renderEffect = state.blurCache.resolve(blurPx)
        }
    }
}

/**
 * Draws a restrained HarmonyOS Immersive Light inner specular horizon without milky additive
 * washes so Dark Obsidian (`#16151A` / `#23232B`) floating chrome retains deep contrast.
 */
internal fun Modifier.liquidGlassSpecularSheen(
    frosted: Boolean,
    darkTheme: Boolean,
    @Suppress("UNUSED_PARAMETER") cornerRadius: Dp = 24.dp,
): Modifier {
    if (!frosted) return this
    return drawWithCache {
        val innerSheen = Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (darkTheme) 0.045f else 0.18f),
            0.28f to Color.Transparent,
            0.80f to Color.Transparent,
            1f to Color.White.copy(alpha = if (darkTheme) 0.018f else 0.06f),
        )
        onDrawBehind {
            drawRect(brush = innerSheen)
        }
    }
}

/**
 * Unified tactile press modifier for floating glass chrome, delegating to [ravenSpringPress]
 * so all chrome and content controls share one coherent, zero-recomposition inward spring response.
 */
@Composable
fun Modifier.ravenLiquidGlassPress(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    @Suppress("UNUSED_PARAMETER") swellScale: Float = RavenMotion.SPRING_PRESSED_SCALE,
): Modifier = this.ravenSpringPress(
    interactionSource = interactionSource,
    pressedScale = RavenMotion.SPRING_PRESSED_SCALE,
    enabled = enabled,
)
