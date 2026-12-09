package com.raven.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.rule.GrantPermissionRule
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.security.PrivacyLockStore
import com.raven.app.core.security.SoftwareAesGcmVaultCipher
import com.raven.app.feature.settings.AppLockSessionCoordinator
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.koin.core.context.GlobalContext

private const val TEST_PIN = "641982"

class PendingHostStateAndroidTest {
    private val compose = createEmptyComposeRule()
    @get:Rule val rules: RuleChain = RuleChain
        .outerRule(GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS))
        .around(compose)

    @Test
    fun lockedShareSurvivesRecreationAndWaitsForExplicitConfirmationAfterUnlock() = withAppLocked { lock ->
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "https://nhentai.net/g/1/")
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            awaitTag("raven_app_lock_overlay")
            scenario.recreate()
            awaitTag("raven_app_lock_overlay")
            compose.onNodeWithTag("shared_link_confirm_button").assertDoesNotExist()
            assertTrue(runBlocking { lock.verifyPin(TEST_PIN) })
            awaitTag("shared_link_confirm_button")
            compose.onNodeWithTag("gallery_detail_screen").assertDoesNotExist()
            scenario.recreate()
            awaitTag("shared_link_confirm_button")
            compose.onNodeWithTag("shared_link_confirm_button").performClick()
            awaitTag("gallery_detail_screen")
            scenario.recreate()
            awaitTag("gallery_detail_screen")
            compose.onNodeWithTag("shared_link_confirm_button").assertDoesNotExist()
        }
    }

    @Test
    fun authenticatedDownloadHandoffWaitsAcrossRecreationUntilUnlock() = withAppLocked { lock ->
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = MainActivityIntentContract.createNavigateIntent(context, RavenRoute.Downloads())
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            awaitTag("raven_app_lock_overlay")
            scenario.recreate()
            awaitTag("raven_app_lock_overlay")
            compose.onNodeWithTag("downloads_screen").assertDoesNotExist()
            assertTrue(runBlocking { lock.verifyPin(TEST_PIN) })
            awaitTag("downloads_screen")
        }
    }

    private fun awaitTag(tag: String) {
        compose.waitUntil(timeoutMillis = 15_000L) {
            // The old window can be gone before the recreated Activity registers its Compose root.
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
        }
    }

    private fun withAppLocked(test: (AppLockSessionCoordinator) -> Unit) {
        val preferences = GlobalContext.get().get<PreferencesRepository>()
        val lock = GlobalContext.get().get<AppLockSessionCoordinator>()
        val vault = GlobalContext.get().get<PrivacyLockStore>()
        check(!vault.hasPin() && !vault.hasDecoyPin()) { "Run with a test installation that has no existing PINs" }
        val original = runBlocking { preferences.currentSettings() }
        try {
            vault.setPin(TEST_PIN)
            runBlocking {
                preferences.privacy.setAppLockEnabled(true)
                preferences.privacy.setAppLockTimeoutSeconds(0)
            }
            val fixtureSettings = runBlocking { preferences.currentSettings() }
            onMain {
                lock.onSettingsLoaded(fixtureSettings)
                lock.onAppBackgrounded(1L)
                lock.onAppForegrounded(2L)
            }
            test(lock)
        } finally {
            vault.clearPin()
            runBlocking {
                preferences.privacy.setAppLockEnabled(original.appLockEnabled)
                preferences.privacy.setAppLockTimeoutSeconds(original.appLockTimeoutSeconds)
            }
            val restoredSettings = runBlocking { preferences.currentSettings() }
            onMain { lock.onSettingsLoaded(restoredSettings) }
        }
    }

    @Test
    fun largePendingSharesSurviveViaAuthenticatedPrivateCacheAndConsumedStateIsEmpty() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.cacheDir, "pending-test-${UUID.randomUUID()}").apply { mkdir() }
        val cipher = SoftwareAesGcmVaultCipher()
        val state = PendingHostState(RavenRoute.Downloads(), "large private share ".repeat(10_000))
        try {
            val writer = PendingHostStateStorage(directory, cipher)
            val saved = requireNotNull(writer.prepare(state))
            val spill = directory.listFiles()!!.single()
            assertFalse(spill.readBytes().decodeToString().contains("large private share"))
            val recreated = PendingHostStateStorage(directory, cipher)
            assertEquals(state, recreated.read(saved))
            val consumed = Bundle()
            PendingHostStateStorage.writeSavedState(consumed, saved, PendingHostState().pendingMask)
            assertNull(PendingHostStateStorage(directory, cipher).read(consumed))
            recreated.retainCheckpoints()
            assertFalse(spill.exists())
        } finally {
            directory.listFiles()?.forEach { it.delete() }
            directory.delete()
        }
    }
}
