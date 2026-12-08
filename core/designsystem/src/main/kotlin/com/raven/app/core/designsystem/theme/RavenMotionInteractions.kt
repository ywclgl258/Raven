package com.raven.app.core.designsystem.theme

import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo

/**
 * HarmonyOS Design pointer-origin interactive light effect + top specular rim highlight.
 * Zero-recomposition `ModifierNodeElement` implementation backed by `DrawModifierNode` +
 * cached outline/path so 120Hz presses never allocate Paths or trigger composition work.
 */
fun Modifier.ravenInteractiveLight(
    interactionSource: InteractionSource,
    shape: Shape = RavenShapes.CardShape,
    enabled: Boolean = true,
    glowColor: Color = RavenColors.InteractiveGlow,
    highlightAlpha: Float = 0.08f,
): Modifier = this then RavenInteractiveLightElement(
    interactionSource = interactionSource,
    shape = shape,
    enabled = enabled,
    glowColor = glowColor,
    highlightAlpha = highlightAlpha,
)

private data class RavenInteractiveLightElement(
    val interactionSource: InteractionSource,
    val shape: Shape,
    val enabled: Boolean,
    val glowColor: Color,
    val highlightAlpha: Float,
) : ModifierNodeElement<RavenInteractiveLightNode>() {
    override fun create(): RavenInteractiveLightNode = RavenInteractiveLightNode(
        interactionSource = interactionSource,
        shape = shape,
        enabled = enabled,
        glowColor = glowColor,
        highlightAlpha = highlightAlpha,
    )

    override fun update(node: RavenInteractiveLightNode) {
        node.updateParams(
            newSource = interactionSource,
            newShape = shape,
            newEnabled = enabled,
            newGlowColor = glowColor,
            newHighlightAlpha = highlightAlpha,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "ravenInteractiveLight"
        properties["shape"] = shape
        properties["enabled"] = enabled
        properties["highlightAlpha"] = highlightAlpha
    }
}

/**
 * Subtle specular rim sheen & pointer-origin interactive light overlay when pressed,
 * respecting [LocalMotionReduced].
 */
fun Modifier.ravenPressSurfaceHighlight(
    interactionSource: InteractionSource,
    shape: Shape = RavenShapes.CardShape,
    enabled: Boolean = true,
    highlightAlpha: Float = 0.08f,
): Modifier = ravenInteractiveLight(
    interactionSource = interactionSource,
    shape = shape,
    enabled = enabled,
    glowColor = RavenColors.InteractiveGlow,
    highlightAlpha = highlightAlpha,
)
