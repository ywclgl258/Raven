package com.raven.app.feature.settings

import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.SiteId
import com.raven.app.core.security.BackupCodec
import com.raven.app.core.security.BackupValidator
import com.raven.app.core.security.InMemoryVaultStorage
import com.raven.app.core.security.PrivacyLockStore
import com.raven.app.core.security.VaultCipher
import com.raven.app.core.security.VaultStorage
import com.raven.app.core.security.WebDavConfig
import com.raven.app.core.security.WebDavCredentialStore
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import com.raven.app.core.network.RavenHttpClient
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsPrivacyTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `guest settings attempts share persisted lockout and verified primary PIN leaves guest session intact`() = runTest {
        var now = 1_000L
        val store = pinStore { now }
        val lock = coordinator(store) { now }
        val db = FakeDatabaseBundle()
        db.preferencesRepository.privacy.setAppLockEnabled(true)
        lock.onSettingsLoaded(db.preferencesRepository.currentSettings())
        assertFalse(lock.verifyPin("0000"))
        assertFalse(lock.verifyPin("0000"))
        assertTrue(lock.verifyPin(DECOY_PIN))
        assertEquals(2, lock.state.value.failedAttempts)
        assertFalse(lock.state.value.allowsOwnerAccess)

        val settings = SettingsPinController(
            this, mainDispatcherRule.appDispatchers, MutableStateFlow(SettingsAuxState()),
            db.preferencesRepository, store, lock,
        )
        val rejected = mutableListOf<Boolean>()
        val recordResult: (Boolean) -> Unit = { rejected += it }
        settings.clearAppPin(DECOY_PIN, false, recordResult)
        settings.configureAppPin("1111", recordResult, "0000", false)
        settings.setAppLockEnabled(false, "0000", false, recordResult)
        settings.setAppLockEnabled(false, MAIN_PIN, false, recordResult)
        advanceUntilIdle()
        assertEquals(listOf(false, false, false, false), rejected)
        assertTrue(db.preferencesRepository.currentSettings().appLockEnabled)
        assertEquals(5, lock.state.value.failedAttempts)
        assertTrue(lock.state.value.isDecoySession)

        relock(lock)
        assertFalse(lock.verifyPin(MAIN_PIN))
        now += AppLockSessionCoordinator.LOCKOUT_DURATION_MS + 1L
        assertTrue(lock.verifyPin(DECOY_PIN))

        var updated = false
        settings.configureDecoyPin("7777", MAIN_PIN, false) { updated = it }
        advanceUntilIdle()
        assertTrue(updated)
        assertTrue(lock.state.value.isDecoySession)
        assertTrue(lock.state.value.safeCoverMode)
        assertFalse(lock.state.value.allowsOwnerAccess)
    }

    @Test
    fun `reset settings require primary or biometric unlock even when hidden sites are gone`() = runTest {
        val store = pinStore()
        val lock = coordinator(store)
        val backingStore = InMemoryPreferencesDataStore()
        val settings = SettingsDataStore(backingStore)
        settings.privacy.setAppLockEnabled(true)
        settings.sites.setSiteHidden(SiteId.NHENTAI, true)
        lock.onSettingsLoaded(settings.currentSettings())
        assertTrue(lock.verifyPin(DECOY_PIN))

        backingStore.updateData { emptyPreferences() }
        val reset = settings.currentSettings()
        assertTrue(reset.hiddenSiteIds.isEmpty())
        lock.onSettingsLoaded(reset)
        assertTrue(lock.state.value.isLocked)
        assertFalse(lock.verifyPin(DECOY_PIN))
        assertTrue(lock.verifyPin(MAIN_PIN))
        lock.onSettingsLoaded(reset.copy(reduceTransparency = true))
        assertTrue(lock.state.value.allowsOwnerAccess)

        val coldStart = coordinator(store)
        coldStart.onSettingsLoaded(reset)
        assertTrue(coldStart.state.value.isLocked)
        coldStart.onBiometricUnlocked(checkNotNull(coldStart.biometricRevision()))
        assertTrue(coldStart.state.value.allowsOwnerAccess)

        settings.privacy.setAppLockEnabled(false)
        val explicitlyDisabled = coordinator(store)
        explicitlyDisabled.onSettingsLoaded(settings.currentSettings())
        relock(explicitlyDisabled)
        assertTrue(explicitlyDisabled.state.value.allowsOwnerAccess)
    }

    @Test
    fun `backup session restricts storage access and reloads saved owner credentials after relock`() = runTest {
        val lock = coordinator(pinStore())
        lock.onSettingsLoaded(AppSettings(appLockEnabled = true))
        assertTrue(lock.verifyPin(DECOY_PIN))

        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)
        val saf = InMemoryBackupSafBridge()
        val appInfo = RavenAppInfo("1.0.0", 1L, false, "com.raven.app")
        val storage = CountingVaultStorage()
        val vault = WebDavCredentialStore(testCipher, storage)
        val saved = vault.save(WebDavConfig("https://dav.example.invalid/raven", "test-user", "test-password", "test-backup-passphrase"))
        var requests = 0
        val client = WebDavSyncClient(
            apiClient = RavenHttpClient(
                dns = Dns {
                    requests += 1
                    throw IOException("No external requests in tests")
                },
            ),
            backupDataRepository = db.backupDataRepository,
            backupCodec = codec,
            backupValidator = validator,
            preferencesRepository = db.preferencesRepository,
            appInfo = appInfo,
            dispatchers = mainDispatcherRule.appDispatchers,
        )
        val vm = BackupRestoreViewModel(
            db.backupDataRepository, codec, validator, saf, appInfo, mainDispatcherRule.appDispatchers,
            webDavCredentialStore = vault, webDavSyncClient = client,
            preferencesRepository = db.preferencesRepository, appLockCoordinator = lock,
        )
        try {
            vm.clearWebDavConfig()
            vm.pushWebDavBackup()
            vm.updateWebDavPassword("guest-draft")
            vm.updateExportPassword(saved.backupPassphrase)
            vm.updateExportPasswordConfirm(saved.backupPassphrase)
            val exportUri = "content://saf/blocked-export"
            vm.exportToDocument(exportUri)
            advanceUntilIdle()

            assertEquals(0, storage.reads)
            assertEquals(0, storage.removals)
            assertEquals(0, requests)
            assertTrue(saf.files.isEmpty())
            assertTrue(exportUri in saf.releasedGrants)
            assertFalse(vm.uiState.value.allowsOwnerAccess)
            assertEquals("", vm.uiState.value.webDavPassword)

            relock(lock)
            assertTrue(lock.verifyPin(MAIN_PIN))
            advanceUntilIdle()
            assertEquals(saved.password, vm.uiState.value.webDavPassword)
            assertEquals(saved.backupPassphrase, vm.uiState.value.webDavPassphrase)
            vm.updateWebDavPassword("owner-draft")
            vm.updateExportPassword(saved.backupPassphrase)
            vm.updateImportPassword(saved.backupPassphrase)

            relock(lock)
            assertTrue(lock.verifyPin(DECOY_PIN))
            advanceUntilIdle()
            assertEquals("", vm.uiState.value.webDavUsername)
            assertEquals("", vm.uiState.value.webDavPassword)
            assertEquals("", vm.uiState.value.webDavPassphrase)
            assertEquals("", vm.uiState.value.exportPassword)
            assertEquals("", vm.uiState.value.importPassword)

            relock(lock)
            assertTrue(lock.verifyPin(MAIN_PIN))
            advanceUntilIdle()
            assertEquals(saved.password, vm.uiState.value.webDavPassword)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    private fun pinStore(now: () -> Long = { 1_000L }): PrivacyLockStore =
        PrivacyLockStore(testCipher, InMemoryVaultStorage(), elapsedRealtimeMs = now).apply {
            setPin(MAIN_PIN)
            setDecoyPin(DECOY_PIN)
        }

    private fun coordinator(store: PrivacyLockStore, now: () -> Long = { 1_000L }) =
        AppLockSessionCoordinator(store, mainDispatcherRule.appDispatchers, elapsedRealtimeMs = now)

    private fun relock(lock: AppLockSessionCoordinator) {
        lock.onAppBackgrounded(1_000L)
        lock.onAppForegrounded(1_001L)
    }

    private class CountingVaultStorage(private val backing: VaultStorage = InMemoryVaultStorage()) : VaultStorage by backing {
        var reads = 0
            private set
        var removals = 0
            private set

        override fun getString(key: String): String? {
            reads += 1
            return backing.getString(key)
        }

        override fun remove(key: String) {
            removals += 1
            backing.remove(key)
        }
    }

    private companion object {
        const val MAIN_PIN = "2468"
        const val DECOY_PIN = "8642"
        val testCipher = object : VaultCipher {
            override fun encrypt(plaintext: ByteArray, associatedData: ByteArray) = plaintext.copyOf()
            override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray) = ciphertext.copyOf()
        }
    }
}
