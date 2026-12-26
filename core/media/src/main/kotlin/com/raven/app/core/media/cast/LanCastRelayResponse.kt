package com.raven.app.core.media.cast

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.CancellationException

/** Supplies one native relay request, preserving platform-only cache and unwrap behavior. */
internal class LanCastRelayRequest(
    private val id: Long,
    private val uri: String,
    private val position: Long,
    private val length: Long,
) {
    fun supply(opener: LanCastSourceOpener) {
        try {
            opener.open(uri, position, length).use { source ->
                val accepted = send(0) {
                    long(source.totalLength)
                    long(source.availableLength)
                    text(source.contentType.orEmpty())
                    text(source.resolvedUri.orEmpty())
                }
                if (!accepted) return
                if (source.drainToCast(id)) return
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = source.read(buffer, 0, buffer.size)
                    if (count <= 0) break
                    if (!send(1) { bytes(if (count == buffer.size) buffer else buffer.copyOf(count)) }) return
                }
                send(2)
            }
        } catch (error: LanCastRangeException) {
            send(4) { long(error.totalLength) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            send(3)
            RavenLog.w("LanCast", "Could not read cast source (${error.javaClass.simpleName})")
        }
    }

    private fun send(kind: Int, write: RustParsers.Packet.() -> Unit = {}): Boolean =
        RustParsers.request(823, {
            long(id)
            int(kind)
            write()
        }) { flag() } == true
}
