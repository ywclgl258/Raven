package com.raven.app.core.designsystem.theme

/**
 * Pure-Kotlin hardware haptic choreography table and capability selector for API 30+
 * [VibrationEffect.Composition].
 */
object RavenHapticComposer {
    const val MIN_COMPOSITION_SDK: Int = 30
    const val MIN_SCALE: Float = 0.05f
    const val MAX_SCALE: Float = 1.0f

    fun isCompositionApiAvailable(sdkInt: Int): Boolean = sdkInt >= MIN_COMPOSITION_SDK

    fun specFor(effect: RavenFeedbackEffect): RavenHapticCompositionSpec = when (effect) {
        RavenFeedbackEffect.TAP -> RavenHapticCompositionSpec(
            primary = listOf(
                RavenHapticStep(RavenHapticPrimitive.CLICK, scale = 0.55f),
            ),
        )
        RavenFeedbackEffect.TOGGLE_ON -> RavenHapticCompositionSpec(
            primary = listOf(
                RavenHapticStep(RavenHapticPrimitive.LOW_TICK, scale = 0.45f),
                RavenHapticStep(RavenHapticPrimitive.CLICK, scale = 0.76f, delayMs = 18),
            ),
            api30Fallback = listOf(
                RavenHapticStep(RavenHapticPrimitive.TICK, scale = 0.45f),
                RavenHapticStep(RavenHapticPrimitive.CLICK, scale = 0.76f, delayMs = 18),
            ),
        )
        RavenFeedbackEffect.TOGGLE_OFF -> RavenHapticCompositionSpec(
            primary = listOf(
                RavenHapticStep(RavenHapticPrimitive.TICK, scale = 0.50f),
                RavenHapticStep(RavenHapticPrimitive.LOW_TICK, scale = 0.38f, delayMs = 16),
            ),
            api30Fallback = listOf(
                RavenHapticStep(RavenHapticPrimitive.TICK, scale = 0.50f),
                RavenHapticStep(RavenHapticPrimitive.QUICK_FALL, scale = 0.36f, delayMs = 14),
            ),
        )
        RavenFeedbackEffect.TAB_SWITCH -> RavenHapticCompositionSpec(
            primary = listOf(
                RavenHapticStep(RavenHapticPrimitive.TICK, scale = 0.42f),
            ),
        )
        RavenFeedbackEffect.LONG_PRESS -> RavenHapticCompositionSpec(
            primary = listOf(
                RavenHapticStep(RavenHapticPrimitive.LOW_TICK, scale = 0.58f),
                RavenHapticStep(RavenHapticPrimitive.THUD, scale = 0.50f, delayMs = 20),
            ),
            api30Fallback = listOf(
                RavenHapticStep(RavenHapticPrimitive.SLOW_RISE, scale = 0.52f),
                RavenHapticStep(RavenHapticPrimitive.TICK, scale = 0.48f, delayMs = 18),
            ),
        )
        RavenFeedbackEffect.FAVORITE -> RavenHapticCompositionSpec(
            primary = listOf(
                RavenHapticStep(RavenHapticPrimitive.TICK, scale = 0.48f),
                RavenHapticStep(RavenHapticPrimitive.QUICK_RISE, scale = 0.62f, delayMs = 22),
                RavenHapticStep(RavenHapticPrimitive.CLICK, scale = 0.88f, delayMs = 24),
            ),
        )
        RavenFeedbackEffect.SHEET_OPEN -> RavenHapticCompositionSpec(
            primary = listOf(
                RavenHapticStep(RavenHapticPrimitive.LOW_TICK, scale = 0.52f),
                RavenHapticStep(RavenHapticPrimitive.THUD, scale = 0.44f, delayMs = 18),
            ),
            api30Fallback = listOf(
                RavenHapticStep(RavenHapticPrimitive.SLOW_RISE, scale = 0.45f),
                RavenHapticStep(RavenHapticPrimitive.TICK, scale = 0.55f, delayMs = 16),
            ),
        )
        RavenFeedbackEffect.ERROR -> RavenHapticCompositionSpec(
            primary = listOf(
                RavenHapticStep(RavenHapticPrimitive.THUD, scale = 0.82f),
                RavenHapticStep(RavenHapticPrimitive.THUD, scale = 0.92f, delayMs = 52),
            ),
            api30Fallback = listOf(
                RavenHapticStep(RavenHapticPrimitive.CLICK, scale = 0.85f),
                RavenHapticStep(RavenHapticPrimitive.QUICK_FALL, scale = 0.80f, delayMs = 48),
            ),
        )
    }

    /** Returns distinct Android primitive IDs required to render [steps]. */
    fun requiredPrimitiveIds(steps: List<RavenHapticStep>): IntArray =
        steps.map { it.primitive.androidPrimitiveId }.distinct().toIntArray()

    /**
     * Resolves the best hardware-supported primitive sequence for [effect] on [sdkInt], or returns
     * `null` when the device is below API 30 or lacks hardware support for both primary and
     * fallback recipes (signaling graceful fallback to [HapticFeedback.performHapticFeedback]).
     */
    fun selectSupportedSteps(
        effect: RavenFeedbackEffect,
        sdkInt: Int,
        areAllPrimitivesSupported: (IntArray) -> Boolean,
    ): List<RavenHapticStep>? {
        if (!isCompositionApiAvailable(sdkInt)) return null
        val spec = specFor(effect)
        if (isRecipeSupported(spec.primary, sdkInt, areAllPrimitivesSupported)) {
            return sanitizeSteps(spec.primary)
        }
        if (spec.api30Fallback != spec.primary &&
            isRecipeSupported(spec.api30Fallback, sdkInt, areAllPrimitivesSupported)
        ) {
            return sanitizeSteps(spec.api30Fallback)
        }
        return null
    }

    private fun isRecipeSupported(
        steps: List<RavenHapticStep>,
        sdkInt: Int,
        areAllPrimitivesSupported: (IntArray) -> Boolean,
    ): Boolean {
        if (steps.isEmpty()) return false
        if (steps.any { it.primitive.minSdk > sdkInt }) return false
        return areAllPrimitivesSupported(requiredPrimitiveIds(steps))
    }

    private fun sanitizeSteps(steps: List<RavenHapticStep>): List<RavenHapticStep> =
        steps.map { step ->
            val clampedScale = if (step.scale.isFinite()) {
                step.scale.coerceIn(MIN_SCALE, MAX_SCALE)
            } else {
                MIN_SCALE
            }
            step.copy(scale = clampedScale, delayMs = step.delayMs.coerceAtLeast(0))
        }
}
