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

        assertEquals(StartupSitePlan(SiteId.NHENTAI, false, SiteId.NHENTAI), startupSitePlan(settings, registeredSiteIds))
    }

    @Test
    fun `registered startup site overrides last active site`() {
        val settings = AppSettings(
            activeSiteId = SiteId.R34V,
            startupDefaultSiteId = SiteId.MANGACOPY,
        )

        assertEquals(
            StartupSitePlan(SiteId.MANGACOPY, true, SiteId.MANGACOPY),
            startupSitePlan(settings, registeredSiteIds),
        )
    }

    @Test
    fun `already active startup site does not cause redundant write`() {
        val settings = AppSettings(
            activeSiteId = SiteId.MANGACOPY,
            startupDefaultSiteId = SiteId.MANGACOPY,
        )

        assertEquals(StartupSitePlan(SiteId.MANGACOPY, false, SiteId.MANGACOPY), startupSitePlan(settings, registeredSiteIds))
    }

    @Test
    fun `unregistered startup site leaves active site unchanged`() {
        val settings = AppSettings(
            activeSiteId = SiteId.R34V,
            startupDefaultSiteId = SiteId.RETIRED_KBJ,
        )

        assertEquals(StartupSitePlan(SiteId.R34V, false, SiteId.R34V), startupSitePlan(settings, registeredSiteIds))
    }

    @Test
    fun `app settings default active site is hanime1`() {
        assertEquals(SiteId.HANIME1, AppSettings().activeSiteId)
    }

    @Test
    fun `retired vomic active site is replaced by registered fallback`() {
        val settings = AppSettings(activeSiteId = SiteId.RETIRED_VOMIC)

        assertEquals(StartupSitePlan(SiteId.R34V, true, null), startupSitePlan(settings, registeredSiteIds))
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
        assertEquals(StartupSitePlan(SiteId.R34V, true, null), startupSitePlan(settings, visibleIds))
    }

    @Test
    fun hiddenAndPrivateSitesDoNotLeakIntoPreconnect() {
        val settings = AppSettings(
            activeSiteId = SiteId.NHENTAI,
            startupDefaultSiteId = SiteId.R34V,
            hiddenSiteIds = setOf(SiteId.R34V),
        )
        assertEquals(StartupSitePlan(SiteId.NHENTAI, false, SiteId.NHENTAI), startupSitePlan(settings, registeredSiteIds))
        val private = settings.copy(incognitoSiteIds = setOf(SiteId.NHENTAI.value))
        assertEquals(StartupSitePlan(SiteId.NHENTAI, false, null), startupSitePlan(private, registeredSiteIds))
        assertNull(startupSitePlan(settings.copy(incognitoMode = true), registeredSiteIds).preconnect)
        val hidden = settings.copy(hiddenSiteIds = registeredSiteIds.toSet())
        assertEquals(StartupSitePlan(null, false, null), startupSitePlan(hidden, registeredSiteIds))
        assertEquals(StartupSitePlan(null, false, null), startupSitePlan(settings, emptyList()))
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
