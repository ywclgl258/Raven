package com.raven.app.feature.settings.lansync

import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.security.LanSyncCrypto
import java.io.File
import java.security.GeneralSecurityException
import java.security.SecureRandom
import kotlinx.serialization.SerializationException

private const val MAX_MEDIA_CONTROL = 8 * 1024 * 1024

/** Media frames share the authenticated session and AAD sequence with a binary GCM envelope. */
internal class LanMediaChannel(
    private val frames: LanPeer,
    private val key: ByteArray,
    private val clientId: String,
    private val serverId: String,
    private val random: SecureRandom = SecureRandom(),
) {
    private var sequence = 0

    fun describe(offer: LanMediaOffer, file: File): LanMediaHeader {
        val media = NativeLanSync.describeMedia(frames.handle, file.absolutePath).requireValue()
        return LanMediaHeader(offer, media.size, media.sha256)
    }

    fun sendFile(file: File, size: Long) = transfer(file, size, null)

    fun receiveFile(file: File, header: LanMediaHeader) = transfer(file, header.bytes, header)

    // The RESUME and DATA frames share their sequence with the control channel.
    private fun transfer(file: File, size: Long, incoming: LanMediaHeader?) {
        sequence = if (incoming == null) {
            NativeLanSync.sendMedia(frames.handle, file.absolutePath, size, sequence, key, clientId, serverId)
        } else {
            NativeLanSync.receiveMedia(
                frames.handle, file.absolutePath, size, sequence, key, clientId, serverId, incoming.sha256,
                StorageRootManager.sha256Hex(LanSyncJson.codec.encodeToString(incoming)),
            )
        }.requireValue()
    }

    fun write(type: Byte, plain: ByteArray) {
        val iv = LanSyncCrypto.randomBytes(LanSyncCrypto.IV_BYTES, random)
        val encrypted = LanSyncCrypto.encryptFrame(key, iv, aad(type), plain)
        frames.send(type, iv + encrypted)
    }

    fun read(type: Byte, maxPlainBytes: Int): ByteArray {
        val overhead = LanSyncCrypto.IV_BYTES + LanSyncCrypto.GCM_TAG_BYTES
        val frame = frames.receive(maxPlainBytes + overhead)
        if (frame.type == LanSyncFrameCodec.FRAME_ERROR) {
            throw LanSyncException(LanSyncErrorCode.INTERNAL_ERROR, "对端中断了离线媒体传输")
        }
        requireMedia(frame.type == type && frame.payload.size >= overhead, "媒体帧类型或长度无效")
        val iv = frame.payload.copyOfRange(0, LanSyncCrypto.IV_BYTES)
        val encrypted = frame.payload.copyOfRange(iv.size, frame.payload.size)
        return try {
            LanSyncCrypto.decryptFrame(key, iv, aad(type), encrypted)
        } catch (e: GeneralSecurityException) {
            throw LanSyncException(LanSyncErrorCode.AUTH_FAILED, "媒体帧认证失败", e)
        }
    }

    private fun aad(type: Byte): ByteArray = LanSyncEnvelopeCipher.buildAad(type, ++sequence, clientId, serverId)

    inline fun <reified T> send(type: Byte, value: T) {
        val bytes = LanSyncJson.codec.encodeToString(value).toByteArray(Charsets.UTF_8)
        requireMedia(bytes.size <= MAX_MEDIA_CONTROL, "媒体控制帧超限")
        write(type, bytes)
    }

    inline fun <reified T> receive(type: Byte): T = try {
        LanSyncJson.codec.decodeFromString(read(type, MAX_MEDIA_CONTROL).toString(Charsets.UTF_8))
    } catch (e: SerializationException) {
        throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "媒体控制帧格式无效", e)
    }
}
