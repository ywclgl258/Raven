package com.raven.app.core.designsystem.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Tactile spring press scale (`1.0f -> 0.968f`) matching Apple HIG physical responsiveness
 * with crisp critically damped recovery (`DampingRatioNoBouncy`, `StiffnessMedium`, zero wobble).
 *
 * Implemented via [ModifierNodeElement] (`RavenSpringPressNode`) with zero per-composition
 * allocations.
 */
fun Modifier.ravenSpringPress(
    interactionSource: InteractionSource? = null,
    pressedScale: Float = RavenMotion.SPRING_PRESSED_SCALE,
    enabled: Boolean = true,
): Modifier = this.then(
    RavenSpringPressElement(
        interactionSource = interactionSource,
        pressedScale = pressedScale.coerceIn(0.90f, 1.0f),
        enabled = enabled,
    ),
)

private data class RavenSpringPressElement(
    val interactionSource: InteractionSource?,
    val pressedScale: Float,
    val enabled: Boolean,
) : ModifierNodeElement<RavenSpringPressNode>() {
    override fun create(): RavenSpringPressNode =
        RavenSpringPressNode(interactionSource, pressedScale, enabled)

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
    CompositionLocalConsumerModifierNode {

    private val scaleAnim = Animatable(1f)
    private var pointerPressed = false
    private var interactionJob: Job? = null
    private var animationJob: Job? = null
    private val activePresses = mutableListOf<PressInteraction.Press>()

    override fun onAttach() {
        startCollectingInteractions()
    }

    override fun onDetach() {
        interactionJob?.cancel()
        animationJob?.cancel()
        activePresses.clear()
        pointerPressed = false
    }

    fun updateParams(
        newSource: InteractionSource?,
        newScale: Float,
        newEnabled: Boolean,
    ) {
        val sourceChanged = interactionSource !== newSource
        interactionSource = newSource
        pressedScale = newScale
        enabled = newEnabled
        if (sourceChanged) {
            activePresses.clear()
            pointerPressed = false
            startCollectingInteractions()
        }
        if (!newEnabled) {
            pointerPressed = false
        }
        animateScale()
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
                        animateScale()
                    }
                    is PressInteraction.Release -> {
                        activePresses.remove(interaction.press)
                        animateScale()
                    }
                    is PressInteraction.Cancel -> {
                        activePresses.remove(interaction.press)
                        animateScale()
                    }
                }
            }
        }
    }

    private fun animateScale() {
        if (!isAttached) return
        val isPressed = enabled && if (interactionSource != null) {
            activePresses.isNotEmpty()
        } else {
            pointerPressed
        }
        val target = if (isPressed) pressedScale else 1f
        val reducedMotion = currentValueOf(LocalMotionReduced)
        val previousVelocity = scaleAnim.velocity
        animationJob?.cancel()
        animationJob = coroutineScope.launch {
            if (reducedMotion) {
                scaleAnim.snapTo(target)
            } else {
                scaleAnim.animateTo(
                    targetValue = target,
                    initialVelocity = previousVelocity,
                    animationSpec = if (isPressed) RavenMotion.pressScaleSpring else RavenMotion.releaseScaleSpring,
                )
            }
        }
    }

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize,
    ) {
        if (interactionSource != null || !enabled || pass != PointerEventPass.Main) return
        val nextPressed = pointerEvent.changes.any { it.pressed }
        if (nextPressed != pointerPressed) {
            pointerPressed = nextPressed
            animateScale()
        }
    }

    override fun onCancelPointerInput() {
        if (pointerPressed) {
            pointerPressed = false
            animateScale()
        }
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val s = scaleAnim.value
                scaleX = s
                scaleY = s
            }
        }
    }
}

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

private class RavenInteractiveLightNode(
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
                )
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val intensity = glowIntensity.value
        if (intensity <= 0.005f || size.width <= 0f || size.height <= 0f) return

        if (cachedOutline == null ||
            cachedClipPath == null ||
            cachedSize != size ||
            cachedDirection != layoutDirection ||
            cachedDensity != density ||
            cachedShape != shape
        ) {
            val outline = shape.createOutline(size, layoutDirection, this)
            val path = Path().apply { addOutline(outline) }
            cachedOutline = outline
            cachedClipPath = path
            cachedSize = size
            cachedDirection = layoutDirection
            cachedDensity = density
            cachedShape = shape
        }

        val outline = cachedOutline ?: return
        val clipOutlinePath = cachedClipPath ?: return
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
        clipPath(clipOutlinePath) {
            drawCircle(
                brush = glow,
                alpha = clampedGlowAlpha,
                radius = radius,
                center = resolvedOrigin,
            )
        }
        if (clampedRimAlpha > 0f) {
            drawOutline(
                outline = outline,
                color = Color.White.copy(alpha = clampedRimAlpha),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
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
                if (interaction is PressInteraction.Release && enabled) {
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
            currentValueOf(LocalHapticFeedback).performHapticFeedback(hapticType)
        }
    }

    override fun onCancelPointerInput() {
        trackedPointerId = null
    }
}

internal data class SpringTiltAngles(
    val rotationX: Float,
    val rotationY: Float,
)

/**
 * Computes physical 3D press-tilt angles (in degrees) for a pointer inside `(width x height)`:
 * pressing the right edge sinks the right side (`+rotationY`), pressing the top edge sinks the top
 * (`+rotationX`), and pressing dead center stays flat.
 */
internal fun computeSpringTiltAngles(
    pointerX: Float,
    pointerY: Float,
    width: Float,
    height: Float,
    maxDegrees: Float,
): SpringTiltAngles {
    if (!pointerX.isFinite() || !pointerY.isFinite() ||
        !width.isFinite() || !height.isFinite() || !maxDegrees.isFinite() ||
        width <= 0f || height <= 0f || maxDegrees <= 0f
    ) {
        return SpringTiltAngles(0f, 0f)
    }
    val nx = ((pointerX / width) * 2f - 1f).coerceIn(-1f, 1f)
    val ny = ((pointerY / height) * 2f - 1f).coerceIn(-1f, 1f)
    return SpringTiltAngles(
        rotationX = -ny * maxDegrees,
        rotationY = nx * maxDegrees,
    )
}

private const val DEFAULT_SPRING_TILT_DEGREES: Float = 3.0f
private const val MAX_SPRING_TILT_DEGREES: Float = 8.0f
private const val TILT_CAMERA_DISTANCE_FACTOR: Float = 12f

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
                        if (enabled && maxTiltDegrees > 0f) {
                            val angles = computeSpringTiltAngles(
                                pointerX = interaction.pressPosition.x,
                                pointerY = interaction.pressPosition.y,
                                width = lastWidth,
                                height = lastHeight,
                                maxDegrees = maxTiltDegrees,
                            )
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

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize,
    ) {
        if (interactionSource != null || !enabled || maxTiltDegrees <= 0f || pass != PointerEventPass.Main) return
        val pressedChange = pointerEvent.changes.firstOrNull { it.pressed }
        if (pressedChange != null) {
            pointerActive = true
            val angles = computeSpringTiltAngles(
                pointerX = pressedChange.position.x,
                pointerY = pressedChange.position.y,
                width = bounds.width.toFloat(),
                height = bounds.height.toFloat(),
                maxDegrees = maxTiltDegrees,
            )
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
