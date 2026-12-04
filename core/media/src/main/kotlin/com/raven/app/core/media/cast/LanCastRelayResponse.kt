package com.raven.app.core.media.cast

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.cast.LanCastHttpProxy.Resource
import com.raven.app.core.media.cast.LanCastRelayHttp.MIME_PATTERN
import com.raven.app.core.media.cast.LanCastRelayHttp.OCTET_STREAM
import com.raven.app.core.media.cast.LanCastRelayHttp.Request
import com.raven.app.core.media.cast.LanCastRelayHttp.unsatisfiable
import com.raven.app.core.media.cast.LanCastRelayHttp.writeHeaders
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

/** Streams one routed resource, including bounded HLS rewriting and range responses. */
internal class LanCastRelayResponse(
    private val opener: LanCastSourceOpener,
    private val root: Resource,
    private val mimeType: String,
    private val childUrl: (String, Boolean) -> String,
    private val isClosed: () -> Boolean,
) {
    fun serve(output: OutputStream, resource: Resource, request: Request) {
        val head = request.method == "HEAD"
        if (resource.manifest || request.range == null) {
            serveFull(output, resource, head)
            return
        }
        var total = opener.knownLength(resource.uri)
        if (total < 0 && request.range.startsWith("bytes=-", ignoreCase = true)) {
            total = open(output, resource, 0, UNKNOWN)?.use { it.totalLength } ?: return
        }
        when (val range = parseLanCastRange(request.range, total)) {
            LanCastRange.Full -> serveFull(output, resource, head)
            LanCastRange.Unsatisfiable -> unsatisfiable(output, total)
            is LanCastRange.Partial -> serveRange(output, resource, head, range, total)
        }
    }

    private fun serveFull(output: OutputStream, resource: Resource, head: Boolean) {
        open(output, resource, 0, UNKNOWN)?.use { body ->
            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            var size = 0
            while (size < SNIFF_BYTES) {
                val count = body.read(buffer, size, SNIFF_BYTES - size)
                if (count <= 0) break
                size += count
            }
            if (LanCastHlsPlaylist.isManifestPrefix(buffer, size)) {
                val encoded = try {
                    val manifest = readPlaylist(body, buffer, size)
                    LanCastHlsPlaylist.rewrite(manifest, body.resolvedUri ?: resource.uri, childUrl)
                        .toByteArray(Charsets.UTF_8)
                } catch (error: IOException) {
                    if (!isClosed()) RavenLog.w("LanCast", "Could not rewrite relay playlist", error)
                    writeHeaders(output, "502 Bad Gateway")
                    return
                }
                writeHeaders(output, "200 OK", encoded.size.toLong(), LanCastHlsPlaylist.MIME_HLS)
                if (!head) output.write(encoded)
            } else if (resource.manifest) {
                writeHeaders(output, "502 Bad Gateway")
            } else {
                writeHeaders(output, "200 OK", body.availableLength, contentType(resource, body), seekable = true)
                if (!head) {
                    output.write(buffer, 0, size)
                    copy(body, output, buffer, body.availableLength.takeIf { it >= 0 }?.minus(size) ?: UNKNOWN)
                }
            }
        }
    }

    private fun serveRange(
        output: OutputStream,
        resource: Resource,
        head: Boolean,
        range: LanCastRange.Partial,
        knownTotal: Long,
    ) {
        val requested = range.endInclusive?.let { it - range.start + 1 } ?: UNKNOWN
        var serveWhole = false
        open(output, resource, range.start, requested)?.use { body ->
            val total = body.totalLength.takeIf { it >= 0 } ?: knownTotal
            val length = body.availableLength
            if (length == 0L || (total >= 0 && range.start >= total)) {
                unsatisfiable(output, total)
            } else if (length < 0 || range.start > Long.MAX_VALUE - length ||
                isPlaylistMime(body.contentType)
            ) {
                serveWhole = true
            } else {
                val end = range.start + length - 1
                val contentRange = "Content-Range: bytes ${range.start}-$end/${total.takeIf { it >= 0 } ?: "*"}\r\n"
                writeHeaders(output, "206 Partial Content", length, contentType(resource, body), true, contentRange)
                if (!head) copy(body, output, ByteArray(STREAM_BUFFER_BYTES), length)
            }
        }
        if (serveWhole) serveFull(output, resource, head)
    }

    private fun open(output: OutputStream, resource: Resource, position: Long, length: Long): LanCastByteSource? =
        try {
            opener.open(resource.uri, position, length)
        } catch (error: LanCastRangeException) {
            unsatisfiable(output, error.totalLength)
            null
        } catch (error: IOException) {
            if (!isClosed()) RavenLog.w("LanCast", "Could not open relay source", error)
            writeHeaders(output, "502 Bad Gateway")
            null
        }

    private fun contentType(resource: Resource, body: LanCastByteSource): String =
        body.contentType?.substringBefore(';')?.trim()?.takeIf { it != OCTET_STREAM && MIME_PATTERN.matches(it) }
            ?: if (resource == root) mimeType else LanCastHlsPlaylist.mimeTypeFor(resource.uri)

    private fun readPlaylist(body: LanCastByteSource, buffer: ByteArray, prefixSize: Int): String {
        val out = ByteArrayOutputStream()
        out.write(buffer, 0, prefixSize)
        while (!isClosed()) {
            val count = body.read(buffer, 0, buffer.size)
            if (count <= 0) return out.toString(Charsets.UTF_8.name())
            if (count > MAX_PLAYLIST_BYTES - out.size()) throw IOException("HLS 清单过大")
            out.write(buffer, 0, count)
        }
        throw IOException("投屏已断开")
    }

    private fun copy(body: LanCastByteSource, output: OutputStream, buffer: ByteArray, size: Long) {
        var remaining = size
        while (!isClosed() && remaining != 0L) {
            val limit = if (remaining < 0L) buffer.size else minOf(remaining, buffer.size.toLong()).toInt()
            val count = body.read(buffer, 0, limit)
            if (count <= 0) break
            output.write(buffer, 0, count)
            if (remaining > 0L) remaining -= count
        }
    }

    private companion object {
        const val MAX_PLAYLIST_BYTES = 4 * 1024 * 1024
        const val STREAM_BUFFER_BYTES = 32 * 1024
        const val SNIFF_BYTES = 10
        const val UNKNOWN = LanCastByteSource.UNKNOWN_LENGTH

        fun isPlaylistMime(contentType: String?): Boolean {
            val mime = contentType?.substringBefore(';')?.trim() ?: return false
            return mime.equals(LanCastHlsPlaylist.MIME_HLS, true) || mime.equals("application/x-mpegURL", true)
        }
    }
}
