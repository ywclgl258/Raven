package com.raven.app.core.designsystem.theme

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

/**
 * Calibrated micro-feedback semantics pairing tactile haptics with optional, subtle procedural
 * UI sound effects (`USAGE_ASSISTANCE_SONIFICATION`).
 */
enum class RavenFeedbackEffect(
    val hapticType: HapticFeedbackType,
    val volume: Float,
    internal val fileName: String,
    internal val durationMs: Int,
    internal val startHz: Float,
    internal val endHz: Float,
    internal val harmonicHz: Float = 0f,
    internal val harmonicMix: Float = 0f,
    internal val decayExponent: Float = 7.5f,
    internal val isDoublePulse: Boolean = false,
) {
    TAP(
        hapticType = HapticFeedbackType.ContextClick,
        volume = 0.22f,
        fileName = "sfx_tap.wav",
        durationMs = 18,
        startHz = 920f,
        endHz = 520f,
        decayExponent = 8.5f,
    ),
    TOGGLE_ON(
        hapticType = HapticFeedbackType.ToggleOn,
        volume = 0.25f,
        fileName = "sfx_toggle_on.wav",
        durationMs = 24,
        startHz = 660f,
        endHz = 980f,
        harmonicHz = 1320f,
        harmonicMix = 0.22f,
        decayExponent = 6.5f,
    ),
    TOGGLE_OFF(
        hapticType = HapticFeedbackType.ToggleOff,
        volume = 0.22f,
        fileName = "sfx_toggle_off.wav",
        durationMs = 22,
        startHz = 760f,
        endHz = 460f,
        decayExponent = 7.0f,
    ),
    TAB_SWITCH(
        hapticType = HapticFeedbackType.SegmentTick,
        volume = 0.18f,
        fileName = "sfx_tab.wav",
        durationMs = 16,
        startHz = 580f,
        endHz = 440f,
        decayExponent = 9.0f,
    ),
    LONG_PRESS(
        hapticType = HapticFeedbackType.LongPress,
        volume = 0.20f,
        fileName = "sfx_long_press.wav",
        durationMs = 36,
        startHz = 420f,
        endHz = 300f,
        decayExponent = 7.0f,
    ),
    FAVORITE(
        hapticType = HapticFeedbackType.Confirm,
        volume = 0.26f,
        fileName = "sfx_favorite.wav",
        durationMs = 62,
        startHz = 784f,
        endHz = 1175f,
        harmonicHz = 1568f,
        harmonicMix = 0.28f,
        decayExponent = 5.2f,
        isDoublePulse = true,
    ),
    SHEET_OPEN(
        hapticType = HapticFeedbackType.ContextClick,
        volume = 0.20f,
        fileName = "sfx_sheet.wav",
        durationMs = 28,
        startHz = 320f,
        endHz = 480f,
        decayExponent = 6.2f,
    ),
    ERROR(
        hapticType = HapticFeedbackType.Reject,
        volume = 0.24f,
        fileName = "sfx_error.wav",
        durationMs = 48,
        startHz = 240f,
        endHz = 170f,
        decayExponent = 5.5f,
        isDoublePulse = true,
    ),
}

/**
 * Hardware haptic primitives corresponding 1:1 to [VibrationEffect.Composition] `PRIMITIVE_*` IDs.
 * Pure-Kotlin constants allow deterministic JVM unit testing without Android framework stubs.
 */
enum class RavenHapticPrimitive(
    val androidPrimitiveId: Int,
    val minSdk: Int,
) {
    CLICK(androidPrimitiveId = 1, minSdk = 30),
    THUD(androidPrimitiveId = 2, minSdk = 31),
    SPIN(androidPrimitiveId = 3, minSdk = 31),
    QUICK_RISE(androidPrimitiveId = 4, minSdk = 30),
    SLOW_RISE(androidPrimitiveId = 5, minSdk = 30),
    QUICK_FALL(androidPrimitiveId = 6, minSdk = 30),
    TICK(androidPrimitiveId = 7, minSdk = 30),
    LOW_TICK(androidPrimitiveId = 8, minSdk = 31),
}

/**
 * Single segment inside a multi-primitive [VibrationEffect.Composition] envelope.
 */
@Immutable
data class RavenHapticStep(
    val primitive: RavenHapticPrimitive,
    val scale: Float,
    val delayMs: Int = 0,
)

/**
 * Two-tier haptic composition recipe:
 * - [primary]: full API 31+ palette (`THUD`, `LOW_TICK`, `CLICK`, `TICK`, `QUICK_RISE`).
 * - [api30Fallback]: API 30-safe fallback (and fallback for LRAs that omit API 31 primitives).
 */
@Immutable
data class RavenHapticCompositionSpec(
    val primary: List<RavenHapticStep>,
    val api30Fallback: List<RavenHapticStep> = primary,
)

/**
 * Unified UI feedback dispatcher combining immediate haptic vibration with optional
 * low-latency short UI sound effects.
 */
@Stable
interface RavenFeedbackController {
    fun perform(effect: RavenFeedbackEffect, hapticOnly: Boolean = false)
}

/** Safe no-op controller for previews and pure-JVM unit tests. */
object NoOpRavenFeedbackController : RavenFeedbackController {
    override fun perform(effect: RavenFeedbackEffect, hapticOnly: Boolean) = Unit
}

/** CompositionLocal providing unified tactile + short UI sound effect feedback across Raven. */
val LocalRavenFeedback = staticCompositionLocalOf<RavenFeedbackController> { NoOpRavenFeedbackController }

internal class ComposedEffectEntry(val effect: VibrationEffect?)

internal fun resolveVibrator(context: Context): Vibrator? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }
}.getOrNull()
