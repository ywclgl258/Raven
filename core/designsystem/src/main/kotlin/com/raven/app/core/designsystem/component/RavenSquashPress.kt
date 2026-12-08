package com.raven.app.core.designsystem.component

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
import androidx.compose.ui.unit.Constraints
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal const val SQUASH_PRESS_SX: Float = 1.04f
internal const val SQUASH_PRESS_SY: Float = 1f / SQUASH_PRESS_SX

internal fun resolveSquashPressTargetSx(isPressed: Boolean, motionReduced: Boolean): Float =
    if (isPressed && !motionReduced) SQUASH_PRESS_SX else 1f

/**
 * Volume-preserving organic squash-and-stretch press feedback (`sx = 1.04f`, `sy = 1 / sx` on
 * press, gently damped spring rebound on release) via [ModifierNodeElement], respecting [LocalMotionReduced].
 */
fun Modifier.ravenSquashPress(
    interactionSource: InteractionSource? = null,
    enabled: Boolean = true,
): Modifier = this then RavenSquashPressElement(
    interactionSource = interactionSource,
    enabled = enabled,
)

private data class RavenSquashPressElement(
    val interactionSource: InteractionSource?,
    val enabled: Boolean,
) : ModifierNodeElement<RavenSquashPressNode>() {
    override fun create(): RavenSquashPressNode = RavenSquashPressNode(
        interactionSource = interactionSource,
        enabled = enabled,
    )

    override fun update(node: RavenSquashPressNode) {
        node.updateParams(
            newSource = interactionSource,
            newEnabled = enabled,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "ravenSquashPress"
        properties["enabled"] = enabled
    }
}

private class RavenSquashPressNode(
    private var interactionSource: InteractionSource?,
    private var enabled: Boolean,
) : Modifier.Node(),
    LayoutModifierNode,
    PointerInputModifierNode,
    CompositionLocalConsumerModifierNode {

    private val sxAnim = Animatable(1f)
    private var pointerPressed = false
    private var interactionJob: Job? = null
    private var animJob: Job? = null
    private val activePresses = mutableListOf<PressInteraction.Press>()

    override fun onAttach() {
        startCollectingInteractions()
    }

    override fun onDetach() {
        interactionJob?.cancel()
        animJob?.cancel()
        activePresses.clear()
        pointerPressed = false
    }

    fun updateParams(
        newSource: InteractionSource?,
        newEnabled: Boolean,
    ) {
        val sourceChanged = interactionSource !== newSource
        interactionSource = newSource
        enabled = newEnabled
        if (sourceChanged) {
            activePresses.clear()
            pointerPressed = false
            startCollectingInteractions()
        }
        if (!newEnabled) {
            pointerPressed = false
        }
        animateSquash()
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
                        animateSquash()
                    }
                    is PressInteraction.Release -> {
                        activePresses.remove(interaction.press)
                        animateSquash()
                    }
                    is PressInteraction.Cancel -> {
                        activePresses.remove(interaction.press)
                        animateSquash()
                    }
                }
            }
        }
    }

    private fun animateSquash() {
        if (!isAttached) return
        val isPressed = enabled && if (interactionSource != null) {
            activePresses.isNotEmpty()
        } else {
            pointerPressed
        }
        val motionReduced = currentValueOf(LocalMotionReduced)
        val targetSx = resolveSquashPressTargetSx(isPressed = isPressed, motionReduced = motionReduced)
        val previousVelocity = sxAnim.velocity

        animJob?.cancel()
        animJob = coroutineScope.launch {
            if (motionReduced) {
                sxAnim.snapTo(1f)
            } else {
                val spec = if (isPressed) RavenMotion.pressScaleSpring else spring(
                    dampingRatio = 0.72f,
                    stiffness = 460f,
                    visibilityThreshold = 0.0004f,
                )
                sxAnim.animateTo(targetSx, spec, initialVelocity = previousVelocity)
            }
        }
    }

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: androidx.compose.ui.unit.IntSize,
    ) {
        if (interactionSource != null || !enabled || pass != PointerEventPass.Main) return
        val nextPressed = pointerEvent.changes.any { it.pressed }
        if (nextPressed != pointerPressed) {
            pointerPressed = nextPressed
            animateSquash()
        }
    }

    override fun onCancelPointerInput() {
        if (pointerPressed) {
            pointerPressed = false
            animateSquash()
        }
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val stretch = if (currentValueOf(LocalMotionReduced)) 1f else sxAnim.value
                scaleX = stretch
                scaleY = 1f / stretch
            }
        }
    }
}
