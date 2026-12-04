package com.raven.app.core.media.cast

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.cast.LanCastManager.Companion.AV_TRANSPORT_SERVICE
import com.raven.app.core.media.cast.LanCastManager.Companion.SSDP_MULTICAST_ADDR
import com.raven.app.core.media.cast.LanCastManager.Companion.SSDP_PORT
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Discovers renderers on RFC1918 IPv4 networks and validates both description and control URLs. */
internal object LanCastDiscovery {
    private val locationHeader = Regex("(?im)^LOCATION:\\s*(https?://\\S+)\\s*$")
    private val friendlyName = Regex("(?is)<friendlyName>\\s*([^<]+?)\\s*</friendlyName>")
    private val udn = Regex("(?is)<UDN>\\s*([^<]+?)\\s*</UDN>")
    private val serviceBlock = Regex("(?is)<service>\\s*.*?</service>")
    private val controlUrl = Regex("(?is)<controlURL>\\s*([^<]+?)\\s*</controlURL>")

    suspend fun findLocations(timeoutMs: Long): Set<String> {
        val ctx = currentCoroutineContext()
        val locations = LinkedHashSet<String>()
        val probe = buildSearchPayload().toByteArray(Charsets.US_ASCII)
        val group = InetAddress.getByName(SSDP_MULTICAST_ADDR)
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMs.coerceIn(500L, 5_000L).toInt()
            socket.send(DatagramPacket(probe, probe.size, group, SSDP_PORT))
            val deadline = System.currentTimeMillis() + socket.soTimeout
            val recvBuf = ByteArray(8 * 1024)
            while (System.currentTimeMillis() < deadline) {
                ctx.ensureActive()
                val packet = DatagramPacket(recvBuf, recvBuf.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    break
                } catch (error: IOException) {
                    RavenLog.w("LanCast", "Could not receive SSDP response", error)
                    break
                }
                if (!isRfc1918Ipv4(packet.address?.hostAddress.orEmpty())) continue
                val raw = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                val location = parseLocation(raw)
                if (location != null && isAllowedLanUrl(location)) locations += location
            }
        }
        return locations
    }

    fun buildSearchPayload(): String = buildString {
        append("M-SEARCH * HTTP/1.1\r\n")
        append("HOST: $SSDP_MULTICAST_ADDR:$SSDP_PORT\r\n")
        append("MAN: \"ssdp:discover\"\r\n")
        append("MX: 2\r\n")
        append("ST: $AV_TRANSPORT_SERVICE\r\n")
        append("\r\n")
    }

    fun parseLocation(rawResponse: String): String? =
        locationHeader.find(rawResponse)?.groupValues?.getOrNull(1)?.trim()

    fun isRfc1918Ipv4(host: String): Boolean {
        val parts = host.trim().split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        val a = octets[0]
        val b = octets[1]
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
    }

    fun isAllowedLanUrl(rawUrl: String): Boolean = parseLanCastUri(rawUrl)?.let(::isAllowedLanUri) == true

    private fun isAllowedLanUri(uri: URI): Boolean {
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host ?: return false
        return (scheme == "http" || scheme == "https") && isRfc1918Ipv4(host)
    }

    fun parseDescription(xml: String, locationUrl: String): LanCastDevice? {
        val location = parseLanCastUri(locationUrl)?.takeIf(::isAllowedLanUri) ?: return null
        val service = serviceBlock.findAll(xml).map { it.value }
            .firstOrNull { it.contains("AVTransport", ignoreCase = true) } ?: return null
        val relControl = controlUrl.find(service)?.groupValues?.getOrNull(1)?.trim() ?: return null
        val control = try {
            location.resolve(relControl)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (!isAllowedLanUri(control)) return null

        val host = location.host.orEmpty()
        val name = unescapeXml(friendlyName.find(xml)?.groupValues?.getOrNull(1)?.trim().orEmpty()).ifBlank { host }
        val resolvedControl = control.toString()
        val id = udn.find(xml)?.groupValues?.getOrNull(1)?.trim().orEmpty().ifBlank { resolvedControl }
        return LanCastDevice(id, name, resolvedControl, locationUrl, host)
    }

    private fun unescapeXml(raw: String): String = raw
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")
}

internal fun parseLanCastUri(rawUrl: String): URI? = try {
    URI(rawUrl.trim())
} catch (_: URISyntaxException) {
    null
}
