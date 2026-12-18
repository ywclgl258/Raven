package com.raven.app

import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupDefaultSiteTest {

    private val registeredSiteIds = listOf(SiteId.R34V, SiteId.MANGACOPY, SiteId.NHENTAI)

    @Test
    fun `remember last used does not override active site`() {
        val settings = AppSettings(activeSiteId = SiteId.NHENTAI)

        assertNull(resolveStartupDefaultSite(settings, registeredSiteIds))
    }

    @Test
    fun `registered startup site overrides last active site`() {
        val settings = AppSettings(
            activeSiteId = SiteId.R34V,
            startupDefaultSiteId = SiteId.MANGACOPY,
        )

        assertEquals(
            SiteId.MANGACOPY,
            resolveStartupDefaultSite(settings, registeredSiteIds),
        )
    }

    @Test
    fun `already active startup site does not cause redundant write`() {
        val settings = AppSettings(
            activeSiteId = SiteId.MANGACOPY,
            startupDefaultSiteId = SiteId.MANGACOPY,
        )

        assertNull(resolveStartupDefaultSite(settings, registeredSiteIds))
    }

    @Test
    fun `unregistered startup site leaves active site unchanged`() {
        val settings = AppSettings(
            activeSiteId = SiteId.R34V,
            startupDefaultSiteId = SiteId.RETIRED_KBJ,
        )

        assertNull(resolveStartupDefaultSite(settings, registeredSiteIds))
    }

    @Test
    fun `app settings default active site is hanime1`() {
        assertEquals(SiteId.HANIME1, AppSettings().activeSiteId)
    }

    @Test
    fun `retired vomic active site is replaced by registered fallback`() {
        val settings = AppSettings(activeSiteId = SiteId.RETIRED_VOMIC)

        assertNull(resolveStartupDefaultSite(settings, registeredSiteIds))
        assertTrue(settings.activeSiteId !in registeredSiteIds)
    }

    @Test
    fun `frozen site never becomes the startup or active site`() {
        val frozen = SiteId.RETIRED_COSERSLOVE
        val registry = SiteRegistry(
            listOf(
                stubSitePlugin(SiteId.R34V),
                stubSitePlugin(frozen),
            ),
        )
        val visibleIds = registry.allPlugins().map { it.id }

        assertTrue(frozen !in visibleIds)
        val settings = AppSettings(activeSiteId = frozen, startupDefaultSiteId = frozen)
        assertNull(resolveStartupDefaultSite(settings, visibleIds))
    }

    private fun stubSitePlugin(id: SiteId): SitePlugin = object : SitePlugin {
        override val descriptor = SiteDescriptor(
            id = id,
            displayName = id.value,
            primaryKind = MediaKind.VIDEO,
            defaultHost = "${id.value}.example",
        )
    }
}
