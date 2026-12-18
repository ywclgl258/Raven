package com.raven.app.core.sitespi

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A frozen site (retired, yet its last implementation still ships in the base package) must stay
 * resolvable for existing records while it never joins browsing, search or host discovery.
 */
class FrozenSiteRegistryTest {

    private val frozenId = SiteId.RETIRED_COSERSLOVE

    private fun frozenPlugin() = object : SitePlugin {
        override val descriptor = SiteDescriptor(
            id = frozenId,
            displayName = "CosersLove",
            shortName = "Coser",
            primaryKind = MediaKind.PHOTO,
            supportedKinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO),
            defaultHost = "coserslove.com",
            capabilities = setOf(SiteCapability.FEED, SiteCapability.SEARCH),
            networkProfile = SiteNetworkProfile(mediaDomains = setOf("img.coserslove.com")),
        )
    }

    @Test
    fun `frozen site stays resolvable for records but is never browsable`() {
        val plugin = frozenPlugin()
        val registry = SiteRegistry(listOf(plugin))

        assertNull(registry.get(frozenId))
        assertEquals(plugin, registry.record(frozenId))
        assertEquals(plugin, registry.require(frozenId))
        assertTrue(registry.isRetired(frozenId))
        assertEquals(plugin.descriptor, registry.knownDescriptor(frozenId))

        assertTrue(registry.allPlugins().isEmpty())
        assertTrue(registry.allDescriptors().isEmpty())
        assertEquals(0, registry.size)
    }

    @Test
    fun `frozen site is invisible to host discovery and link resolution`() {
        val registry = SiteRegistry(listOf(frozenPlugin()))

        assertNull(registry.findForHost("coserslove.com"))
        assertNull(registry.findForRequestHost("coserslove.com"))
        assertNull(registry.findForMediaHost("img.coserslove.com"))
        assertFalse(registry.isRegisteredSiteHost("coserslove.com"))
        assertNull(registry.resolveLink("https://coserslove.com/album/7efee96a"))
        assertNull(registry.forRequest(null, "coserslove.com"))
    }

    @Test
    fun `frozen site only serves requests that carry its own identity`() {
        val plugin = frozenPlugin()
        val registry = SiteRegistry(listOf(plugin))

        assertEquals(plugin, registry.forRequest(frozenId, "coserslove.com"))
    }
}
