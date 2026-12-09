package com.raven.app.feature.settings

import app.cash.turbine.test
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.PrivateLibraryDao
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class StorageMigrationViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `blocks migration when shared permission is missing and runs SHA-256 verified migration once granted`() = runTest {
        val db = FakeDatabaseBundle()
        val privateDir = tempFolder.newFolder("private-storage")
        val sharedDir = tempFolder.newFolder("shared-storage")

        // Seed a realistic comic folder in PRIVATE storage
        val bookDir = File(privateDir, "gallery-downloads/nhentai/book1").apply { mkdirs() }
        File(bookDir, "book.json").writeText("""{"id":"book1"}""")
        File(bookDir, "0.image").writeBytes(ByteArray(4096) { 7 })
        File(bookDir, "complete").writeText("1")

        var permissionGranted = false
        val storageRootManager = StorageRootManager(
            context = null,
            settingsDataStore = db.settingsDataStore,
            privateRootOverride = privateDir,
            sharedRootOverride = sharedDir,
            sharedPermissionProvider = { permissionGranted },
            dispatchers = mainDispatcherRule.appDispatchers,
        )

        val vm = StorageMigrationViewModel(
            storageRootManager = storageRootManager,
            migrationExecutor = StorageMigrationExecutor { onProgress ->
                storageRootManager.migratePrivateToShared(
                    copyVideos = {},
                    onProgress = onProgress,
                )
            },
            dispatchers = mainDispatcherRule.appDispatchers,
        )

        vm.uiState.test {
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            assertEquals(StorageLocation.PRIVATE, initial.status?.activeLocation)
            assertTrue(initial.canGrantSharedPermission)
            assertFalse(initial.canStartMigrationToShared)

            // Attempt without permission yields actionable error
            vm.startMigrationToShared()
            advanceUntilIdle()
            assertNotNull(expectMostRecentItem().errorMessage)

            // Grant permission and refresh
            permissionGranted = true
            vm.refreshStatus()
            advanceUntilIdle()
            val ready = expectMostRecentItem()
            assertFalse(ready.canGrantSharedPermission)
            assertTrue(ready.canStartMigrationToShared)

            // Execute SHA-256 verified migration
            vm.startMigrationToShared()
            advanceUntilIdle()

            val completed = expectMostRecentItem()
            assertFalse(completed.isMigrating)
            assertNull(completed.errorMessage)
            val result = completed.lastResult
            assertNotNull(result)
            assertEquals(3, result!!.copiedFiles)
            assertEquals(StorageLocation.SHARED, result.pendingLocation)
            // Media3 cache spans are copied by the cache owner, so the UI must not claim every
            // byte was SHA-256 verified just because the file walker succeeded.
            assertFalse(result.videoCachesVerified)
            val info = completed.infoMessage.orEmpty()
            assertTrue(info.contains("视频缓存由下载缓存自查"))
            assertFalse(info.contains("完整性校验全部通过"))
            assertEquals(StorageLocation.SHARED, completed.status?.pendingLocation)
            assertEquals(StorageLocation.SHARED, db.settingsDataStore.currentSettings().pendingStorageLocation)
            // Original private files remain intact for rollback
            assertTrue(File(bookDir, "0.image").isFile)
            assertTrue(File(sharedDir, "comics/nhentai/book1/0.image").isFile)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun committedHiddenShelfBlocksMigrationBeforeCopyEvenWhenPrivateSpaceIsUnlocked() = runTest {
        val db = FakeDatabaseBundle()
        var hiddenRows = emptyList<PrivateLibraryIdentity>()
        val privateLibrary = PrivateLibraryAccess(
            db.settingsDataStore,
            object : PrivateLibraryDao {
                override fun observeHiddenLibrary() = flowOf(emptyList<PrivateLibraryIdentity>())
                override suspend fun readHiddenLibrary() = hiddenRows
            },
            backgroundScope,
        )
        val privateDir = tempFolder.newFolder("private-policy")
        val sharedDir = tempFolder.newFolder("shared-policy")
        val storage = StorageRootManager(
            context = null,
            settingsDataStore = db.settingsDataStore,
            privateRootOverride = privateDir,
            sharedRootOverride = sharedDir,
            sharedPermissionProvider = { true },
            dispatchers = mainDispatcherRule.appDispatchers,
            privateLibrary = privateLibrary,
        )
        val book = File(storage.ensure().comicsDir, "nhentai/book").apply { mkdirs() }
        File(book, "book.json").writeText("""{"id":"book"}""")
        File(book, "page.image").writeText("private page")
        File(book, "complete").writeText("1")
        var videoCopyCalled = false
        val vm = StorageMigrationViewModel(
            storageRootManager = storage,
            migrationExecutor = StorageMigrationExecutor { onProgress ->
                storage.migratePrivateToShared(copyVideos = { videoCopyCalled = true }, onProgress = onProgress)
            },
            dispatchers = mainDispatcherRule.appDispatchers,
        )
        advanceUntilIdle()
        privateLibrary.unlock()
        hiddenRows = listOf(PrivateLibraryIdentity(null, "hidden-shelf"), PrivateLibraryIdentity("nhentai", "book"))

        vm.startMigrationToShared()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isMigrating)
        assertTrue(state.errorMessage.orEmpty().contains("隐私设置"))
        assertNull(state.lastResult)
        assertNull(db.settingsDataStore.readPersistedSettings().pendingStorageLocation)
        assertFalse(videoCopyCalled)
        assertTrue(sharedDir.listFiles().orEmpty().isEmpty())
        assertEquals("private page", File(book, "page.image").readText())
    }

    @Test
    fun hiddenSiteBlocksReservationAndPreviouslyReservedSharedSwitchAtColdStart() = runTest {
        val db = FakeDatabaseBundle()
        val privateDir = tempFolder.newFolder("private-pending-policy")
        val sharedDir = tempFolder.newFolder("shared-pending-policy")
        fun storageManager() = StorageRootManager(
            context = null,
            settingsDataStore = db.settingsDataStore,
            privateRootOverride = privateDir,
            sharedRootOverride = sharedDir,
            sharedPermissionProvider = { true },
            dispatchers = mainDispatcherRule.appDispatchers,
        )
        val storage = storageManager()
        db.settingsDataStore.sites.setSiteHidden(SiteId.NHENTAI, true)

        val blocked = runCatching { storage.requestDeferredSwitch(StorageLocation.SHARED) }.exceptionOrNull()
        assertTrue(blocked is IllegalStateException)
        assertNull(storage.status().pendingLocation)
        assertNull(db.settingsDataStore.readPersistedSettings().pendingStorageLocation)

        db.settingsDataStore.sites.setSiteHidden(SiteId.NHENTAI, false)
        storage.requestDeferredSwitch(StorageLocation.SHARED)
        db.settingsDataStore.sites.setSiteHidden(SiteId.NHENTAI, true)
        val restarted = storageManager()
        val result = restarted.applyPendingOnColdStart()

        assertFalse(result.appliedPending)
        assertEquals(StorageLocation.PRIVATE, result.activeLocation)
        assertTrue(result.notice.orEmpty().contains("隐私设置"))
        assertNull(restarted.status().pendingLocation)
        assertNull(db.settingsDataStore.readPersistedSettings().pendingStorageLocation)
        assertEquals(StorageLocation.PRIVATE, db.settingsDataStore.readPersistedSettings().storageLocation)
        assertTrue(sharedDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `cancellation after scheduling shared storage leaves the reservation visible`() = runTest {
        val db = FakeDatabaseBundle()
        val storage = StorageRootManager(
            context = null,
            settingsDataStore = db.settingsDataStore,
            privateRootOverride = tempFolder.newFolder("private-commit"),
            sharedRootOverride = tempFolder.newFolder("shared-commit"),
            sharedPermissionProvider = { true },
            dispatchers = mainDispatcherRule.appDispatchers,
        )
        val scheduled = CompletableDeferred<Unit>()
        val vm = StorageMigrationViewModel(
            storageRootManager = storage,
            migrationExecutor = StorageMigrationExecutor {
                storage.requestDeferredSwitch(StorageLocation.SHARED)
                scheduled.complete(Unit)
                awaitCancellation()
            },
            dispatchers = mainDispatcherRule.appDispatchers,
        )
        advanceUntilIdle()
        vm.onScreenResumed()
        vm.startMigrationToShared()
        scheduled.await()
        vm.cancelMigration()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isMigrating)
        assertEquals(StorageLocation.SHARED, state.effectivePendingLocation)
        assertTrue(state.infoMessage.orEmpty().contains("已预约"))
        assertEquals(StorageLocation.SHARED, db.settingsDataStore.currentSettings().pendingStorageLocation)
    }

    @Test
    fun `requestSwitchToPrivateOnNextRestart schedules deferred switch when currently on SHARED`() = runTest {
        val db = FakeDatabaseBundle()
        val privateDir = tempFolder.newFolder("private-back")
        val sharedDir = tempFolder.newFolder("shared-back")

        db.settingsDataStore.downloads.setStorageLocation(StorageLocation.SHARED)
        val storageRootManager = StorageRootManager(
            context = null,
            settingsDataStore = db.settingsDataStore,
            privateRootOverride = privateDir,
            sharedRootOverride = sharedDir,
            sharedPermissionProvider = { true },
            dispatchers = mainDispatcherRule.appDispatchers,
        )
        // Cold start applies SHARED active root
        storageRootManager.ensure(StorageLocation.SHARED)
        storageRootManager.applyPendingOnColdStart()

        val vm = StorageMigrationViewModel(
            storageRootManager = storageRootManager,
            migrationExecutor = StorageMigrationExecutor { error("unused") },
            dispatchers = mainDispatcherRule.appDispatchers,
            preferencesRepository = db.preferencesRepository,
        )

        vm.uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertEquals(StorageLocation.SHARED, state.status?.activeLocation)
            assertTrue(state.canScheduleSwitchToPrivate)

            vm.requestSwitchToPrivateOnNextRestart()
            advanceUntilIdle()

            val updated = expectMostRecentItem()
            assertEquals(StorageLocation.PRIVATE, updated.status?.pendingLocation)
            assertEquals(StorageLocation.PRIVATE, updated.effectivePendingLocation)
            assertTrue(updated.canCancelPendingSwitch)
            assertEquals(StorageLocation.PRIVATE, db.settingsDataStore.currentSettings().pendingStorageLocation)

            // Cancelling the pending switch clears persisted pending_storage_location and updates UI state
            vm.cancelPendingSwitch()
            advanceUntilIdle()

            val cancelled = expectMostRecentItem()
            assertNull(cancelled.effectivePendingLocation)
            assertFalse(cancelled.canCancelPendingSwitch)
            assertNull(db.settingsDataStore.currentSettings().pendingStorageLocation)
            assertTrue(cancelled.infoMessage.orEmpty().contains("取消"))
            cancelAndIgnoreRemainingEvents()
        }
    }
}
