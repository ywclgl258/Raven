package com.raven.app.feature.settings.auth

import android.net.ProxyInfo
import android.net.Uri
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
}
