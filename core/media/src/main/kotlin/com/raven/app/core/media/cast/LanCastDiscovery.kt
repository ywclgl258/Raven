package com.raven.app.core.media.cast

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URI
import java.net.URISyntaxException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Android selects the LAN interface. Rust pins description and control URLs to the SSDP sender. */
internal object LanCastDiscovery {
    suspend fun findLocations(timeoutMs: Long): Set<String> {
        val entry = lanCastInterfaces().firstOrNull {
            it.address is Inet4Address && it.address.isSiteLocalAddress && it.networkPrefixLength.toInt() in 1..32
        } ?: return emptySet()
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val urls = RustParsers.request(827, {
            text(requireNotNull(entry.address.hostAddress))
            int(entry.networkPrefixLength.toInt())
            int(timeoutMs.coerceIn(500L, 5_000L).toInt())
        }) {
            val size = count(4)
            buildSet<String> { repeat(size) { add(text()) } }
        }
        ctx.ensureActive()
        if (urls == null) throw IOException("无法搜索局域网投屏设备")
        return urls
    }

    fun buildSearchPayload(): String = checkNotNull(RustParsers.request(828, { int(1) }) { text() })

    fun parseLocation(rawResponse: String): String? = RustParsers.request(829, {
        text(rawResponse)
        text("")
    }) { text() }

    fun isRfc1918Ipv4(host: String): Boolean = RustParsers.request(831, {
        int(0)
        text(host.trim())
    }) { flag() } == true

    fun isAllowedLanUrl(rawUrl: String): Boolean = RustParsers.request(831, {
        int(1)
        text(rawUrl)
    }) { flag() } == true

    fun parseDescription(xml: String, locationUrl: String): LanCastDevice? = RustParsers.request(830, {
        text(xml)
        text(locationUrl)
    }) { LanCastDevice(text(), text(), text(), locationUrl, text()) }
}

internal fun lanCastInterfaces() = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
    .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
    .flatMap { it.interfaceAddresses }

internal fun parseLanCastUri(rawUrl: String): URI? = try {
    URI(rawUrl.trim())
} catch (_: URISyntaxException) {
    RavenLog.d("LanCast", "Ignored malformed device URI")
    null
}
