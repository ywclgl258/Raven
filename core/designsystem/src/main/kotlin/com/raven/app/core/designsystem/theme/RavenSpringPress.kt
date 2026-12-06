package com.raven.app.core.designsystem.theme

import androidx.compose.animation.core.Animatable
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
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Resolves the v3.1 tactile press scale for a control of visual size [sizeDp]:
 * - `<= 20.dp` (e.g. 20dp Checkbox): `null` (press scaling disabled)
 * - `>= 47.dp`: standard [RavenMotion.SPRING_PRESSED_SCALE] (`0.960f`)
 * - `(20.dp, 47.dp)`: `(1f - 1.5f / sizeDp)` clamped into `0.90f..SPRING_PRESSED_SCALE`
 */
fun ravenPressScaleFor(sizeDp: Dp): Float? {
    if (!sizeDp.value.isFinite() || sizeDp <= 20.dp) return null
    if (sizeDp >= 47.dp) return RavenMotion.SPRING_PRESSED_SCALE
    return (1f - 1.5f / sizeDp.value).coerceIn(0.90f, RavenMotion.SPRING_PRESSED_SCALE)
}

/** Spring-driven press scale. Reduced motion keeps the control at its resting size. */
fun Modifier.ravenSpringPress(
    interactionSource: InteractionSource? = null,
    pressedScale: Float = RavenMotion.SPRING_PRESSED_SCALE,
    enabled: Boolean = true,
): Modifier = this.then(
    RavenSpringPressElement(interactionSource, pressedScale.coerceIn(0.90f, 1f), enabled),
)

private data class RavenSpringPressElement(
    val interactionSource: InteractionSource?,
    val pressedScale: Float,
    val enabled: Boolean,
) : ModifierNodeElement<RavenSpringPressNode>() {
    override fun create() = RavenSpringPressNode(interactionSource, pressedScale, enabled)

    override fun update(node: RavenSpringPressNode) {
        node.updateParams(interactionSource, pressedScale, enabled)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "ravenSpringPress"
        properties["pressedScale"] = pressedScale
        properties["enabled"] = enabled
    }
}

private class RavenSpringPressNode(
    private var interactionSource: InteractionSource?,
    private var pressedScale: Float,
    private var enabled: Boolean,
) : Modifier.Node(),
    LayoutModifierNode,
    PointerInputModifierNode,
    CompositionLocalConsumerModifierNode,
    ObserverModifierNode {

    private var scale = Animatable(1f)
    private var targetScale = 1f
    private var motionReduced = false
    private var pointerPressed = false
    private var interactionJob: Job? = null
    private var animationJob: Job? = null
    private val activePresses = mutableSetOf<PressInteraction.Press>()

    override fun onAttach() {
        onObservedReadsChanged()
        startCollectingInteractions()
    }

    override fun onDetach() {
        interactionJob?.cancel()
        animationJob?.cancel()
        activePresses.clear()
        pointerPressed = false
        targetScale = 1f
        scale = Animatable(1f)
    }

    override fun onObservedReadsChanged() {
        observeReads { motionReduced = currentValueOf(LocalMotionReduced) }
        // Force the in-flight spring to stop even if its target was already the resting scale.
        updateScale(force = motionReduced)
    }

    fun updateParams(source: InteractionSource?, scale: Float, canPress: Boolean) {
        val sourceChanged = interactionSource !== source
        interactionSource = source
        pressedScale = scale
        enabled = canPress
        if (sourceChanged || !canPress) {
            activePresses.clear()
            pointerPressed = false
        }
        if (sourceChanged && isAttached) startCollectingInteractions()
        updateScale()
    }

    private fun startCollectingInteractions() {
        interactionJob?.cancel()
        val source = interactionSource ?: return
        interactionJob = coroutineScope.launch {
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> if (enabled) activePresses.add(interaction)
                    is PressInteraction.Release -> activePresses.remove(interaction.press)
                    is PressInteraction.Cancel -> activePresses.remove(interaction.press)
                }
                updateScale()
            }
        }
    }

    private fun updateScale(force: Boolean = false) {
        if (!isAttached) return
        val pressed = if (interactionSource != null) activePresses.isNotEmpty() else pointerPressed
        val target = if (enabled && pressed && !motionReduced) pressedScale else 1f
        if (!force && target == targetScale) return
        targetScale = target
        val velocity = scale.velocity
        animationJob?.cancel()
        animationJob = coroutineScope.launch {
            if (motionReduced) {
                scale.snapTo(1f)
            } else {
                scale.animateTo(
                    targetValue = target,
                    initialVelocity = velocity,
                    animationSpec = if (target < 1f) RavenMotion.pressScaleSpring else RavenMotion.releaseScaleSpring,
                )
            }
        }
    }

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (interactionSource != null || !enabled || pass != PointerEventPass.Main) return
        val pressed = pointerEvent.changes.any { it.pressed }
        if (pressed != pointerPressed) {
            pointerPressed = pressed
            updateScale()
        }
    }

    override fun onCancelPointerInput() {
        pointerPressed = false
        updateScale()
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val factor = scale.value
                scaleX = factor
                scaleY = factor
            }
        }
    }
}
