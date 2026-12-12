package com.raven.app.core.database.datastore

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.raven.app.core.database.InMemoryPreferencesDataStore
import com.raven.app.core.model.FeatureTutorialIds
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 首入引导可见性：**新装显示一次，升级不打扰**。 */
class RavenInstallStateTest {

    @Test
    fun identicalInstallAndUpdateTimeMeansFreshInstall() {
        assertEquals(RavenInstallState.FRESH_INSTALL, RavenInstallState.resolve(1_000L, 1_000L))
    }

    @Test
    fun laterUpdateTimeMeansUpgrade() {
        assertEquals(RavenInstallState.UPGRADE, RavenInstallState.resolve(1_000L, 2_000L))
    }

    @Test
    fun freshInstallWithoutStoredTutorialsShowsEveryGuide() {
        val seen = resolveSeenTutorials(emptyPreferences(), RavenInstallState.FRESH_INSTALL)
        assertTrue(seen.isEmpty())
    }

    @Test
    fun upgradeWithoutStoredTutorialsHidesEveryGuide() {
        val seen = resolveSeenTutorials(emptyPreferences(), RavenInstallState.UPGRADE)
        assertEquals(FeatureTutorialIds.ALL, seen)
    }

    @Test
    fun storedTutorialsWinRegardlessOfInstallState() {
        val prefs = mutablePreferencesOf(SettingsKeys.SEEN_TUTORIALS to "[\"home_browse\"]")
        assertEquals(
            setOf(FeatureTutorialIds.HOME_BROWSE),
            resolveSeenTutorials(prefs, RavenInstallState.FRESH_INSTALL),
        )
        assertEquals(
            setOf(FeatureTutorialIds.HOME_BROWSE),
            resolveSeenTutorials(prefs, RavenInstallState.UPGRADE),
        )
    }

    @Test
    fun freshInstallShowsGuideUntilDismissedThenOnlyHidesThatGuide() = runBlocking {
        val store = SettingsDataStore(InMemoryPreferencesDataStore(), RavenInstallState.FRESH_INSTALL)
        assertFalse(store.currentSettings().hasSeenTutorial(FeatureTutorialIds.HOME_BROWSE))

        store.tutorials.markTutorialSeen(FeatureTutorialIds.HOME_BROWSE)

        val settings = store.currentSettings()
        assertTrue(settings.hasSeenTutorial(FeatureTutorialIds.HOME_BROWSE))
        assertFalse(settings.hasSeenTutorial(FeatureTutorialIds.READER_SERIAL))
    }

    @Test
    fun upgradeStoreKeepsGuidesHidden() = runBlocking {
        val store = SettingsDataStore(InMemoryPreferencesDataStore(), RavenInstallState.UPGRADE)
        assertTrue(store.currentSettings().hasSeenTutorial(FeatureTutorialIds.HOME_BROWSE))
    }

    @Test
    fun defaultInstallStateKeepsLegacyBehaviour() = runBlocking {
        val store = SettingsDataStore(InMemoryPreferencesDataStore())
        assertEquals(FeatureTutorialIds.ALL, store.currentSettings().seenTutorials)
    }

    @Test
    fun resetAllTutorialsBringsGuidesBackOnFreshInstall() = runBlocking {
        val store = SettingsDataStore(InMemoryPreferencesDataStore(), RavenInstallState.FRESH_INSTALL)
        store.tutorials.markTutorialSeen(FeatureTutorialIds.LIBRARY_HUB)
        assertTrue(store.currentSettings().hasSeenTutorial(FeatureTutorialIds.LIBRARY_HUB))

        store.tutorials.resetAllTutorials()

        assertFalse(store.currentSettings().hasSeenTutorial(FeatureTutorialIds.LIBRARY_HUB))
    }
}
