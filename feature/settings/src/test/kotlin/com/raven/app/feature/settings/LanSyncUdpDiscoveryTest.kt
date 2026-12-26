package com.raven.app.feature.settings

import com.raven.app.feature.settings.lansync.LanSyncBeacon
import com.raven.app.feature.settings.lansync.LanUdpBinding
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class LanSyncUdpDiscoveryTest {
    private val local = LanSyncBeacon(deviceId = "tablet", deviceName = "渡鸦", tcpPort = 45874)
    private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    @Test
    fun nativeDiscoveryAcceptsKotlinBeaconsAndReleasesTheLoopbackPort() {
        val peer = local.copy(deviceId = "phone", deviceName = "   ", appVersion = " 1.2 ")
        val binding = LanUdpBinding.bind(local, loopback = true)
        binding.use {
            DatagramSocket(0, loopback).use { socket ->
                fun send(beacon: LanSyncBeacon) {
                    val bytes = beacon.encode()
                    socket.send(DatagramPacket(bytes, bytes.size, loopback, binding.localPort))
                }
                send(local)
                send(peer.copy(version = 1))
                send(peer.copy(tcpPort = 80))
                send(peer.copy(kind = LanSyncBeacon.KIND_PROBE))
                send(peer)
                val expected = LanSyncBeacon.decode(peer.encode(), peer.encode().size)
                val result = requireNotNull(binding.poll())
                assertEquals("127.0.0.1", result.host)
                assertEquals(expected, result.beacon)
                socket.soTimeout = 1_000
                val packet = DatagramPacket(ByteArray(LanSyncBeacon.MAX_BEACON_BYTES), LanSyncBeacon.MAX_BEACON_BYTES)
                socket.receive(packet)
                assertEquals(local, LanSyncBeacon.decode(packet.data, packet.length))
                assertNull(binding.poll())
            }
        }
        binding.close()
        assertThrows(IOException::class.java) { binding.poll() }
        DatagramSocket(binding.localPort, loopback).use { assertEquals(binding.localPort, it.localPort) }
    }

    @Test
    fun nativeDiscoveryRejectsInvalidLocalIdentity() {
        assertThrows(IOException::class.java) {
            LanUdpBinding.bind(local.copy(deviceId = "bad id"), loopback = true).close()
        }
    }
}
