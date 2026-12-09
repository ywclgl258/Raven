package com.raven.app

import android.app.Application
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.test.core.app.ApplicationProvider
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.dao.PrivateLibraryDao
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.reflect.typeOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Renders a private destination behind the real privacy policy: hidden media must show the lock
 * empty state and route to privacy settings, while unlocked sessions and unknown policies differ.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PrivateDestinationsTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var controller: NavHostController? = null

    @After
    fun tearDown() {
        scope.cancel()
    }

    private class FakeDao(private val rows: List<PrivateLibraryIdentity>) : PrivateLibraryDao {
        override fun observeHiddenLibrary(): Flow<List<PrivateLibraryIdentity>> = flowOf(rows)
        override suspend fun readHiddenLibrary(): List<PrivateLibraryIdentity> = rows
    }

    private fun policy(unlocked: Boolean): PrivateLibraryVisibility {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.cacheDir, "private-destination-${UUID.randomUUID()}").apply { mkdirs() }
        val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
            File(dir, "raven_settings.preferences_pb")
        }
        val access = PrivateLibraryAccess(
            settings = SettingsDataStore(dataStore),
            dao = FakeDao(listOf(PrivateLibraryIdentity(SiteId.NHENTAI.value, "177013"))),
            scope = scope,
            restoreSyncTimeoutMs = 5_000L,
        )
        if (unlocked) access.unlock()
        return runBlocking { access.current(includeUnlocked = unlocked) }
    }

    private fun renderDestination(policy: PrivateLibraryVisibility?) {
        compose.mainClock.autoAdvance = false
        val start = RavenRoute.GalleryDetail(SiteId.NHENTAI.value, "177013", "https://nhentai.net/g/177013/")
        compose.setContent {
            RavenTheme {
                val navController = rememberNavController()
                val visibility = remember { mutableStateOf(policy) }
                NavHost(navController = navController, startDestination = start) {
                    privateDestination<RavenRoute.GalleryDetail>(
                        navController = navController,
                        visibility = visibility,
                        typeMap = mapOf(typeOf<RavenRoute.ReaderParent?>() to ReaderParentNavType),
                    ) { route ->
                        androidx.compose.material3.Text("已解锁 ${route.mediaId}")
                    }
                    composable<RavenRoute.Settings> { }
                }
                SideEffect { controller = navController }
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(300L)
    }

    @Test
    fun hiddenMediaShowsThePrivacyGateAndRoutesToPrivacySettings() {
        renderDestination(policy(unlocked = false))

        compose.onNodeWithText("隐私保护").assertIsDisplayed()
        compose.onNodeWithText("内容已隐藏").assertIsDisplayed()
        compose.onNodeWithText("当前内容受隐私空间保护，解锁后可继续查看").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").assertIsDisplayed()

        compose.onNodeWithText("前往隐私设置").performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(300L)

        val entry = requireNotNull(controller?.currentBackStackEntry)
        assertTrue(entry.destination.hasRoute<RavenRoute.Settings>())
        assertEquals(RavenRoute.Settings(section = "privacy"), entry.toRoute<RavenRoute.Settings>())
    }

    @Test
    fun unlockedSessionRendersTheDestinationContent() {
        renderDestination(policy(unlocked = true))

        compose.onNodeWithText("已解锁 177013").assertIsDisplayed()
        compose.onNodeWithText("内容已隐藏").assertDoesNotExist()
    }

    @Test
    fun unknownPolicyRendersNothingUntilVisibilityIsKnown() {
        renderDestination(policy = null)

        compose.onNodeWithText("内容已隐藏").assertDoesNotExist()
        compose.onNodeWithText("已解锁 177013").assertDoesNotExist()
    }
}
