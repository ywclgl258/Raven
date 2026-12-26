package com.raven.app.feature.settings.lansync

import java.io.Closeable
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean

internal interface LanFrames {
    fun receive(limit: Int): LanSyncFrameCodec.Frame
    fun send(type: Byte, payload: ByteArray)
}

internal fun checkLanStatus(status: Int) {
    when (status) {
        0 -> return
        1 -> throw IOException("局域网连接已关闭")
        2 -> throw SocketTimeoutException("局域网同步超时")
        3 -> throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "同步协议、帧顺序或地址无效")
        4 -> throw LanSyncException(LanSyncErrorCode.PAYLOAD_TOO_LARGE, "同步数据帧体积超限")
        5 -> throw LanSyncException(LanSyncErrorCode.RATE_LIMITED, "同步连接数已达上限")
        7 -> throw LanSyncException(LanSyncErrorCode.AUTH_FAILED, "同步帧认证失败")
        8 -> throw LanSyncException(LanSyncErrorCode.VALIDATION_FAILED, "媒体包或断点无效")
        9 -> throw LanSyncException(LanSyncErrorCode.CHECKSUM_MISMATCH, "整包 SHA-256 校验失败")
        10 -> throw LanSyncException(LanSyncErrorCode.INTERNAL_ERROR, "对端中断了离线媒体传输")
        else -> throw IOException("局域网通信失败")
    }
}

internal sealed class LanHandle(protected val id: Int) : Closeable {
    private val closed = AtomicBoolean()
    val isClosed: Boolean get() = closed.get()

    final override fun close() {
        if (closed.compareAndSet(false, true)) {
            val status = NativeLanSync.stop(id).status
            if (status != 0 && status != 1) throw IOException("无法释放局域网连接")
        }
    }
}

internal class LanBinding private constructor(id: Int, val localPort: Int) : LanHandle(id) {
    fun accept(): LanPeer? {
        val reply = NativeLanSync.pollEvent(id)
        return when (reply.status) {
            2, 3, 5 -> null // Poll timeout, disallowed peer, or capacity reached.
            else -> reply.requireValue().let { LanPeer(it.handle, it.host) }
        }
    }

    companion object {
        fun bind(port: Int, loopback: Boolean, capacity: Int, timeoutMs: Long): LanBinding =
            NativeLanSync.start(port, loopback, capacity, timeoutMs.toInt()).requireValue().let {
                LanBinding(it.handle, it.port)
            }
    }
}

internal class LanPeer(id: Int, val host: String) : LanHandle(id), LanFrames {
    internal val handle: Int get() = id

    fun beginHandshake() = NativeLanSync.beginHandshake(id).requireValue()

    fun confirmPeer(clientTag: ByteArray, serverTag: ByteArray, mode: LanAuthMode) {
        val proof = NativeLanSync.confirmPeer(id, clientTag, serverTag)
        proof.remoteError?.let { LanSyncFrameCodec.Frame(LanSyncFrameCodec.FRAME_ERROR, it).requireNonError() }
        if (proof.status == 7) {
            val message = if (mode == LanAuthMode.PIN_JPAKE) "配对码不正确或已刷新" else "设备信任凭据不匹配，请重新配对"
            throw LanSyncException(LanSyncErrorCode.AUTH_FAILED, message)
        }
        checkLanStatus(proof.status)
    }

    fun authenticated(timeoutMs: Int) = NativeLanSync.authenticated(id, timeoutMs).requireValue()

    override fun send(type: Byte, payload: ByteArray) =
        NativeLanSync.send(id, type.toInt() and 255, payload).requireValue()

    override fun receive(limit: Int): LanSyncFrameCodec.Frame =
        NativeLanSync.receive(id, limit).requireValue()

    companion object {
        fun connect(host: String, port: Int, loopback: Boolean): LanPeer =
            LanPeer(NativeLanSync.connect(port, host, loopback).requireValue(), host)
    }
}
