package com.raven.app.core.media.cast

import java.io.Closeable
import java.io.IOException

internal interface LanCastByteSource : Closeable {
    val availableLength: Long
    val totalLength: Long
    val contentType: String?
    val resolvedUri: String?

    fun drainToCast(requestId: Long): Boolean = false

    fun read(buffer: ByteArray, offset: Int, length: Int): Int

    companion object {
        const val UNKNOWN_LENGTH = -1L
    }
}

internal interface LanCastSourceOpener : Closeable {
    val rootUri: String
    val isHls: Boolean
    val localPath: String? get() = null

    fun knownLength(uri: String): Long

    fun open(uri: String, position: Long, length: Long): LanCastByteSource
}

internal class LanCastRangeException(val totalLength: Long) : IOException("请求范围超出资源长度")
