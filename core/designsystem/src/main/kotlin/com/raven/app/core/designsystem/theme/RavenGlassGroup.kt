package com.raven.app.core.designsystem.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onLayoutRectChanged

const val RAVEN_GLASS_MAX_CONCURRENT: Int = 2

/** Coordinates adjacent glass chrome containers under one concurrency budget (max: 2 live regions). */
class RavenGlassBudget(val maxActive: Int = RAVEN_GLASS_MAX_CONCURRENT) {
    private var inUse = 0
    val active: Int get() = inUse
    val max: Int get() = maxActive

    internal fun acquire(): Boolean {
        if (inUse >= maxActive) return false
        inUse++
        return true
    }

    internal fun release() {
        inUse = (inUse - 1).coerceAtLeast(0)
    }
}

val LocalRavenGlassBudget = staticCompositionLocalOf<RavenGlassBudget?> { null }

/**
 * Captured root content layer sampled by floating [RavenGlassSurface] chrome to render real-time
 * frosted backdrop blur + AGSL lens refraction of whatever scrolls beneath the glass.
 *
 * Uses volatile draw-phase coordinates plus a draw-only delegation counter so recording a frame
 * never triggers recomposition or nested duplicate full-screen captures.
 */
@Stable
class RavenGlassBackdropState internal constructor(
    val layer: GraphicsLayer,
) {
    @Volatile
    private var directOrigin: Offset = Offset.Zero

    @Volatile
    private var delegatedOrigin: Offset = Offset.Zero

    @Volatile
    private var hasDelegatedHost: Boolean = false

    internal var childHostClaims by mutableIntStateOf(0)
        private set

    val originInRoot: Offset
        get() = if (hasDelegatedHost) delegatedOrigin else directOrigin

    @Volatile
    var hasRecordedContent: Boolean = false
        internal set

    internal fun updateOrigin(offset: Offset, delegated: Boolean) {
        if (delegated) {
            if (delegatedOrigin != offset) delegatedOrigin = offset
        } else {
            if (directOrigin != offset) directOrigin = offset
        }
    }

    internal fun acquireChildHost() {
        val next = childHostClaims + 1
        hasDelegatedHost = true
        childHostClaims = next
    }

    internal fun releaseChildHost() {
        val next = (childHostClaims - 1).coerceAtLeast(0)
        hasDelegatedHost = next > 0
        childHostClaims = next
    }
}

val LocalRavenGlassBackdrop = staticCompositionLocalOf<RavenGlassBackdropState?> { null }

internal val LocalRavenSharedGlassBackdrop = staticCompositionLocalOf<RavenGlassBackdropState?> { null }

@Composable
fun rememberRavenGlassBackdropState(): RavenGlassBackdropState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { RavenGlassBackdropState(layer) }
}

/** Records this subtree into [state] so floating Liquid Glass bars can sample and refract it. */
fun Modifier.ravenGlassBackdropSource(
    state: RavenGlassBackdropState,
    enabled: Boolean = true,
    skipWhenDelegated: Boolean = false,
    delegatedChild: Boolean = false,
): Modifier {
    if (!enabled) return this
    return this
        .onLayoutRectChanged(throttleMillis = 16, debounceMillis = 0) { rect ->
            val p = rect.positionInRoot
            state.updateOrigin(Offset(p.x.toFloat(), p.y.toFloat()), delegated = delegatedChild)
        }
        .drawWithContent {
            if (skipWhenDelegated && state.childHostClaims > 0) {
                drawContent()
            } else {
                state.layer.record { this@drawWithContent.drawContent() }
                state.hasRecordedContent = true
                drawLayer(state.layer)
            }
        }
}

@Composable
fun RavenGlassGroup(
    modifier: Modifier = Modifier,
    maxActive: Int = RAVEN_GLASS_MAX_CONCURRENT,
    content: @Composable () -> Unit,
) {
    val budget = remember(maxActive) { RavenGlassBudget(maxActive) }
    CompositionLocalProvider(LocalRavenGlassBudget provides budget) {
        if (modifier === Modifier) content() else Box(modifier = modifier) { content() }
    }
}

/**
 * Records [content] into a dedicated [RavenGlassBackdropState] (reusing an ancestor scaffold's
 * shared backdrop when available so full-screen content is recorded only once) and exposes it
 * exclusively to sibling floating [overlay] chrome with zero self-layer recursion.
 */
@Composable
fun RavenGlassBackdropHost(
    modifier: Modifier = Modifier,
    enabled: Boolean = false,
    silkCanvas: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
    overlay: @Composable BoxScope.() -> Unit,
) {
    val reduceTransparency = LocalReduceTransparency.current
    val sharedBackdrop = LocalRavenSharedGlassBackdrop.current
    val active = enabled && !reduceTransparency
    val delegatedBackdrop = sharedBackdrop?.takeIf { active }
    val backdrop = delegatedBackdrop ?: rememberRavenGlassBackdropState()
    DisposableEffect(delegatedBackdrop) {
        if (delegatedBackdrop != null) {
            delegatedBackdrop.acquireChildHost()
            onDispose { delegatedBackdrop.releaseChildHost() }
        } else {
            onDispose {}
        }
    }
    val silkProvided = silkCanvas || LocalRavenSilkCanvasProvided.current
    Box(modifier = modifier) {
        CompositionLocalProvider(LocalRavenSilkCanvasProvided provides silkProvided) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .ravenGlassBackdropSource(backdrop, active, delegatedChild = delegatedBackdrop != null)
                    .then(if (silkCanvas) Modifier.ravenSilkAmbientCanvas(forceForBackdropLayer = true) else Modifier),
                content = content,
            )
        }
        CompositionLocalProvider(LocalRavenGlassBackdrop provides if (active) backdrop else null) {
            overlay()
        }
    }
}

fun RavenGlassBudget?.canRenderLiveGlass(): Boolean = this == null || active < max

/** Acquires one live-glass slot; surfaces without a group always render live glass. */
fun RavenGlassBudget?.acquireLiveGlass(): Boolean = this?.acquire() ?: true

/** Releases a previously acquired live-glass slot. */
fun RavenGlassBudget?.releaseLiveGlass() {
    this?.release()
}
