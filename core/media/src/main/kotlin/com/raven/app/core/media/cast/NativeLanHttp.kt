package com.raven.app.core.media.cast

import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.cast.LanCastControlTransport.Companion.MAX_DESCRIPTION_XML_BYTES
import com.raven.app.core.media.cast.LanCastControlTransport.RawHttpResponse
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ensureActive

internal object NativeLanHttp {
    @JvmStatic
    private external fun relayV1(
        source: LanCastByteSource, output: OutputStream, buffer: ByteArray, length: Long, guard: Runnable,
    ): Long

    fun relay(source: LanCastByteSource, output: OutputStream, buffer: ByteArray, length: Long, guard: Runnable): Long {
        require(buffer.isNotEmpty() && length >= 0L)
        if (RustParsers.available) return relayV1(source, output, buffer, length, guard)
        var total = 0L
        while (total < length) {
            guard.run()
            val requested = minOf(length - total, buffer.size.toLong()).toInt()
            val count = source.read(buffer, 0, requested)
            if (count == -1 || count == 0) break
            if (count !in 1..requested) throw IOException("Invalid media relay source")
            guard.run()
            output.write(buffer, 0, count)
            total += count
        }
        return total
    }

    @JvmStatic
    private external fun exchangeV1(
        input: InputStream, output: OutputStream, packet: ByteArray, body: ByteArray?, guard: Runnable,
    ): ByteArray?

    @JvmStatic
    private external fun requestV1(packet: ByteArray, body: ByteArray?, guard: Runnable): ByteArray?

    fun request(
        method: String, target: String, host: String, headers: Map<String, String>,
        body: ByteArray?, context: CoroutineContext,
    ): RawHttpResponse? {
        val packet = packet(method, target, host, headers, body) ?: return null
        return decode(requestV1(packet, body) { context.ensureActive() }, context)
    }

    /** A null result is allowed only before touching either stream. A SOAP command cannot be retried. */
    fun exchange(
        input: InputStream, output: OutputStream, method: String, target: String, host: String,
        headers: Map<String, String>, body: ByteArray?, context: CoroutineContext,
    ): RawHttpResponse? {
        val packet = packet(method, target, host, headers, body) ?: return null
        return decode(exchangeV1(input, output, packet, body) { context.ensureActive() }, context)
    }

    private fun packet(
        method: String, target: String, host: String, headers: Map<String, String>, body: ByteArray?,
    ): ByteArray? {
        if (!RustParsers.available) return null
        if ((body?.size ?: 0) > MAX_DESCRIPTION_XML_BYTES) throw IOException("投屏请求体过大")
        val packet = RustParsers.encodePacket {
            text(method)
            text(target)
            text(host)
            int(headers.size)
            headers.forEach { (name, value) ->
                text(name)
                text(value)
            }
        } ?: throw IOException("投屏请求头无效")
        if (packet.size > 64 * 1024) throw IOException("投屏请求头过大")
        return packet
    }

    private fun decode(bytes: ByteArray?, context: CoroutineContext): RawHttpResponse {
        if (bytes == null) throw IOException("投屏请求未完成")
        context.ensureActive()
        if (bytes.size !in 4..(MAX_DESCRIPTION_XML_BYTES + 4)) throw IOException("投屏响应长度无效")
        return RawHttpResponse(ByteBuffer.wrap(bytes).int, bytes.copyOfRange(4, bytes.size))
    }
}
