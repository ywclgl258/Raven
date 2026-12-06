package com.raven.app.core.designsystem.theme

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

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

/**
 * Pure Kotlin 16-bit mono PCM + RIFF/WAVE synthesizer for zero-dependency, low-footprint UI sounds.
 * Smooth cosine attack and exponential+cosine release guarantee zero speaker click/pop artifacts.
 */
object RavenSoundSynthesizer {
    const val SAMPLE_RATE_HZ: Int = 24_000
    private const val PEAK_AMPLITUDE: Double = 0.72 * Short.MAX_VALUE

    fun synthesizePcm16(effect: RavenFeedbackEffect): ShortArray {
        val sampleCount = ((SAMPLE_RATE_HZ * effect.durationMs) / 1_000).coerceAtLeast(32)
        val out = ShortArray(sampleCount)
        val attackSamples = ((SAMPLE_RATE_HZ * 1.5) / 1_000.0).coerceAtLeast(4.0)
        var phase = 0.0
        var harmonicPhase = 0.0

        for (i in 0 until sampleCount) {
            val t = i.toDouble() / (sampleCount - 1).coerceAtLeast(1)
            val freq = effect.startHz + (effect.endHz - effect.startHz) * t
            phase += 2.0 * PI * freq / SAMPLE_RATE_HZ

            var signal = sin(phase)
            if (effect.harmonicHz > 0f && effect.harmonicMix > 0f) {
                val harmonicFreq = effect.harmonicHz * (1.0 + 0.15 * t)
                harmonicPhase += 2.0 * PI * harmonicFreq / SAMPLE_RATE_HZ
                signal += effect.harmonicMix * sin(harmonicPhase)
            }

            // Cosine fade-in over first ~1.5ms to prevent DC step click
            val attackEnv = if (i < attackSamples) {
                0.5 * (1.0 - cos(PI * i / attackSamples))
            } else {
                1.0
            }
            // Exponential decay multiplied by gentle raised-cosine tail so final samples settle to ~0
            val expDecay = exp(-effect.decayExponent * t)
            val tailWindow = 0.5 * (1.0 + cos(PI * t))
            val pulseMod = if (effect.isDoublePulse) {
                // Subtle two-pulse bell / thud articulation
                val split = 0.45
                if (t < split) {
                    val u = t / split
                    0.5 * (1.0 + cos(PI * u)) * 0.78 + 0.22
                } else {
                    val u = (t - split) / (1.0 - split)
                    sin(PI * u.coerceIn(0.0, 1.0)) * 0.85 + 0.15
                }
            } else {
                1.0
            }

            val normalizedHarmonicScale = 1.0 / (1.0 + effect.harmonicMix.toDouble().coerceAtLeast(0.0))
            val sampleVal = signal * normalizedHarmonicScale * attackEnv * expDecay * tailWindow * pulseMod * PEAK_AMPLITUDE
            out[i] = sampleVal.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    fun synthesizeWav(effect: RavenFeedbackEffect): ByteArray {
        val pcm = synthesizePcm16(effect)
        val dataBytes = pcm.size * 2
        val totalChunkSize = 36 + dataBytes
        val out = ByteArrayOutputStream(44 + dataBytes)

        // RIFF header
        out.writeAscii("RIFF")
        out.writeIntLE(totalChunkSize)
        out.writeAscii("WAVE")

        // fmt subchunk (PCM = 1, Mono = 1, 24kHz, 16-bit)
        out.writeAscii("fmt ")
        out.writeIntLE(16)
        out.writeShortLE(1)
        out.writeShortLE(1)
        out.writeIntLE(SAMPLE_RATE_HZ)
        out.writeIntLE(SAMPLE_RATE_HZ * 2)
        out.writeShortLE(2)
        out.writeShortLE(16)

        // data subchunk
        out.writeAscii("data")
        out.writeIntLE(dataBytes)
        for (sample in pcm) {
            out.writeShortLE(sample.toInt())
        }
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.writeAscii(text: String) {
        for (ch in text) {
            write(ch.code and 0xFF)
        }
    }

    private fun ByteArrayOutputStream.writeShortLE(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeIntLE(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
        write((value ushr 16) and 0xFF)
        write((value ushr 24) and 0xFF)
    }
}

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

/**
 * Android [SoundPool] + API 30+ [VibrationEffect.Composition] implementation of
 * [RavenFeedbackController].
 *
 * - On Android 11+ (API 30+) devices with hardware primitive support (`areAllPrimitivesSupported`),
 *   dispatches calibrated multi-segment [VibrationEffect.Composition] envelopes via `USAGE_TOUCH`.
 * - Gracefully degrades to Compose [HapticFeedback.performHapticFeedback] on API < 30, devices
 *   without hardware primitive support, or environments without `VIBRATE` permission.
 * - Synthesizes micro-WAV assets lazily onto `cacheDir/raven_sfx_v1` off the main thread, respects
 *   user preference + system ringer mode (`RINGER_MODE_NORMAL`), and safely releases native handles.
 */
class AndroidRavenFeedbackController(
    context: Context,
    private val hapticProvider: () -> HapticFeedback,
    private val soundEnabledProvider: () -> Boolean,
    private val hapticEnabledProvider: () -> Boolean = { true },
) : RavenFeedbackController {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val vibrator: Vibrator? = resolveVibrator(appContext)
    private val hasVibratePermission: Boolean = runCatching {
        appContext.checkSelfPermission(Manifest.permission.VIBRATE) == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)
    private val released = AtomicBoolean(false)
    private val poolLock = Any()
    private val soundIds = ConcurrentHashMap<RavenFeedbackEffect, Int>()
    private val loadedIds = ConcurrentHashMap.newKeySet<Int>()
    private val composedEffects = ConcurrentHashMap<RavenFeedbackEffect, ComposedEffectEntry>()

    @Volatile
    private var cachedCanPlaySound: Boolean = false

    @Volatile
    private var lastAudioCheckElapsedMs: Long = Long.MIN_VALUE

    @Volatile
    private var cachedSystemHapticsEnabled: Boolean = true

    @Volatile
    private var lastHapticSettingCheckElapsedMs: Long = Long.MIN_VALUE

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "raven-ui-sfx").apply { isDaemon = true }
    }

    private val soundPool: SoundPool? = runCatching {
        SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
            .apply {
                setOnLoadCompleteListener { _, sampleId, status ->
                    if (status == 0 && !released.get()) {
                        loadedIds.add(sampleId)
                    }
                }
            }
    }.getOrNull()

    init {
        if (soundPool != null) {
            runCatching {
                executor.execute { preloadAllSounds() }
            }
        }
    }

    private fun preloadAllSounds() {
        val pool = soundPool ?: return
        if (released.get()) return
        val dir = File(appContext.cacheDir, SFX_CACHE_DIR)
        if (!dir.exists() && !dir.mkdirs()) return

        for (effect in RavenFeedbackEffect.entries) {
            if (released.get()) return
            runCatching {
                val wavBytes = RavenSoundSynthesizer.synthesizeWav(effect)
                val targetFile = File(dir, effect.fileName)
                if (!targetFile.isFile || targetFile.length() != wavBytes.size.toLong()) {
                    targetFile.writeBytes(wavBytes)
                }
                synchronized(poolLock) {
                    if (!released.get()) {
                        val id = pool.load(targetFile.absolutePath, 1)
                        if (id > 0) {
                            soundIds[effect] = id
                        }
                    }
                }
            }
        }
    }

    override fun perform(effect: RavenFeedbackEffect, hapticOnly: Boolean) {
        if (hapticEnabledProvider() && !performComposedHaptic(effect)) {
            runCatching { hapticProvider().performHapticFeedback(effect.hapticType) }
        }
        if (released.get() || hapticOnly || !soundEnabledProvider() || !canPlaySound()) return

        val pool = soundPool ?: return
        val soundId = soundIds[effect] ?: return
        if (soundId !in loadedIds) return

        runCatching {
            synchronized(poolLock) {
                if (!released.get()) {
                    pool.play(soundId, effect.volume, effect.volume, 1, 0, 1.0f)
                }
            }
        }
    }

    private fun performComposedHaptic(effect: RavenFeedbackEffect): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !hasVibratePermission) return false
        val deviceVibrator = vibrator ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && !isSystemTouchHapticEnabled()) {
            return false
        }
        val entry = composedEffects.computeIfAbsent(effect) { requested ->
            ComposedEffectEntry(buildComposedEffectApi30(deviceVibrator, requested))
        }
        val vibrationEffect = entry.effect ?: return false
        return runCatching {
            vibrateComposedApi30(deviceVibrator, vibrationEffect)
            true
        }.getOrDefault(false)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    @SuppressLint("WrongConstant")
    private fun buildComposedEffectApi30(
        deviceVibrator: Vibrator,
        effect: RavenFeedbackEffect,
    ): VibrationEffect? = runCatching {
        if (!deviceVibrator.hasVibrator()) return null
        val steps = RavenHapticComposer.selectSupportedSteps(
            effect = effect,
            sdkInt = Build.VERSION.SDK_INT,
            areAllPrimitivesSupported = { ids -> deviceVibrator.areAllPrimitivesSupported(*ids) },
        ) ?: return null
        val composition = VibrationEffect.startComposition()
        for (step in steps) {
            composition.addPrimitive(step.primitive.androidPrimitiveId, step.scale, step.delayMs)
        }
        composition.compose()
    }.getOrNull()

