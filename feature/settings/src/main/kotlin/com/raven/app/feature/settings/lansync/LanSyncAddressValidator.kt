package com.raven.app.feature.settings.lansync

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

object LanSyncAddressValidator {

    fun isAllowedLanIpv4(host: String, allowLoopback: Boolean = false): Boolean {
        val normalized = host.trim()
        val parts = normalized.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { part ->
            if (part.length !in 1..3 || part.any { it !in '0'..'9' }) return false
            if (part.length > 1 && part.startsWith('0')) return false
            part.toInt()
        }
        if (octets.any { it !in 0..255 }) return false
        val a = octets[0]
        val b = octets[1]
        if (allowLoopback && normalized == "127.0.0.1") return true
        return when {
            a == 10 -> true
            a == 172 && b in 16..31 -> true
            a == 192 && b == 168 -> true
            else -> false
        }
    }

    fun parseManualEndpoint(
        raw: String,
        defaultPort: Int = LanSyncConstants.DEFAULT_TCP_PORT,
        allowLoopback: Boolean = false,
    ): Pair<String, Int>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.contains("://") || trimmed.any { it.isWhitespace() }) {
            return null
        }
        val colonIndex = trimmed.indexOf(':')
        val host: String
        val port: Int
        if (colonIndex < 0) {
            host = trimmed
            port = defaultPort
        } else {
            if (trimmed.indexOf(':', colonIndex + 1) >= 0) return null
            host = trimmed.substring(0, colonIndex).trim()
            val parsedPort = trimmed.substring(colonIndex + 1).trim().toIntOrNull() ?: return null
            if (parsedPort !in 1024..65535) return null
            port = parsedPort
        }
        if (!isAllowedLanIpv4(host, allowLoopback)) return null
        return host to port
    }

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
