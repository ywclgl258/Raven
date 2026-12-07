package com.raven.app

import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.designsystem.component.RavenTopDestination
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.feature.settings.LauncherAppearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenShellIntegrationTest {

    @Test
    fun biometricPromptTitleNeverLeaksBrandNameInDefaultOrDisguisedMode() {
        val defaultTitle = resolveBiometricPromptTitle(LauncherAppearance.Alias.DEFAULT, "Raven")
        assertEquals("验证身份以继续", defaultTitle)
        assertFalse(defaultTitle.contains("Raven", ignoreCase = true))
        assertFalse(defaultTitle.contains("渡鸦"))

        val calcTitle = resolveBiometricPromptTitle(LauncherAppearance.Alias.CALCULATOR, "计算器")
        assertEquals("解锁 计算器", calcTitle)
        assertFalse(calcTitle.contains("Raven", ignoreCase = true))

        val notesFallback = resolveBiometricPromptTitle(LauncherAppearance.Alias.NOTES, "   ")
        assertEquals("验证身份以继续", notesFallback)

        val leakedLabelGuard = resolveBiometricPromptTitle(LauncherAppearance.Alias.READER, "Raven Reader")
        assertEquals("验证身份以继续", leakedLabelGuard)
    }

    @Test
    fun readerWindowHostControllerPreventsOutgoingReaderFromClobberingIncomingReader() {
        var systemBarsVisible = true
        var brightness = -1f
        var keepScreenOn = false
        var volumeHandler: ((Boolean, Boolean) -> Boolean)? = null

        val controller = ReaderWindowHostController(
            applySystemBarsVisible = { systemBarsVisible = it },
            applyReaderBrightness = { brightness = it },
            applyKeepScreenOn = { keepScreenOn = it },
            applyVolumeKeyHandler = { volumeHandler = it },
        )

        val handlerA: (Boolean, Boolean) -> Boolean = { _, _ -> true }
        val handlerB: (Boolean, Boolean) -> Boolean = { _, _ -> false }

        val sessionA = controller.acquireSession("reader-A")
        sessionA.setSystemBarsVisible(false)
        sessionA.setReaderBrightness(0.35f)
        sessionA.setKeepScreenOn(true)
        sessionA.registerVolumeKeyHandler(handlerA)
        assertEquals("reader-A", controller.currentOwnerToken())
        assertFalse(systemBarsVisible)
        assertEquals(0.35f, brightness, 0.0001f)
        assertTrue(keepScreenOn)
        assertSame(handlerA, volumeHandler)

        // Incoming Reader B acquires ownership before outgoing Reader A runs onDispose
        val sessionB = controller.acquireSession("reader-B")
        sessionB.setSystemBarsVisible(false)
        sessionB.setReaderBrightness(0.8f)
        sessionB.setKeepScreenOn(true)
        sessionB.registerVolumeKeyHandler(handlerB)

        // Outgoing Reader A disposes and emits late mutations — all must be ignored
        sessionA.setSystemBarsVisible(true)
        sessionA.setReaderBrightness(-1f)
        sessionA.setKeepScreenOn(false)
        sessionA.registerVolumeKeyHandler(null)
        sessionA.release()

        assertEquals("reader-B", controller.currentOwnerToken())
        assertFalse(systemBarsVisible)
        assertEquals(0.8f, brightness, 0.0001f)
        assertTrue(keepScreenOn)
        assertSame(handlerB, volumeHandler)

        // Only when active owner B releases are host window defaults restored
        sessionB.release()
        assertNull(controller.currentOwnerToken())
        assertTrue(systemBarsVisible)
        assertEquals(-1f, brightness, 0.0001f)
        assertFalse(keepScreenOn)
        assertNull(volumeHandler)
    }

    @Test
    fun topLevelDestinationAndTabIndexMatchStrictlyForPureTopLevelRoutesOnly() {
        assertEquals(RavenTopDestination.HOME, resolveTopLevelDestination(RavenRoute.Home))
        assertEquals(0, topLevelTabIndexForRoute(RavenRoute.Home))

        assertEquals(RavenTopDestination.EXPLORE, resolveTopLevelDestination(RavenRoute.Explore))
        assertEquals(1, topLevelTabIndexForRoute(RavenRoute.Explore))

        assertEquals(RavenTopDestination.SEARCH, resolveTopLevelDestination(RavenRoute.Search()))
        assertEquals(2, topLevelTabIndexForRoute(RavenRoute.Search()))

        assertEquals(RavenTopDestination.LIBRARY, resolveTopLevelDestination(RavenRoute.Library()))
        assertEquals(3, topLevelTabIndexForRoute(RavenRoute.Library()))

        assertEquals(RavenTopDestination.PROFILE, resolveTopLevelDestination(RavenRoute.Profile))
        assertEquals(4, topLevelTabIndexForRoute(RavenRoute.Profile))

        // Parameterized Search routes pushed from detail/site screens are sub-pages
        val subRoutes = listOf(
            RavenRoute.Search(initialQuery = "demo"),
            RavenRoute.Search(crossSite = true),
            RavenRoute.Search(sourceSiteId = SiteId.R34V.value),
            RavenRoute.Search(initialMediaKind = MediaKind.VIDEO.name),
            RavenRoute.Library(siteId = SiteId.NHENTAI.value),
            RavenRoute.Library(initialTab = "downloads"),
            RavenRoute.Downloads(),
            RavenRoute.Downloads(siteId = SiteId.HANIME1.value),
            RavenRoute.Favorites(),
            RavenRoute.Favorites(siteId = SiteId.EXHENTAI.value),
            RavenRoute.LocalLibrary,
            RavenRoute.ImageFavorites,
            RavenRoute.Settings(),
            RavenRoute.GalleryDetail(siteId = SiteId.NHENTAI.value, mediaId = "1", url = "https://nhentai.net/g/1/"),
        )
        for (route in subRoutes) {
            assertNull("Expected no top-level destination for $route", resolveTopLevelDestination(route))
            assertNull("Expected no tab index for $route", topLevelTabIndexForRoute(route))
        }
    }

    @Test
    fun backgroundMaintenanceSkipsNetworkSyncDuringIncognitoMode() {
        val normal = planBackgroundMaintenance(
            AppSettings(backgroundSubscriptionSync = true, incognitoMode = false),
        )
        assertTrue(normal.runSubscriptionSync)
        assertTrue(normal.runWebDavSync)
        assertTrue(normal.runLocalCleanup)

        val incognito = planBackgroundMaintenance(
            AppSettings(backgroundSubscriptionSync = true, incognitoMode = true),
        )
        assertFalse(incognito.runSubscriptionSync)
        assertFalse(incognito.runWebDavSync)
        assertTrue(incognito.runLocalCleanup)

        val syncDisabled = planBackgroundMaintenance(
            AppSettings(backgroundSubscriptionSync = false, incognitoMode = false),
        )
        assertFalse(syncDisabled.runSubscriptionSync)
        assertTrue(syncDisabled.runWebDavSync)
        assertTrue(syncDisabled.runLocalCleanup)

        val missingSettings = planBackgroundMaintenance(null)
        assertFalse(missingSettings.runSubscriptionSync)
        assertFalse(missingSettings.runWebDavSync)
        assertTrue(missingSettings.runLocalCleanup)
    }

    @Test
    fun immersiveReaderHidesIncognitoStripAndAudioMiniBarWithoutAffectingRegularRoutes() {
        assertFalse(shouldShowIncognitoStrip(isIncognito = true, immersive = true))
        assertTrue(shouldShowIncognitoStrip(isIncognito = true, immersive = false))
        assertFalse(shouldShowIncognitoStrip(isIncognito = false, immersive = false))

        assertFalse(shouldShowAudioMiniBar(immersive = true, isAudioWork = false))
        assertFalse(shouldShowAudioMiniBar(immersive = false, isAudioWork = true))
        assertTrue(shouldShowAudioMiniBar(immersive = false, isAudioWork = false))
    }

    @Test
    fun topDestinationSelectionPlansReselectPopToRootAndTabSwitchAccurately() {
        assertEquals(
            TopDestinationAction.RESELECT_ROOT,
            planTopDestinationSelection(
                target = RavenTopDestination.LIBRARY,
                activeTopDestination = RavenTopDestination.LIBRARY,
                owningTopDestination = RavenTopDestination.LIBRARY,
            ),
        )
        assertEquals(
            TopDestinationAction.POP_TO_ROOT,
            planTopDestinationSelection(
                target = RavenTopDestination.EXPLORE,
                activeTopDestination = null,
                owningTopDestination = RavenTopDestination.EXPLORE,
            ),
        )
        assertEquals(
            TopDestinationAction.SWITCH_TAB,
            planTopDestinationSelection(
                target = RavenTopDestination.HOME,
                activeTopDestination = null,
                owningTopDestination = RavenTopDestination.EXPLORE,
            ),
        )
        assertEquals(
            TopDestinationAction.SWITCH_TAB,
            planTopDestinationSelection(
                target = RavenTopDestination.SEARCH,
                activeTopDestination = RavenTopDestination.HOME,
                owningTopDestination = RavenTopDestination.HOME,
            ),
        )
    }

    @Test
    fun librarySubpageTitlesMatchNonTopLevelDestinations() {
        assertEquals("离线下载", librarySubpageTitleForInitialTab("downloads"))
        assertEquals("全部收藏", librarySubpageTitleForInitialTab("favorites"))
        assertEquals("本地导入", librarySubpageTitleForInitialTab("local"))
        assertEquals("单图收藏", librarySubpageTitleForInitialTab("images"))
        assertEquals("片单", librarySubpageTitleForInitialTab("shelves"))
        assertEquals("收藏", librarySubpageTitleForInitialTab(null))
    }
}
