package com.raven.app.core.network

import java.io.IOException
import java.net.InetAddress
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DohDnsTest {

    @Test
    fun parsesDohJsonWithIpv4BeforeIpv6AndSkipsCnameOrMalformedEntries() {
        val payload = """
            {
              "Status": 0,
              "Answer": [
                {"name": "example.com.", "type": 5, "data": "alias.example.net."},
                {"name": "example.com.", "type": 28, "data": "2606:4700:4700::1111"},
                {"name": "example.com.", "type": 1, "data": "104.21.43.14"},
                {"name": "example.com.", "type": 1, "data": "not-an-ip"},
                {"name": "example.com.", "type": 1, "data": "172.67.215.214"}
              ]
            }
        """.trimIndent()
        val parsed = parseDohJsonAddresses(payload).map { it.hostAddress }
        assertEquals(listOf("104.21.43.14", "172.67.215.214", "2606:4700:4700:0:0:0:0:1111"), parsed)
        assertTrue(parseDohJsonAddresses("invalid").isEmpty())
    }

    @Test
    fun bypassesLocalHostsAndLiteralsAndFallsBackToSystemDnsOnFailure() {
        assertTrue(shouldBypassDoh("localhost"))
        assertTrue(shouldBypassDoh("nas.local"))
        assertTrue(shouldBypassDoh("127.0.0.1"))
        assertTrue(shouldBypassDoh("::1"))
        assertFalse(shouldBypassDoh("hanime1.me"))

        val systemIp = InetAddress.getByName("198.51.100.1")
        val dohIp = "203.0.113.10"
        val systemDns = Dns { listOf(systemIp) }
        var shouldFail = false
        var changedCount = 0
        val doh = ConfigurableDohDns(
            systemDelegate = systemDns,
            onPresetChanged = { changedCount++ },
            clockMs = { 100L },
            fetcher = { _, _ ->
                if (shouldFail) throw IOException("doh unreachable")
                """{"Answer":[{"type":1,"data":"$dohIp"}]}"""
            },
        )

        assertEquals(listOf(systemIp), doh.lookup("hanime1.me"))
        doh.setPreset(DohPreset.CLOUDFLARE)
        assertEquals(1, changedCount)
        assertEquals(listOf(dohIp), doh.lookup("hanime1.me").map { it.hostAddress })
        assertEquals(listOf(systemIp), doh.lookup("router.local"))

        shouldFail = true
        assertEquals(listOf(systemIp), doh.lookup("hanime1.me"))
        val probeFailure = doh.probe("hanime1.me", DohPreset.CLOUDFLARE)
        assertNotNull(probeFailure.error)
        assertTrue(probeFailure.addresses.isEmpty())

        shouldFail = false
        val probeOk = doh.probe("hanime1.me", DohPreset.CLOUDFLARE)
        assertNull(probeOk.error)
        assertEquals(listOf(dohIp), probeOk.addresses)
    }
}
