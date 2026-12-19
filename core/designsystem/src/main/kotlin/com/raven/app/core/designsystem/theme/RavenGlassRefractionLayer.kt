package com.raven.app.core.designsystem.theme

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
    val observer = if (shader != null) {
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
    val allowNativeBlur = liveGlass && frosted && RavenMotion.supportsNativeBlur(reduceTransparency = reduceTransparency)
    return remember(shader, blurCache, observer, allowNativeBlur) {
        RavenGlassRefractionState(
            shader = shader,
            blurCache = blurCache,
            touchObserver = observer,
            touchPosition = { touchPosition },
            touchStrength = { touchStrength.value },
            isAnimating = { touchStrength.isRunning },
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
): Modifier {
    val shader = state.shader
    val cappedBlur = blurRadius.coerceAtMost(RAVEN_LIVE_BACKDROP_MAX_BLUR)
    if (shader == null && (!state.allowNativeBlur || cappedBlur <= 0.dp)) return this
    return graphicsLayer {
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
 * Draws a convex Liquid Glass surface volume: subtle top inner depth shadow + `BlendMode.Plus`
 * additive 45-degree dual-opposite specular gleam + bottom inner meniscus cushion (Kyant0 style).
 */
internal fun Modifier.liquidGlassSpecularSheen(
    frosted: Boolean,
    darkTheme: Boolean,
    @Suppress("UNUSED_PARAMETER") cornerRadius: Dp = 24.dp,
): Modifier {
    if (!frosted) return this
    return drawWithCache {
        val innerDepth = Brush.verticalGradient(
            0f to Color.Black.copy(alpha = if (darkTheme) 0.11f else 0.04f),
            0.22f to Color.Transparent,
            0.78f to Color.Transparent,
            1f to Color.White.copy(alpha = if (darkTheme) 0.045f else 0.12f),
        )
        val topHorizon = Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (darkTheme) 0.10f else 0.28f),
            0.26f to Color.White.copy(alpha = if (darkTheme) 0.024f else 0.08f),
            0.58f to Color.Transparent,
        )
        val diagonalAdditiveGleam = Brush.linearGradient(
            0f to Color.White.copy(alpha = if (darkTheme) 0.085f else 0.18f),
            0.34f to Color.Transparent,
            0.74f to Color.Transparent,
            1f to Color.White.copy(alpha = if (darkTheme) 0.060f else 0.12f),
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        )
        onDrawBehind {
            drawRect(brush = innerDepth)
            drawRect(brush = topHorizon, blendMode = BlendMode.Plus)
            drawRect(brush = diagonalAdditiveGleam, blendMode = BlendMode.Plus)
        }
    }
}

/**
 * iOS 26 / Kyant0 Liquid Glass water-droplet tactile response: anisotropic jelly swell +
 * pointer-centered radial `BlendMode.Plus` crystal bloom on press (instant no-op under [LocalMotionReduced]).
 */
@Composable
fun Modifier.ravenLiquidGlassPress(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    swellScale: Float = 1.045f,
): Modifier {
    if (!enabled) return this
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val pressed by interactionSource.collectIsPressedAsState()
    var pressOffset by remember { mutableStateOf(Offset.Unspecified) }
    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { interaction ->
            if (interaction is PressInteraction.Press) pressOffset = interaction.pressPosition
        }
    }
    val progress by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = if (motionReduced) {
            snap()
        } else if (pressed) {
            spring(dampingRatio = 0.64f, stiffness = 680f, visibilityThreshold = 0.0005f)
        } else {
            spring(dampingRatio = 0.76f, stiffness = 430f, visibilityThreshold = 0.0005f)
        },
        label = "ravenLiquidGlassPress",
    )
    return this.applyLiquidGlassPressGraphics(progress, swellScale, pressOffset, motionReduced, reduceTransparency)
}

private fun Modifier.applyLiquidGlassPressGraphics(
    progress: Float,
    swellScale: Float,
    pressOffset: Offset,
    motionReduced: Boolean,
    reduceTransparency: Boolean,
): Modifier = this
    .graphicsLayer {
        if (!motionReduced) {
            val delta = (swellScale - 1f) * progress
            scaleX = 1f + delta * 1.12f
            scaleY = 1f + delta * 0.88f
        }
    }
    .drawWithContent {
        drawContent()
        if (!reduceTransparency && progress > 0.005f) {
            val center = if (pressOffset != Offset.Unspecified) pressOffset else Offset(size.width * 0.5f, size.height * 0.5f)
            val radius = maxOf(size.width, size.height).coerceAtLeast(1f) * 0.95f
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.22f * progress),
                        Color.White.copy(alpha = 0.07f * progress),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = radius,
                ),
                blendMode = BlendMode.Plus,
            )
        }
    }
