package com.raven.app.core.designsystem.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSimple
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class RavenInteractiveLightNode(
    private var interactionSource: InteractionSource,
    private var shape: Shape,
    private var enabled: Boolean,
    private var glowColor: Color,
    private var highlightAlpha: Float,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private val glowIntensity = Animatable(0f)
    private val activePresses = mutableSetOf<PressInteraction.Press>()
    private var isHovered = false
    private var isFocused = false
    private var pressOrigin: Offset = Offset.Unspecified
    private var interactionJob: Job? = null
    private var animJob: Job? = null

    private var cachedSize: Size = Size.Unspecified
    private var cachedDirection: LayoutDirection? = null
    private var cachedDensity: Float = -1f
    private var cachedShape: Shape? = null
    private var cachedOutline: Outline? = null
    private var cachedClipPath: Path? = null
    private var cachedGlow: Brush? = null
    private var cachedGlowOrigin = Offset.Unspecified
    private var cachedGlowRadius = 0f
    private var cachedGlowColor = Color.Unspecified

    override val shouldAutoInvalidate: Boolean get() = false

    override fun onAttach() {
        startCollecting()
    }

    override fun onDetach() {
        interactionJob?.cancel()
        animJob?.cancel()
        activePresses.clear()
        isHovered = false
        isFocused = false
    }

    fun updateParams(
        newSource: InteractionSource,
        newShape: Shape,
        newEnabled: Boolean,
        newGlowColor: Color,
        newHighlightAlpha: Float,
    ) {
        val sourceChanged = interactionSource !== newSource
        val shapeChanged = shape != newShape
        interactionSource = newSource
        shape = newShape
        enabled = newEnabled
        glowColor = newGlowColor
        highlightAlpha = newHighlightAlpha
        if (shapeChanged) {
            cachedOutline = null
            cachedClipPath = null
        }
        if (sourceChanged) {
            activePresses.clear()
            isHovered = false
            isFocused = false
            pressOrigin = Offset.Unspecified
            startCollecting()
        }
        animateIntensity()
        invalidateDraw()
    }

    private fun startCollecting() {
        interactionJob?.cancel()
        if (!isAttached) return
        val source = interactionSource
        interactionJob = coroutineScope.launch {
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        pressOrigin = interaction.pressPosition
                        activePresses.add(interaction)
                        animateIntensity()
                    }
                    is PressInteraction.Release -> {
                        activePresses.remove(interaction.press)
                        animateIntensity()
                    }
                    is PressInteraction.Cancel -> {
                        activePresses.remove(interaction.press)
                        animateIntensity()
                    }
                    is HoverInteraction.Enter -> {
                        isHovered = true
                        animateIntensity()
                    }
                    is HoverInteraction.Exit -> {
                        isHovered = false
                        animateIntensity()
                    }
                    is FocusInteraction.Focus -> {
                        isFocused = true
                        animateIntensity()
                    }
                    is FocusInteraction.Unfocus -> {
                        isFocused = false
                        animateIntensity()
                    }
                }
            }
        }
    }

    private fun animateIntensity() {
        if (!isAttached) return
        val pressed = activePresses.isNotEmpty()
        val target = when {
            !enabled -> 0f
            pressed -> 1f
            isHovered || isFocused -> 0.45f
            else -> 0f
        }
        val motionReduced = currentValueOf(LocalMotionReduced)
        animJob?.cancel()
        animJob = coroutineScope.launch {
            if (motionReduced) {
                glowIntensity.snapTo(target)
            } else {
                glowIntensity.animateTo(
                    targetValue = target,
                    animationSpec = if (pressed) {
                        RavenMotion.responsiveSpringSpec()
                    } else {
                        RavenMotion.interactiveSpringSpec()
                    },
                    initialVelocity = glowIntensity.velocity,
                )
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val intensity = glowIntensity.value
        if (intensity <= 0.005f || size.width <= 0f || size.height <= 0f) return

        if (cachedOutline == null ||
            cachedSize != size ||
            cachedDirection != layoutDirection ||
            cachedDensity != density ||
            cachedShape != shape
        ) {
            val outline = shape.createOutline(size, layoutDirection, this)
            cachedOutline = outline
            cachedClipPath = if (outline is Outline.Rectangle || (outline is Outline.Rounded && outline.roundRect.isSimple)) {
                null
            } else {
                Path().apply { addOutline(outline) }
            }
            cachedSize = size
            cachedDirection = layoutDirection
            cachedDensity = density
            cachedShape = shape
        }

        val outline = cachedOutline ?: return
        val clampedRimAlpha = highlightAlpha.coerceIn(0f, 0.25f) * intensity
        val clampedGlowAlpha = (glowColor.alpha * intensity).coerceIn(0f, 0.35f)
        val resolvedOrigin = if (pressOrigin == Offset.Unspecified) {
            Offset(size.width * 0.5f, size.height * 0.5f)
        } else {
            Offset(
                x = pressOrigin.x.coerceIn(0f, size.width),
                y = pressOrigin.y.coerceIn(0f, size.height),
            )
        }
        val radius = maxOf(size.width, size.height).coerceAtLeast(1f) * 0.9f
        if (cachedGlow == null || cachedGlowOrigin != resolvedOrigin || cachedGlowRadius != radius || cachedGlowColor != glowColor) {
            cachedGlow = Brush.radialGradient(
                colors = listOf(glowColor.copy(alpha = 1f), glowColor.copy(alpha = 0.30f), Color.Transparent),
                center = resolvedOrigin,
                radius = radius,
            )
            cachedGlowOrigin = resolvedOrigin
            cachedGlowRadius = radius
            cachedGlowColor = glowColor
        }
        val glow = cachedGlow ?: return
        when {
            outline is Outline.Rectangle -> drawRect(
                brush = glow,
                topLeft = outline.rect.topLeft,
                size = outline.rect.size,
                alpha = clampedGlowAlpha,
            )
            outline is Outline.Rounded && outline.roundRect.isSimple -> {
                val rr = outline.roundRect
                drawRoundRect(
                    brush = glow,
                    topLeft = Offset(rr.left, rr.top),
                    size = Size(rr.width, rr.height),
                    cornerRadius = rr.topLeftCornerRadius,
                    alpha = clampedGlowAlpha,
                )
            }
            else -> {
                val clipOutlinePath = cachedClipPath ?: return
                clipPath(clipOutlinePath) {
                    drawCircle(
                        brush = glow,
                        alpha = clampedGlowAlpha,
                        radius = radius,
                        center = resolvedOrigin,
                    )
                }
            }
        }
        if (clampedRimAlpha > 0f) {
            val rimBase = currentValueOf(LocalRavenColors).lightRimTop
            drawOutline(
                outline = outline,
                color = rimBase.copy(alpha = clampedRimAlpha),
                style = Stroke(width = 0.65.dp.toPx()),
            )
        }
    }
}
