package com.raven.app.feature.settings.auth

import android.net.ProxyInfo
import android.net.Uri
import java.net.InetSocketAddress
import java.net.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SiteAuthProxyTest {
    @Test
    fun staticProxyAppliesToAllFramesAndPreservesExclusionsWithoutDirectFallback() {
        val exclusions = listOf("localhost", "*.local")
        val proxy = ProxyInfo.buildDirectProxy("127.0.0.1", 8888, exclusions)
        val config = requireNotNull(proxy.staticWebProxy())
        assertEquals(listOf("http://127.0.0.1:8888"), config.proxyRules.map { it.url })
        assertEquals(exclusions, config.bypassRules)
        assertEquals("http://[::1]:8080", ProxyInfo.buildDirectProxy("::1", 8080).staticWebProxy()?.proxyRules?.single()?.url)
    }

    @Test
    fun pacIsResolvedByTheSystemForEachOrigin() {
        val proxy = ProxyInfo.buildPacProxy(Uri.parse("https://proxy.example/proxy.pac"))
        assertNull(proxy.staticWebProxy())
    }

    @Test
    fun resolvesLinkProxySelectorHttpSocksAndVpnLabels() {
        val link = ProxyInfo.buildDirectProxy("127.0.0.1", 7890)
        val fromLink = resolveSystemWebProxy(defaultProxy = null, linkProxy = link, selectorProxy = null, vpnActive = false)
        assertEquals(listOf("http://127.0.0.1:7890"), fromLink.config?.proxyRules?.map { it.url })
        assertEquals("系统代理 127.0.0.1:7890", fromLink.label)

        val httpSelector = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", 8080))
        val fromHttp = resolveSystemWebProxy(defaultProxy = null, linkProxy = null, selectorProxy = httpSelector, vpnActive = false)
        assertEquals(listOf("http://127.0.0.1:8080"), fromHttp.config?.proxyRules?.map { it.url })
        assertEquals("系统代理 127.0.0.1:8080", fromHttp.label)

        val socksSelector = Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("::1", 1080))
        val fromSocks = resolveSystemWebProxy(defaultProxy = null, linkProxy = null, selectorProxy = socksSelector, vpnActive = true)
        assertEquals(listOf("socks5://[::1]:1080"), fromSocks.config?.proxyRules?.map { it.url })
        assertEquals("系统 SOCKS ::1:1080", fromSocks.label)

        val vpnOnly = resolveSystemWebProxy(defaultProxy = null, linkProxy = null, selectorProxy = Proxy.NO_PROXY, vpnActive = true)
        assertNull(vpnOnly.config)
        assertEquals("系统 VPN", vpnOnly.label)

        val plain = resolveSystemWebProxy(defaultProxy = null, linkProxy = null, selectorProxy = null, vpnActive = false)
        assertNull(plain.config)
        assertEquals("系统网络", plain.label)
    }

    @Test
    fun systemProxyPropertiesApplyHttpAndSocksAndRestorePreviousValues() {
        val before = SystemProxyProperties.MANAGED_KEYS.associateWith { System.getProperty(it) }
        try {
            SystemProxyProperties.apply("http", "127.0.0.1", 7897)
            assertEquals("true", System.getProperty("proxySet"))
            assertEquals("127.0.0.1", System.getProperty("proxyHost"))
            assertEquals("7897", System.getProperty("proxyPort"))
            assertEquals("127.0.0.1", System.getProperty("http.proxyHost"))
            assertEquals("7897", System.getProperty("https.proxyPort"))
            assertNull(System.getProperty("socksProxyHost"))

            SystemProxyProperties.apply("socks5", "127.0.0.1", 1080)
            assertEquals("127.0.0.1", System.getProperty("socksProxyHost"))
            assertEquals("1080", System.getProperty("socksProxyPort"))
            assertNull(System.getProperty("http.proxyHost"))
            assertNull(System.getProperty("https.proxyHost"))

            SystemProxyProperties.restore()
            before.forEach { (key, expected) ->
                assertEquals("Expected restored value for $key", expected, System.getProperty(key))
            }
        } finally {
            SystemProxyProperties.restore()
            before.forEach { (key, expected) ->
                if (expected == null) System.clearProperty(key) else System.setProperty(key, expected)
            }
        }
    }
}
