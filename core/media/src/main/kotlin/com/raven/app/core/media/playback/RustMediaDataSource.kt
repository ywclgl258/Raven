@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpUtil
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.network.RavenHttpCall
import com.raven.app.core.network.RavenHttpClient
import com.raven.app.core.network.drainToCast
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import okhttp3.Request
import okhttp3.Response

/**
 * Media3 [DataSource] backed directly by [RavenHttpClient] (Rust streaming transport),
 * replacing `OkHttpDataSource` without any `OkHttpClient` or `Call.Factory` dependency.
 */
internal class RustMediaDataSource(
    private val client: RavenHttpClient,
    private val userAgent: String,
    private val defaultHeaders: Map<String, String>,
    private val tagRequest: (Request) -> Request,
    private val onCall: ((RavenHttpCall) -> Unit)? = null,
) : BaseDataSource(/* isNetwork = */ true) {
    private var dataSpec: DataSpec? = null
    @Volatile
    private var activeCall: RavenHttpCall? = null
    @Volatile
    private var response: Response? = null
    @Volatile
    private var responseStream: InputStream? = null
    @Volatile
    private var opened = false
    private var bytesToRead = C.LENGTH_UNSET.toLong()
    private var bytesRead = 0L

    override fun getUri(): Uri? = response?.request?.url?.toString()?.let(Uri::parse) ?: dataSpec?.uri

    fun drainToCast(requestId: Long): Boolean = response?.body?.drainToCast(requestId) == true

    val allowsFileResume: Boolean
        get() = defaultHeaders.keys.none { it.equals("Range", true) || it.equals("If-Range", true) }

    /** Keep the upstream status intact for native 200/206/416 reconciliation. */
    fun downloadCall(spec: DataSpec, offset: Long): RavenHttpCall {
        val request = buildRequest(spec).newBuilder()
            .header("Accept-Encoding", "identity")
            .apply { if (offset > 0L) header("Range", "bytes=$offset-") }
            .build()
        return client.open(request)
    }

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        bytesRead = 0L
        bytesToRead = C.LENGTH_UNSET.toLong()
        transferInitializing(dataSpec)

        val request = buildRequest(dataSpec)
        val call = client.open(request)
        activeCall = call
        onCall?.invoke(call)

        val res = try {
            call.execute()
        } catch (error: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                error,
                dataSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        }
        response = res
        val responseCode = res.code
        if (responseCode !in 200..299) {
            val errorBody = try {
                res.body.byteStream().use(::readBoundedErrorBody)
            } catch (error: IOException) {
                RavenLog.w("RustMediaDataSource", "Unable to read HTTP error body", error)
                ByteArray(0)
            }
            val headers = res.headers.toMultimap()
            closeQuietly()
            if (responseCode == 416 && dataSpec.position >= HttpUtil.getDocumentSize(res.headers["Content-Range"])) {
                opened = true
                transferStarted(dataSpec)
                return 0L
            }
            val cause = if (responseCode == 416) {
                DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            } else {
                null
            }
            throw HttpDataSource.InvalidResponseCodeException(
                responseCode,
                res.message.ifBlank { null },
                cause,
                headers,
                dataSpec,
                errorBody,
            )
        }

        val stream = res.body.byteStream()
        responseStream = stream
        val bytesToSkip = if (responseCode == 200 && dataSpec.position != 0L) dataSpec.position else 0L
        val contentLength = HttpUtil.getContentLength(res.headers["Content-Length"], res.headers["Content-Range"])
        bytesToRead = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            contentLength != C.LENGTH_UNSET.toLong() -> (contentLength - bytesToSkip).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }
        opened = true
        transferStarted(dataSpec)
        if (bytesToSkip > 0L) {
            try {
                skipFully(stream, bytesToSkip)
            } catch (error: IOException) {
                closeQuietly()
                throw HttpDataSource.HttpDataSourceException.createForIOException(
                    error,
                    dataSpec,
                    HttpDataSource.HttpDataSourceException.TYPE_OPEN,
                )
            }
        }
        return bytesToRead
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val stream = responseStream ?: return C.RESULT_END_OF_INPUT
        val readLength = if (bytesToRead != C.LENGTH_UNSET.toLong()) {
            val remaining = bytesToRead - bytesRead
            if (remaining == 0L) return C.RESULT_END_OF_INPUT
            minOf(length.toLong(), remaining).toInt()
        } else {
            length
        }
        val count = try {
            stream.read(buffer, offset, readLength)
        } catch (error: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                error,
                checkNotNull(dataSpec),
                HttpDataSource.HttpDataSourceException.TYPE_READ,
            )
        }
        if (count < 0) return C.RESULT_END_OF_INPUT
        bytesRead += count
        bytesTransferred(count)
        return count
    }

    override fun close() {
        if (opened) {
            opened = false
            transferEnded()
        }
        closeQuietly()
        dataSpec = null
    }

    private fun buildRequest(dataSpec: DataSpec): Request {
        val builder = Request.Builder().url(dataSpec.uri.toString())
        val headers = LinkedHashMap<String, String>()
        headers.putAll(defaultHeaders)
        headers.putAll(dataSpec.httpRequestHeaders)
        if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            headers["User-Agent"] = userAgent
        }
        val range = HttpUtil.buildRangeRequestHeader(dataSpec.position, dataSpec.length)
        if (range != null) headers["Range"] = range
        if (dataSpec.isFlagSet(DataSpec.FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN)) {
            headers["Accept-Encoding"] = "identity"
        }
        headers.forEach { (name, value) -> builder.header(name, value) }
        val body = dataSpec.httpBody?.let {
            okhttp3.RequestBody.Companion.let { _ ->
                with(okhttp3.RequestBody.Companion) { it.toRequestBody() }
            }
        }
        builder.method(dataSpec.httpMethodString, body)
        return tagRequest(builder.build())
    }

    private fun skipFully(stream: InputStream, target: Long) {
        var remaining = target
        val skipBuffer = ByteArray(minOf(target, 8192L).toInt().coerceAtLeast(1))
        while (remaining > 0L) {
            if (Thread.interrupted()) throw InterruptedIOException()
            val toRead = minOf(remaining, skipBuffer.size.toLong()).toInt()
            val count = stream.read(skipBuffer, 0, toRead)
            if (count < 0) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            remaining -= count
            bytesTransferred(count)
        }
    }

    private fun closeQuietly() {
        activeCall?.cancel()
        activeCall = null
        responseStream?.let { runCatching { it.close() } }
        responseStream = null
        response?.let { runCatching { it.close() } }
        response = null
    }

    internal companion object {
        const val MAX_ERROR_BODY_BYTES: Int = 64 * 1024

        fun readBoundedErrorBody(stream: InputStream, maxBytes: Int = MAX_ERROR_BODY_BYTES): ByteArray {
            val buffer = ByteArray(minOf(maxBytes, 8 * 1024).coerceAtLeast(1))
            val out = ByteArrayOutputStream(minOf(maxBytes, 4 * 1024).coerceAtLeast(0))
            var remaining = maxBytes.coerceAtLeast(0)
            while (remaining > 0) {
                val read = stream.read(buffer, 0, minOf(buffer.size, remaining))
                if (read < 0) break
                out.write(buffer, 0, read)
                remaining -= read
            }
            return out.toByteArray()
        }
    }
}
