package com.raven.app.core.designsystem.theme

import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Reusable Apple-style tactile haptic modifier that triggers only on confirmed press release
 * (never during a cancelled scroll drag) without consuming downstream pointer events.
 */
fun Modifier.ravenPressHaptic(
    interactionSource: InteractionSource? = null,
    hapticType: HapticFeedbackType = HapticFeedbackType.ContextClick,
    enabled: Boolean = true,
): Modifier = this then RavenPressHapticElement(
    interactionSource = interactionSource,
    hapticType = hapticType,
    enabled = enabled,
)

private data class RavenPressHapticElement(
    val interactionSource: InteractionSource?,
    val hapticType: HapticFeedbackType,
    val enabled: Boolean,
) : ModifierNodeElement<RavenPressHapticNode>() {
    override fun create(): RavenPressHapticNode = RavenPressHapticNode(
        interactionSource = interactionSource,
        hapticType = hapticType,
        enabled = enabled,
    )

    override fun update(node: RavenPressHapticNode) {
        node.updateParams(
            newSource = interactionSource,
            newHapticType = hapticType,
            newEnabled = enabled,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "ravenPressHaptic"
        properties["hapticType"] = hapticType
        properties["enabled"] = enabled
    }
}

private class RavenPressHapticNode(
    private var interactionSource: InteractionSource?,
    private var hapticType: HapticFeedbackType,
    private var enabled: Boolean,
) : Modifier.Node(),
    PointerInputModifierNode,
    CompositionLocalConsumerModifierNode {

    private var interactionJob: Job? = null
    private var trackedPointerId: PointerId? = null
    private var downPosition: Offset = Offset.Zero

    override val shouldAutoInvalidate: Boolean get() = false

    override fun onAttach() {
        startCollecting()
    }

    override fun onDetach() {
        interactionJob?.cancel()
        trackedPointerId = null
    }

    fun updateParams(
        newSource: InteractionSource?,
        newHapticType: HapticFeedbackType,
        newEnabled: Boolean,
    ) {
        val changed = interactionSource !== newSource || enabled != newEnabled
        interactionSource = newSource
        hapticType = newHapticType
        enabled = newEnabled
        if (changed) {
            trackedPointerId = null
            startCollecting()
        }
    }

    private fun startCollecting() {
        interactionJob?.cancel()
        val source = interactionSource ?: return
        if (!enabled || !isAttached) return
        interactionJob = coroutineScope.launch {
            source.interactions.collect { interaction ->
                if (interaction is PressInteraction.Release && enabled && currentValueOf(LocalHapticEnabled)) {
                    currentValueOf(LocalHapticFeedback).performHapticFeedback(hapticType)
                }
            }
        }
    }

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize,
    ) {
        if (interactionSource != null || !enabled || pass != PointerEventPass.Final) return
        val touchSlop = currentValueOf(LocalViewConfiguration).touchSlop
        val tracked = trackedPointerId
        if (tracked == null) {
            val down = pointerEvent.changes.firstOrNull { it.changedToDownIgnoreConsumed() }
            if (down != null) {
                trackedPointerId = down.id
                downPosition = down.position
            }
            return
        }
        val match = pointerEvent.changes.firstOrNull { it.id == tracked }
        if (match == null || (match.position - downPosition).getDistance() > touchSlop) {
            trackedPointerId = null
            return
        }
        if (match.changedToUpIgnoreConsumed()) {
            trackedPointerId = null
            if (currentValueOf(LocalHapticEnabled)) {
                currentValueOf(LocalHapticFeedback).performHapticFeedback(hapticType)
            }
        }
    }

    override fun onCancelPointerInput() {
        trackedPointerId = null
    }
}