    @RequiresApi(Build.VERSION_CODES.R)
    @SuppressLint("MissingPermission")
    private fun vibrateComposedApi30(deviceVibrator: Vibrator, vibrationEffect: VibrationEffect) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
            deviceVibrator.vibrate(vibrationEffect, attrs)
        } else {
            @Suppress("DEPRECATION")
            val audioAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            @Suppress("DEPRECATION")
            deviceVibrator.vibrate(vibrationEffect, audioAttrs)
        }
    }

    private fun isSystemTouchHapticEnabled(): Boolean {
        val nowMs = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        if (lastHapticSettingCheckElapsedMs != Long.MIN_VALUE &&
            nowMs - lastHapticSettingCheckElapsedMs in 0L until AUDIO_CHECK_TTL_MS
        ) {
            return cachedSystemHapticsEnabled
        }
        val enabled = runCatching {
            @Suppress("DEPRECATION")
            Settings.System.getInt(
                appContext.contentResolver,
                Settings.System.HAPTIC_FEEDBACK_ENABLED,
                1,
            ) != 0
        }.getOrDefault(true)
        cachedSystemHapticsEnabled = enabled
        lastHapticSettingCheckElapsedMs = nowMs
        return enabled
    }

    private fun canPlaySound(): Boolean {
        val manager = audioManager ?: return false
        val nowMs = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        if (lastAudioCheckElapsedMs != Long.MIN_VALUE &&
            nowMs - lastAudioCheckElapsedMs in 0L until AUDIO_CHECK_TTL_MS
        ) {
            return cachedCanPlaySound
        }
        val allowed = runCatching {
            if (manager.ringerMode != AudioManager.RINGER_MODE_NORMAL) {
                false
            } else {
                manager.getStreamVolume(AudioManager.STREAM_SYSTEM) > 0 ||
                    manager.getStreamVolume(AudioManager.STREAM_MUSIC) > 0
            }
        }.getOrDefault(false)
        cachedCanPlaySound = allowed
        lastAudioCheckElapsedMs = nowMs
        return allowed
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        loadedIds.clear()
        soundIds.clear()
        composedEffects.clear()
        synchronized(poolLock) {
            runCatching { soundPool?.release() }
        }
        runCatching { executor.shutdownNow() }
    }

    private class ComposedEffectEntry(val effect: VibrationEffect?)

    private companion object {
        const val SFX_CACHE_DIR: String = "raven_sfx_v1"
        const val AUDIO_CHECK_TTL_MS: Long = 1_500L

        fun resolveVibrator(context: Context): Vibrator? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }.getOrNull()
    }
}

/** CompositionLocal providing unified tactile + short UI sound effect feedback across Raven. */
val LocalRavenFeedback = staticCompositionLocalOf<RavenFeedbackController> { NoOpRavenFeedbackController }
