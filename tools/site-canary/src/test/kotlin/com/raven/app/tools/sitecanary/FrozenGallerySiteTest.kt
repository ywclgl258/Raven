package com.raven.app.tools.sitecanary

import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The retired CoserLove plugin ships frozen inside the base package: it keeps rendering existing
 * records but never joins the active site list, the switcher or cross-site search.
 */
class FrozenGallerySiteTest {

    private val frozenId = SiteId.RETIRED_COSERSLOVE

    private val registry = productionRegistry(object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): Nothing = error("Metadata must not fetch pages")
    })

    @Test
    fun `Cospie records remain playable without exposing the site in discovery`() {
        assertEquals(SiteId.ALL_LIVE + SiteId.FROZEN, registry.builtIns.map { it.id })
        val plugin = requireNotNull(registry.record(SiteId.COSPIE))
        assertNotNull(plugin.videoSource)
        assertNull(registry.get(SiteId.COSPIE))
        assertNull(registry.findForHost("cospie.xyz"))
        assertNull(registry.findForRequestHost("www.cospie.xyz"))
        assertNull(registry.findForMediaHost("cospie.xyz"))
        assertNull(registry.resolveLink("https://cospie.xyz/"))
        assertNull(registry.forRequest(null, "cospie.xyz"))
        assertEquals(plugin, registry.forRequest(SiteId.COSPIE, "cospie.xyz"))
    }

    @Test
    fun `frozen plugin ships in the base package but is not an active site`() {
        assertTrue(registry.builtIns.map { it.id }.contains(frozenId))
        assertTrue(SiteId.ALL_LIVE.none { it == frozenId })
        assertEquals(SiteId.ALL_LIVE, registry.allPlugins().map { it.id })
        assertTrue(registry.allDescriptors().map { it.id }.none { it == frozenId })

        assertNull(registry.get(frozenId))
        assertNotNull(registry.record(frozenId))
        assertNull(registry.findForHost("coserslove.com"))
        assertNull(registry.resolveLink("https://coserslove.com/album/7efee96a"))
    }

    @Test
    fun `frozen plugin keeps the capabilities needed to render existing records`() {
        val plugin = requireNotNull(registry.record(frozenId))
        assertEquals("CosersLove", plugin.descriptor.displayName)
        assertEquals("coserslove.com", plugin.descriptor.defaultHost)
        assertNotNull(plugin.gallerySource)
        assertNotNull(plugin.videoSource)
        assertEquals(plugin.descriptor.hasCapability(SiteCapability.SEARCH), plugin.searchSource != null)
    }
}
