package com.raven.app.feature.settings.lansync

import com.raven.app.core.model.RavenBackupPayload
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

object LanSyncConstants {
    const val PROTOCOL_VERSION: Int = 2
    const val NSD_SERVICE_TYPE: String = "_raven-sync._tcp."
    const val UDP_DISCOVERY_PORT: Int = 45873
    const val DEFAULT_TCP_PORT: Int = 45874
    const val MAX_HANDSHAKE_FRAME_BYTES: Int = 16 * 1024
    val MAX_ENCRYPTED_FRAME_BYTES: Int = RavenBackupPayload.MAX_PLAINTEXT_BYTES + 1024 * 1024
    const val SOCKET_CONNECT_TIMEOUT_MS: Int = 6_000
    internal const val HANDSHAKE_TIMEOUT_MS: Long = 12_000L
    const val SOCKET_READ_TIMEOUT_MS: Int = 25_000
}

internal const val PROTOCOL_VERSION: Int = LanSyncConstants.PROTOCOL_VERSION

// The raw messages bind mode, identities, metadata, nonces and round payloads in role order.
internal fun handshakeTranscriptHash(vararg messages: ByteArray): ByteArray {
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(PROTOCOL_VERSION.toByte())
    val length = ByteBuffer.allocate(Int.SIZE_BYTES)
    for (message in messages) {
        length.putInt(0, message.size)
        digest.update(length.array())
        digest.update(message)
    }
    return digest.digest()
}

object LanSyncFrameCodec {
    private val MAGIC = byteArrayOf('R'.code.toByte(), 'V'.code.toByte(), 'N'.code.toByte(), 'L'.code.toByte())
    private const val HEADER_BYTES = 10

    const val FRAME_HELLO: Byte = 1
    const val FRAME_HELLO_ACK: Byte = 2
    const val FRAME_AUTH_CONFIRM: Byte = 3
    const val FRAME_AUTH_OK: Byte = 4
    const val FRAME_DATA_SNAPSHOT: Byte = 5
    const val FRAME_SYNC_ACK: Byte = 6
    const val FRAME_ERROR: Byte = 7
    internal const val FRAME_PAKE_ROUND2: Byte = 8

    data class Frame(
        val type: Byte,
        val payload: ByteArray,
    )

    fun writeFrame(output: OutputStream, type: Byte, payload: ByteArray) {
        val header = ByteBuffer.allocate(HEADER_BYTES)
        header.put(MAGIC)
        header.put(PROTOCOL_VERSION.toByte())
        header.put(type)
        header.putInt(payload.size)
        output.write(header.array())
        if (payload.isNotEmpty()) {
            output.write(payload)
        }
        output.flush()
    }

    fun readFrame(input: InputStream, maxPayloadBytes: Int): Frame {
        val headerBytes = readExactly(input, HEADER_BYTES)
        for (i in MAGIC.indices) {
            if (headerBytes[i] != MAGIC[i]) {
                throw LanSyncException(
                    errorCode = LanSyncErrorCode.INVALID_PROTOCOL,
                    message = "对端协议标识无效，可能不是 Raven 同步服务",
                )
            }
        }
        val version = headerBytes[4].toInt() and 0xFF
        if (version != PROTOCOL_VERSION) {
            throw LanSyncException(
                errorCode = LanSyncErrorCode.INVALID_PROTOCOL,
                message = "同步协议版本不兼容 (v$version)",
            )
        }
        val type = headerBytes[5]
        val length = ByteBuffer.wrap(headerBytes, 6, 4).int
        if (length < 0 || length > maxPayloadBytes) {
            throw LanSyncException(
                errorCode = LanSyncErrorCode.PAYLOAD_TOO_LARGE,
                message = "同步数据帧体积超限 ($length 字节)",
            )
        }
        val payload = if (length == 0) ByteArray(0) else readExactly(input, length)
        return Frame(type = type, payload = payload)
    }

    private fun readExactly(input: InputStream, expectedBytes: Int): ByteArray {
        val buffer = ByteArray(expectedBytes)
        var offset = 0
        while (offset < expectedBytes) {
            val read = input.read(buffer, offset, expectedBytes - offset)
            if (read < 0) {
                throw EOFException("局域网连接在对端完成发送前已断开")
            }
            offset += read
        }
        return buffer
    }
}

internal fun readNonErrorFrame(frames: LanFrames, maxBytes: Int): LanSyncFrameCodec.Frame =
    frames.receive(maxBytes).requireNonError()

internal fun LanSyncFrameCodec.Frame.requireNonError(): LanSyncFrameCodec.Frame {
    if (type == LanSyncFrameCodec.FRAME_ERROR) {
        val error = runCatching {
            LanSyncJson.codec.decodeFromString<ErrorPayload>(payload.toString(Charsets.UTF_8))
        }.getOrNull()
        throw LanSyncException(
            errorCode = error?.code ?: LanSyncErrorCode.INTERNAL_ERROR,
            message = error?.message ?: "对端拒绝了同步请求",
        )
    }
    return this
}
