package com.raven.app

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal fun writeSilentWav(file: File, durationMs: Long, sampleRate: Int = 16_000) {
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
    }
}

internal fun deviceShell(command: String) {
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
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
