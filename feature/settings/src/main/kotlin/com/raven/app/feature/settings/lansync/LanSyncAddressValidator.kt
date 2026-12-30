package com.raven.app.feature.settings.lansync

import com.raven.app.core.common.RustParsers
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

object LanSyncAddressValidator {

    private class ParsedEndpointResult(val endpoint: Pair<String, Int>?)

    fun isAllowedLanIpv4(host: String, allowLoopback: Boolean = false): Boolean =
        checkNotNull(
            RustParsers.request(781, {
                text("IS_LAN_IPV4")
                text(host)
                flag(allowLoopback)
            }) { flag() },
        ) { "Rust LAN IPv4 validation (op 781) unavailable" }

    fun parseManualEndpoint(
        raw: String,
        defaultPort: Int = LanSyncConstants.DEFAULT_TCP_PORT,
        allowLoopback: Boolean = false,
    ): Pair<String, Int>? = checkNotNull(
        RustParsers.request(781, {
            text("PARSE_MANUAL_ENDPOINT")
            text(raw)
            int(defaultPort)
            flag(allowLoopback)
        }) {
            ParsedEndpointResult(
                if (flag()) text() to int() else null,
            )
        },
    ) { "Rust LAN endpoint parser (op 781) unavailable" }.endpoint

    fun enumerateLocalLanIpv4Addresses(): List<String> = runCatching {
        val result = LinkedHashSet<String>()
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!iface.isUp || iface.isLoopback || iface.isPointToPoint) continue
            val addresses = iface.inetAddresses
            while (addresses.hasMoreElements()) {
                val addr = addresses.nextElement()
                if (addr is Inet4Address) {
                    val host = addr.hostAddress.orEmpty()
                    if (isAllowedLanIpv4(host)) {
                        result.add(host)
                    }
                }
            }
        }
        result.toList()
    }.getOrDefault(emptyList())

    fun enumerateBroadcastAddresses(): List<InetAddress> = runCatching {
        val result = LinkedHashMap<String, InetAddress>()
        val interfaces = NetworkInterface.getNetworkInterfaces()
        while (interfaces != null && interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!iface.isUp || iface.isLoopback || iface.isPointToPoint) continue
            for (ifaceAddr in iface.interfaceAddresses) {
                val broadcast = ifaceAddr.broadcast ?: continue
                if (broadcast is Inet4Address) {
                    val key = broadcast.hostAddress.orEmpty()
                    if (key.isNotBlank()) {
                        result[key] = broadcast
                    }
                }
            }
        }
        val globalBroadcast = InetAddress.getByName("255.255.255.255")
        result["255.255.255.255"] = globalBroadcast
        result.values.toList()
    }.getOrDefault(emptyList())
}
