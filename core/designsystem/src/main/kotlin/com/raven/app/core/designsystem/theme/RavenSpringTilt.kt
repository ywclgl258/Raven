package com.raven.app.core.designsystem.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val DEFAULT_SPRING_TILT_DEGREES: Float = 3.0f
private const val MAX_SPRING_TILT_DEGREES: Float = 8.0f
private const val TILT_CAMERA_DISTANCE_FACTOR: Float = 12f
private const val MIN_SPRING_TILT_SIZE_DP: Int = 48

private val TiltPressSpring = spring(
    dampingRatio = 0.86f,
    stiffness = 520f,
    visibilityThreshold = 0.01f,
)
private val TiltReleaseSpring = spring(
    dampingRatio = 0.76f,
    stiffness = 360f,
    visibilityThreshold = 0.01f,
)

/**
 * Subtle 3D touch-origin spring tilt micro-interaction primitive (orthogonal to [ravenSpringPress]:
 * modifies only `rotationX`, `rotationY`, and `cameraDistance` without touching scale).
 *
 * - Pressing near an edge tilts that edge gently away on a responsive spring; releasing rebounds
 *   to flat with preserved velocity.
 * - Implemented as a zero-recomposition [ModifierNodeElement]; snaps flat under [LocalMotionReduced].
 */
fun Modifier.ravenSpringTilt(
    interactionSource: InteractionSource? = null,
    maxTiltDegrees: Float = DEFAULT_SPRING_TILT_DEGREES,
    enabled: Boolean = true,
): Modifier = this then RavenSpringTiltElement(
    interactionSource = interactionSource,
    maxTiltDegrees = if (maxTiltDegrees.isFinite()) maxTiltDegrees.coerceIn(0f, MAX_SPRING_TILT_DEGREES) else 0f,
    enabled = enabled,
)

private data class RavenSpringTiltElement(
    val interactionSource: InteractionSource?,
    val maxTiltDegrees: Float,
    val enabled: Boolean,
) : ModifierNodeElement<RavenSpringTiltNode>() {
    override fun create(): RavenSpringTiltNode =
        RavenSpringTiltNode(interactionSource, maxTiltDegrees, enabled)

    override fun update(node: RavenSpringTiltNode) {
        node.updateParams(interactionSource, maxTiltDegrees, enabled)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "ravenSpringTilt"
        properties["maxTiltDegrees"] = maxTiltDegrees
        properties["enabled"] = enabled
    }
}

private class RavenSpringTiltNode(
    private var interactionSource: InteractionSource?,
    private var maxTiltDegrees: Float,
    private var enabled: Boolean,
) : Modifier.Node(),
    LayoutModifierNode,
    PointerInputModifierNode,
    CompositionLocalConsumerModifierNode {

    private val rotXAnim = Animatable(0f)
    private val rotYAnim = Animatable(0f)
    private var lastWidth: Float = 0f
    private var lastHeight: Float = 0f
    private var interactionJob: Job? = null
    private var animXJob: Job? = null
    private var animYJob: Job? = null
    private val activePresses = mutableListOf<PressInteraction.Press>()
    private var pointerActive = false

    override fun onAttach() {
        startCollectingInteractions()
    }

    override fun onDetach() {
        interactionJob?.cancel()
        animXJob?.cancel()
        animYJob?.cancel()
        activePresses.clear()
        pointerActive = false
    }

    fun updateParams(
        newSource: InteractionSource?,
        newMaxDegrees: Float,
        newEnabled: Boolean,
    ) {
        val sourceChanged = interactionSource !== newSource
        interactionSource = newSource
        maxTiltDegrees = newMaxDegrees
        enabled = newEnabled
        if (sourceChanged) {
            activePresses.clear()
            pointerActive = false
            startCollectingInteractions()
        }
        if (!newEnabled || newMaxDegrees <= 0f) {
            pointerActive = false
            animateTilt(0f, 0f, pressing = false)
        }
    }

    private fun startCollectingInteractions() {
        interactionJob?.cancel()
        val source = interactionSource ?: return
        if (!isAttached) return
        interactionJob = coroutineScope.launch {
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        activePresses.add(interaction)
                        if (enabled && maxTiltDegrees > 0f && isTiltSizeEligible(lastWidth, lastHeight)) {
                            val angles = computeSpringTiltAngles(interaction.pressPosition.x, interaction.pressPosition.y, lastWidth, lastHeight, maxTiltDegrees)
                            animateTilt(angles.rotationX, angles.rotationY, pressing = true)
                        }
                    }
                    is PressInteraction.Release -> {
                        activePresses.remove(interaction.press)
                        if (activePresses.isEmpty()) {
                            animateTilt(0f, 0f, pressing = false)
                        }
                    }
                    is PressInteraction.Cancel -> {
                        activePresses.remove(interaction.press)
                        if (activePresses.isEmpty()) {
                            animateTilt(0f, 0f, pressing = false)
                        }
                    }
                }
            }
        }
    }

    private fun animateTilt(targetX: Float, targetY: Float, pressing: Boolean) {
        if (!isAttached) return
        val reducedMotion = currentValueOf(LocalMotionReduced)
        val vx = rotXAnim.velocity
        val vy = rotYAnim.velocity
        val spec = if (pressing) TiltPressSpring else TiltReleaseSpring
        animXJob?.cancel()
        animYJob?.cancel()
        animXJob = coroutineScope.launch {
            if (reducedMotion) rotXAnim.snapTo(0f) else rotXAnim.animateTo(targetX, spec, initialVelocity = vx)
        }
        animYJob = coroutineScope.launch {
            if (reducedMotion) rotYAnim.snapTo(0f) else rotYAnim.animateTo(targetY, spec, initialVelocity = vy)
        }
    }

    private fun isTiltSizeEligible(widthPx: Float, heightPx: Float): Boolean {
        val minSizePx = with(currentValueOf(LocalDensity)) { MIN_SPRING_TILT_SIZE_DP.dp.toPx() }
        return minOf(widthPx, heightPx) >= minSizePx
    }

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize,
    ) {
        if (interactionSource != null || !enabled || maxTiltDegrees <= 0f || pass != PointerEventPass.Main) return
        val pressedChange = pointerEvent.changes.firstOrNull { it.pressed }
        val w = bounds.width.toFloat()
        val h = bounds.height.toFloat()
        if (pressedChange != null && isTiltSizeEligible(w, h)) {
            pointerActive = true
            val angles = computeSpringTiltAngles(pressedChange.position.x, pressedChange.position.y, w, h, maxTiltDegrees)
            animateTilt(angles.rotationX, angles.rotationY, pressing = true)
        } else if (pointerActive) {
            pointerActive = false
            animateTilt(0f, 0f, pressing = false)
        }
    }

    override fun onCancelPointerInput() {
        if (pointerActive) {
            pointerActive = false
            animateTilt(0f, 0f, pressing = false)
        }
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        lastWidth = placeable.width.toFloat()
        lastHeight = placeable.height.toFloat()
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val rx = rotXAnim.value
                val ry = rotYAnim.value
                if (rx != 0f || ry != 0f) {
                    rotationX = rx
                    rotationY = ry
                    cameraDistance = TILT_CAMERA_DISTANCE_FACTOR * density
                }
            }
        }
    }
}
