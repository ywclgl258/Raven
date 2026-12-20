package com.raven.app.core.sitespi

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import org.junit.Assert.assertEquals
import org.junit.Test

/** The host index must answer exactly like the linear descriptor scan it replaced. */
class SiteHostIndexTest {
    private fun plugin(id: String, host: String, mirrors: List<String> = emptyList(), api: Set<String> = emptySet(), media: Set<String> = emptySet()) =
        object : SitePlugin {
            override val descriptor = SiteDescriptor(
                id = SiteId(id), displayName = id, primaryKind = MediaKind.VIDEO, defaultHost = host, mirrorHosts = mirrors,
                networkProfile = SiteNetworkProfile(apiHosts = api, mediaDomains = media),
            )
        }

    private val plugins = listOf(
        plugin("alpha", "www.alpha.example", mirrors = listOf(" Alpha.Mirror "), api = setOf("API.alpha.example"), media = setOf("cdn.example")),
        plugin("beta", "beta.example", api = setOf("api.alpha.example"), media = setOf("img.cdn.example", "beta-media.net")),
        plugin("gamma", "alpha.example", media = setOf("beta-media.net", "")),
    )

    private val hosts = listOf(
        "alpha.example", "www.alpha.example", "WWW.ALPHA.EXAMPLE ", "alpha.mirror", "www.alpha.mirror",
        "api.alpha.example", "beta.example", "www.beta.example", "cdn.example", "img.cdn.example", "x.img.cdn.example",
        "beta-media.net", "s1.beta-media.net", "unknown.example", "", " ", "trailing.dot.",
    )

    @Test
    fun matchesLinearScanForEveryLookup() {
        val registry = SiteRegistry(plugins)
        for (host in hosts) {
            assertEquals("site $host", plugins.firstOrNull { it.descriptor.matchesHost(host) }, registry.findForHost(host))
            assertEquals("request $host", plugins.firstOrNull { it.descriptor.matchesRequestHost(host) }, registry.findForRequestHost(host))
            val media = plugins.firstOrNull { it.descriptor.matchesRequestHost(host) }
                ?: plugins.firstOrNull { it.descriptor.matchesMediaHost(host) }
            assertEquals("media $host", media, registry.findForMediaHost(host))
        }
    }

    @Test
    fun groupsDescriptorsByAccount() {
        val registry = SiteRegistry(plugins)
        assertEquals(listOf(plugins[1].descriptor), registry.accountDescriptors(SiteId("beta")))
        assertEquals(emptyList<SiteDescriptor>(), registry.accountDescriptors(SiteId("missing")))
    }
}
