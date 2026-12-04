package com.raven.app

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.feature.player.PlayerLaunchArgs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext

class VideoLookupBackStackAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test fun tagBackRestoresVideoThenHome() = checkLookup(null, "TAG")

    @Test fun authorBackRestoresVideoThenOriginalSearch() = checkLookup(RavenRoute.Search("original"), "AUTHOR")

    private fun checkLookup(origin: RavenRoute.Search?, scope: String) {
        val detail = RavenRoute.VideoDetail(SiteId.HANIME1.value, "42", "/watch?v=42", positionMs = 1234L)
        val results = RavenRoute.SiteFeed(detail.siteId, query = "lookup", scope = scope)
        val pending = mutableStateOf<RavenRoute?>(null)
        val access = GlobalContext.get().get<PrivateLibraryAccess>()
        val visibility = access.observe()
        val launches = mutableListOf<PlayerLaunchArgs>()
        lateinit var nav: NavHostController
        compose.setContent {
            nav = rememberNavController()
            val policy = visibility.collectAsState(initial = access.snapshot())
            NavHost(nav, startDestination = RavenRoute.Home) {
                composable<RavenRoute.Home> { }
                composable<RavenRoute.Search> { }
                composable<RavenRoute.SiteFeed> { }
                videoDetailReturnDestination(nav, policy) { launches += it }
            }
            PendingNavigationEffects(nav, policy.value, {}, pending.value, { pending.value = null }, null, {})
        }
        compose.runOnIdle {
            origin?.let { nav.navigate(it) }
            pending.value = RavenRoute.VideoLookup(detail, results)
        }
        compose.waitUntil(5_000) { pending.value == null }
        compose.runOnIdle {
            assertEquals(results, nav.currentBackStackEntry?.toRoute<RavenRoute.SiteFeed>())
            assertEquals(detail, nav.previousBackStackEntry?.toRoute<RavenRoute.VideoDetail>())
            assertTrue(launches.isEmpty())
            assertTrue(nav.popBackStack())
        }
        compose.runOnIdle {
            val restored = launches.single()
            assertEquals(detail.mediaId, restored.mediaId)
            assertEquals(detail.positionMs, restored.startPositionMs)
            assertFalse(restored.autoplay)
            if (origin == null) assertTrue(nav.currentDestination?.hasRoute<RavenRoute.Home>() == true)
            else assertEquals(origin, nav.currentBackStackEntry?.toRoute<RavenRoute.Search>())
        }
    }
}
