package com.raven.app.core.media.cast

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

internal object LanCastRelayHttp {
    const val REQUEST_TIMEOUT_MS = 5_000
    private const val MAX_REQUEST_BYTES = 16 * 1024
    const val OCTET_STREAM = "application/octet-stream"
    val MIME_PATTERN = Regex("[a-zA-Z0-9!#$&^_.+-]+/[a-zA-Z0-9!#$&^_.+-]+")

    data class Request(val method: String, val target: String, val range: String?)

    fun readRequest(input: InputStream): Request? {
        val deadline = System.nanoTime() + REQUEST_TIMEOUT_MS * 1_000_000L
        var remaining = MAX_REQUEST_BYTES
        fun line(): String {
            val out = ByteArrayOutputStream()
            while (remaining-- > 0 && System.nanoTime() < deadline) {
                val byte = input.read()
                if (byte == '\n'.code) return out.toString(Charsets.ISO_8859_1.name()).removeSuffix("\r")
                if (byte < 0) break
                out.write(byte)
            }
            throw IOException("投屏请求头无效")
        }
        val parts = line().split(' ', limit = 4)
        if (parts.size != 3 || parts[2] !in listOf("HTTP/1.0", "HTTP/1.1")) return null
        var range: String? = null
        while (true) {
            val header = line()
            if (header.isEmpty()) return Request(parts[0], parts[1], range)
            if (header.substringBefore(':').equals("Range", ignoreCase = true)) {
                val value = header.substringAfter(':', "").trim()
                range = if (range == null) value else "$range,$value"
            }
        }
    }

    fun unsatisfiable(output: OutputStream, total: Long) = writeHeaders(
        output, "416 Range Not Satisfiable",
        extra = if (total >= 0) "Content-Range: bytes */$total\r\n" else "",
    )

    fun writeHeaders(
        output: OutputStream,
        status: String,
        length: Long = 0,
        mime: String? = null,
        seekable: Boolean = false,
        extra: String = "",
    ) {
        val response = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            append("Connection: close\r\nCache-Control: no-store\r\n")
            if (length >= 0) append("Content-Length: ").append(length).append("\r\n")
            if (mime != null) {
                append("Content-Type: ").append(mime.takeIf(MIME_PATTERN::matches) ?: OCTET_STREAM).append("\r\n")
                append("transferMode.dlna.org: Streaming\r\n")
                append("contentFeatures.dlna.org: ").append(lanCastDlnaFeatures(seekable)).append("\r\n")
            }
            if (seekable) append("Accept-Ranges: bytes\r\n")
            append(extra).append("\r\n")
        }
        output.write(response.toByteArray(Charsets.US_ASCII))
    }
}

internal fun lanCastDlnaFeatures(seekable: Boolean): String =
    "DLNA.ORG_OP=${if (seekable) "01" else "00"};DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
