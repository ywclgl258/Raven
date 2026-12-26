package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import java.io.File
import java.io.IOException
import okhttp3.Response

enum class AudioFileTransfer { COMPLETE, RESTART, INVALID, STORAGE, NETWORK }

/** No cookies, credentials or arbitrary headers are part of the download checkpoint. */
fun Response.drainAudioFile(
    staged: File,
    originalUrl: String,
    expectedBytes: Long?,
    offset: Long,
): AudioFileTransfer {
    val stream = body as? RavenHttpBody ?: throw IOException("音频响应不支持直接写入")
    if (listOf("ETag", "Content-Length", "Content-Range", "Content-Encoding").any { headers.values(it).size > 1 }) {
        return AudioFileTransfer.INVALID
    }
    return stream.consumeNative { handle ->
        checkNotNull(RustParsers.request(852, {
            text(staged.absolutePath)
            text(originalUrl)
            long(expectedBytes ?: -1L)
            long(handle)
            long(offset)
            int(code)
            text(request.url.toString())
            text(header("ETag").orEmpty())
            text(header("Content-Range").orEmpty())
            long(stream.contentLength())
            text(header("Content-Encoding").orEmpty())
        }) { AudioFileTransfer.entries.getOrNull(int()) }) { "音频下载响应无效" }
    }
}
