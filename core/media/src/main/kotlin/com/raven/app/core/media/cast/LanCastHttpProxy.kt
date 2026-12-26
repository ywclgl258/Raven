package com.raven.app.core.media.cast

import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.playback.tryMediaOperation
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Rust owns the listener, renderer token and streams. Android owns Media3 and site routing. */
internal class LanCastHttpProxy(
    private val io: CoroutineDispatcher,
    private val bindForRenderer: (Inet4Address) -> Inet4Address? = ::findLanCastBindAddress,
) {
    fun start(opener: LanCastSourceOpener, mimeHint: String?, renderer: Inet4Address): Session {
        val bind = bindForRenderer(renderer) ?: throw IOException("未找到与投屏设备同网段的局域网地址")
        val session = RustParsers.request(820, {
            text(requireNotNull(bind.hostAddress))
            text(requireNotNull(renderer.hostAddress))
            text(opener.rootUri)
            text(opener.localPath.orEmpty())
            text(mimeHint.orEmpty())
            flag(opener.isHls)
        }) { Session(opener, long(), text(), text()) }
        if (session == null) throw IOException("投屏中继启动失败")
        if (opener.localPath == null) session.serve()
        return session
    }

    internal inner class Session(
        private val opener: LanCastSourceOpener,
        private val handle: Long,
        val url: String,
        val mimeType: String,
    ) : Closeable {
        val seekable = !opener.isHls
        private val scope = CoroutineScope(SupervisorJob() + io)
        private val closed = AtomicBoolean(false)

        internal fun serve() {
            scope.launch {
                try {
                    while (isActive) {
                        val result = RustParsers.request(822, { long(handle) }) {
                            val id = long()
                            if (id != 0L) {
                                val request = LanCastRelayRequest(id, text(), long(), long())
                                launch { request.supply(opener) }
                            }
                            Unit
                        }
                        if (result == null) break
                    }
                } finally {
                    close()
                }
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            try {
                check(RustParsers.request(821, { long(handle) }) { flag() } == true)
            } finally {
                scope.cancel()
                tryMediaOperation("LanCast", "Could not close relay source", opener::close)
            }
        }
    }
}

private fun findLanCastBindAddress(renderer: Inet4Address): Inet4Address? {
    if (!renderer.isSiteLocalAddress) return null
    return lanCastInterfaces()
        .filter { entry ->
            val address = entry.address as? Inet4Address ?: return@filter false
            address.isSiteLocalAddress && sameSubnet(address, renderer, entry.networkPrefixLength.toInt())
        }
        .maxByOrNull { it.networkPrefixLength }?.address as? Inet4Address
}

private fun sameSubnet(first: Inet4Address, second: Inet4Address, prefix: Int): Boolean {
    if (prefix !in 1..32) return false
    val left = first.address
    val right = second.address
    val whole = prefix / 8
    for (index in 0 until whole) if (left[index] != right[index]) return false
    val bits = prefix % 8
    if (bits == 0) return true
    val mask = 0xff shl (8 - bits)
    return ((left[whole].toInt() xor right[whole].toInt()) and mask) == 0
}
