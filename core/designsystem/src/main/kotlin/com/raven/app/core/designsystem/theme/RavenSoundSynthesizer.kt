package com.raven.app.core.designsystem.theme

import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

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
