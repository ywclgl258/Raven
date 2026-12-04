@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.raven.app.core.sitespi.MediaTransportHook
import java.io.ByteArrayOutputStream
import java.io.IOException

/** Applies the site hook to bounded wrapped responses and streams other responses incrementally. */
class UnwrappingMediaDataSource(
    private val upstream: DataSource,
    private val hook: MediaTransportHook,
    private val maxBufferedBytes: Int = DEFAULT_MAX_BUFFERED_BYTES,
) : DataSource {
    private var body: ByteArray = ByteArray(0)
    private var position: Int = 0
    private var buffered: Boolean = false
    private var remaining: Long = C.LENGTH_UNSET.toLong()
    private var resolvedUri: Uri? = null
    private var headers: Map<String, List<String>> = emptyMap()

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val url = dataSpec.uri.toString()
        if (!hook.requiresFullResponseUnwrap(url)) {
            val opened = upstream.open(dataSpec)
            resolvedUri = upstream.uri ?: dataSpec.uri
            headers = upstream.responseHeaders
            buffered = false
            body = ByteArray(0)
            position = 0
            remaining = opened
            return opened
        }

        val probeBytes = hook.responseProbeBytes
        require(probeBytes in 0..maxBufferedBytes) { "Invalid media response probe size" }

        // Request offset 0 with full length because Range offsets apply to unwrapped bytes.
        val fullSpec = dataSpec.buildUpon()
            .setPosition(0L)
            .setLength(C.LENGTH_UNSET.toLong())
            .build()
        val opened = upstream.open(fullSpec)
        resolvedUri = upstream.uri ?: dataSpec.uri
        headers = upstream.responseHeaders

        val prefix = readPrefix(probeBytes)
        buffered = hook.shouldBufferResponse(prefix, opened.takeIf { it >= 0L })
        body = if (buffered) drainRemaining(prefix) else prefix
        if (buffered) {
            val unwrapped = hook.unwrapMediaBytes(resolvedUri?.toString() ?: url, body)
            if (unwrapped != null) {
                body = unwrapped.bytes
                headers = headers.filterKeys { key ->
                    !key.equals("Content-Length", ignoreCase = true) &&
                        !key.equals("Content-Type", ignoreCase = true)
                } + mapOf(
                    "Content-Type" to listOf(unwrapped.contentType),
                    "Content-Length" to listOf(unwrapped.bytes.size.toString()),
                )
            }
        }

        position = 0
        remaining = C.LENGTH_UNSET.toLong()
        var skip = dataSpec.position
        val scratch = ByteArray(8 * 1024)
        while (skip > 0L) {
            val n = read(scratch, 0, minOf(skip, scratch.size.toLong()).toInt())
            if (n == C.RESULT_END_OF_INPUT) {
                throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            }
            skip -= n.toLong()
        }

        val available = when {
            buffered -> (body.size - position).toLong()
            opened != C.LENGTH_UNSET.toLong() -> (opened - dataSpec.position).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            if (available != C.LENGTH_UNSET.toLong()) minOf(dataSpec.length, available) else dataSpec.length
        } else {
            available
        }
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val requested = if (remaining != C.LENGTH_UNSET.toLong()) {
            minOf(length.toLong(), remaining).toInt()
        } else {
            length
        }
        val count = when {
            position < body.size -> {
                val available = minOf(requested, body.size - position)
                System.arraycopy(body, position, buffer, offset, available)
                position += available
                available
            }
            buffered -> C.RESULT_END_OF_INPUT
            else -> upstream.read(buffer, offset, requested)
        }
        if (count > 0 && remaining != C.LENGTH_UNSET.toLong()) {
            remaining -= count.toLong()
        }
        return count
    }

    override fun getUri(): Uri? = resolvedUri

    override fun getResponseHeaders(): Map<String, List<String>> = headers

    override fun close() {
        position = 0
        body = ByteArray(0)
        remaining = C.LENGTH_UNSET.toLong()
        buffered = false
        resolvedUri = null
        headers = emptyMap()
        upstream.close()
    }

    private fun readPrefix(size: Int): ByteArray {
        val prefix = ByteArray(size)
        var count = 0
        while (count < size) {
            val read = upstream.read(prefix, count, size - count)
            if (read == C.RESULT_END_OF_INPUT) break
            count += read
        }
        return if (count == size) prefix else prefix.copyOf(count)
    }

    private fun drainRemaining(prefix: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(maxOf(prefix.size, 16 * 1024))
        out.write(prefix)
        val chunk = ByteArray(64 * 1024)
        while (true) {
            val read = upstream.read(chunk, 0, chunk.size)
            if (read == C.RESULT_END_OF_INPUT) break
            if (read > maxBufferedBytes - out.size()) {
                throw IOException("媒体分片超过最大解包体积限制 ($maxBufferedBytes bytes)")
            }
            out.write(chunk, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        private const val DEFAULT_MAX_BUFFERED_BYTES = 64 * 1024 * 1024
    }
}
