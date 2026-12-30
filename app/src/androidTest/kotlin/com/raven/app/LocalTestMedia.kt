package com.raven.app

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun writePlaybackWav(file: File, durationMs: Long, sampleRate: Int, quietTone: Boolean) {
    val bytesPerSample = 2
    val dataBytes = Math.toIntExact(durationMs * sampleRate * bytesPerSample / 1_000L)
    val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    header.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(36 + dataBytes)
    header.put("WAVEfmt ".toByteArray(Charsets.US_ASCII)).putInt(16)
    header.putShort(1).putShort(1) // PCM, mono
    header.putInt(sampleRate).putInt(sampleRate * bytesPerSample)
    header.putShort(bytesPerSample.toShort()).putShort(16)
    header.put("data".toByteArray(Charsets.US_ASCII)).putInt(dataBytes)
    RandomAccessFile(file, "rw").use { output ->
        output.write(header.array())
        output.setLength(44L + dataBytes)
        if (quietTone) {
            // Xiaomi's AudioTrack pauses and restarts the route after 60 seconds of zero PCM.
            // Repeat a phase-continuous 220 Hz signal at around −48 dBFS peak.
            val tone = ByteBuffer.allocate(sampleRate * bytesPerSample).order(ByteOrder.LITTLE_ENDIAN)
            repeat(sampleRate) { sample ->
                val phase = 2 * PI * 220 * sample / sampleRate
                tone.putShort((128 * sin(phase)).roundToInt().toShort())
            }
            val pattern = tone.array()
            var remaining = dataBytes
            while (remaining > 0) {
                val count = minOf(remaining, pattern.size)
                output.write(pattern, 0, count)
                remaining -= count
            }
        }
    }
}

internal fun deviceShell(command: String) {
    deviceShellOutput(command)
}

internal fun deviceShellOutput(command: String): String {
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    return ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText() }
}

internal fun <T> onMain(block: () -> T): T {
    var result: Result<T>? = null
    InstrumentationRegistry.getInstrumentation().runOnMainSync { result = runCatching(block) }
    return checkNotNull(result).getOrThrow()
}

internal fun await(message: String, timeoutMs: Long, condition: () -> Boolean) {
    val deadline = SystemClock.elapsedRealtime() + timeoutMs
    while (!condition()) {
        if (SystemClock.elapsedRealtime() >= deadline) throw AssertionError(message)
        SystemClock.sleep(100L)
    }
}
