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
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.ui.hapticfeedback.HapticFeedback
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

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
    private val soundInitScheduled = AtomicBoolean(false)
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

    @Volatile
    private var soundPool: SoundPool? = null

    private fun ensureSoundPoolInitialized() {
        if (released.get() || !soundEnabledProvider()) return
        if (!soundInitScheduled.compareAndSet(false, true)) return
        runCatching {
            executor.execute { initAndPreloadSoundPool() }
        }.onFailure {
            soundInitScheduled.set(false)
        }
    }

    private fun initAndPreloadSoundPool() {
        if (released.get()) return
        val created = runCatching {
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
        }.getOrNull() ?: return
        val activePool = synchronized(poolLock) {
            if (released.get()) {
                runCatching { created.release() }
                return
            }
            soundPool = created
            created
        }
        preloadAllSounds(activePool)
    }

    private fun preloadAllSounds(pool: SoundPool) {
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
        if (released.get() || hapticOnly || !soundEnabledProvider()) return
        ensureSoundPoolInitialized()
        if (!canPlaySound()) return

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
            soundPool = null
        }
        runCatching { executor.shutdownNow() }
    }

    private companion object {
        const val SFX_CACHE_DIR: String = "raven_sfx_v1"
        const val AUDIO_CHECK_TTL_MS: Long = 1_500L
    }
}
