package com.raven.app

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker
import androidx.work.ProgressUpdater
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.utils.taskexecutor.TaskExecutor
import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.download.OfflineAutoCleanup
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.SiteId
import com.raven.app.core.security.WebDavCredentialStore
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.library.SeriesFollowSyncRunner
import com.raven.app.feature.library.SeriesFollowSyncSummary
import com.raven.app.feature.library.SourceCheckOutcome
import com.raven.app.feature.library.SubscriptionSyncRunner
import com.raven.app.feature.library.SubscriptionSyncSummary
import com.raven.app.feature.settings.WebDavSyncClient
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = android.app.Application::class,
    shadows = [
        RavenBackgroundMaintenanceWorkerTest.PreferencesShadow::class,
        RavenBackgroundMaintenanceWorkerTest.SeriesShadow::class,
        RavenBackgroundMaintenanceWorkerTest.WebDavShadow::class,
        RavenBackgroundMaintenanceWorkerTest.CleanupShadow::class,
        RavenBackgroundMaintenanceWorkerTest.StorageShadow::class,
        RavenBackgroundMaintenanceWorkerTest.SubscriptionsShadow::class,
        RavenBackgroundMaintenanceWorkerTest.DownloadsShadow::class,
        RavenBackgroundMaintenanceWorkerTest.LibraryShadow::class,
    ],
)
class RavenBackgroundMaintenanceWorkerTest {
    @get:Rule val cache = TemporaryFolder()

    private val context by lazy {
        object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            override fun getCacheDir(): File = cache.root
            override fun getApplicationContext(): Context = this
        }
    }
    private val dispatcher = StandardTestDispatcher()
    private val calls = mutableListOf<String>()
    private val staleAge = TimeUnit.HOURS.toMillis(25)
    private val optedIn = AppSettings(backgroundSubscriptionSync = true, updateNotificationsEnabled = true)
    private val syncSteps = listOf("settings", "subscriptions", "series", "webdav", "prune", "cleanup")
    private val manager by lazy { context.getSystemService(NotificationManager::class.java) }

    private fun grantNotifications() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun disablingNotificationsDuringSyncSkipsUnreadQuery() = runTest(dispatcher) {
        grantNotifications()
        val worker = worker(
            optedIn,
            newSubscriptions = 2,
            afterSync = optedIn.copy(updateNotificationsEnabled = false),
        )

        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertEquals(syncSteps + "settings", calls)
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    @Test
    fun enablingNotificationsDuringSeriesSyncUsesPublicUnreadCount() = runTest(dispatcher) {
        grantNotifications()
        val worker = worker(
            optedIn.copy(updateNotificationsEnabled = false),
            newSeries = 1,
            afterSync = optedIn,
            unreadCount = { 7 },
        )

        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertEquals(syncSteps + listOf("settings", "unread"), calls)
        val notification = shadowOf(manager).allNotifications.single()
        assertEquals(
            context.getString(R.string.update_notification_unread, 7),
            notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )
    }

    @Test
    fun eachPrivacySettingEnabledDuringSyncHidesUnreadCount() = runTest(dispatcher) {
        grantNotifications()
        for (settings in listOf(
            optedIn.copy(appLockEnabled = true),
            optedIn.copy(incognitoMode = true),
            optedIn.copy(privacyScreenSecure = true),
        )) {
            calls.clear()
            manager.cancelAll()
            val worker = worker(optedIn, newSubscriptions = 1, afterSync = settings, unreadCount = { 9 })
            assertEquals(ListenableWorker.Result.success(), worker.doWork())
            assertEquals(syncSteps + listOf("settings", "unread"), calls)
            val notification = shadowOf(manager).allNotifications.single()
            assertEquals(
                context.getString(R.string.update_notification_redacted),
                notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
            )
        }
    }

    @Test
    fun newItemsWithZeroPublicUnreadOrFailedQueryStaySilent() = runTest(dispatcher) {
        grantNotifications()
        val empty = worker(optedIn, newSeries = 2, unreadCount = { 0 })
        assertEquals(ListenableWorker.Result.success(), empty.doWork())
        assertEquals(syncSteps + listOf("settings", "unread"), calls)
        assertTrue(shadowOf(manager).allNotifications.isEmpty())

        calls.clear()
        val failed = worker(optedIn, newSubscriptions = 1, unreadCount = { throw IOException("unavailable") })
        assertEquals(ListenableWorker.Result.success(), failed.doWork())
        assertEquals(syncSteps + listOf("settings", "unread"), calls)
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    @Test
    fun invalidDiscoveryDecisionStopsOnlyTheNotificationStep() = runTest(dispatcher) {
        grantNotifications()
        val worker = worker(optedIn, newSubscriptions = -1, newSeries = 2, unreadCount = { 5 })

        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertEquals(syncSteps, calls)
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    @Test
    fun unreadQueryCancellationPropagates() = runTest(dispatcher) {
        val stopped = CancellationException("unread query cancelled")
        val worker = worker(optedIn, newSeries = 1, unreadCount = { throw stopped })
        try {
            worker.doWork()
            throw AssertionError("Expected unread query cancellation")
        } catch (actual: CancellationException) {
            // Coroutine stack recovery can copy the exception and retain the original as its cause.
            assertEquals(stopped.message, actual.message)
            assertTrue(actual === stopped || actual.cause === stopped)
        }
        assertEquals(syncSteps + listOf("settings", "unread"), calls)
    }

    @Test
    fun incognitoModeSkipsNetworkSyncAndWebDavButRunsLocalCleanup() = runTest(dispatcher) {
        val tmp = cache.root.resolve("old.tmp").createAt(System.currentTimeMillis() - staleAge)
        val worker = worker(AppSettings(incognitoMode = true, backgroundSubscriptionSync = true))

        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertEquals(listOf("settings", "prune", "cleanup"), calls)
        assertFalse(tmp.exists())
    }

    @Test
    fun backgroundStepFailureStillRunsRemainingStepsAndReturnsSuccess() = runTest(dispatcher) {
        val settings = AppSettings(incognitoMode = false, backgroundSubscriptionSync = true)
        val stale = cache.root.resolve("interrupted.tmp").createAt(System.currentTimeMillis() - staleAge)
        val fresh = cache.root.resolve("active.tmp").createAt(System.currentTimeMillis())
        val offline = worker(
            settings,
            subscriptionFailure = IOException("offline"),
            webDavFailure = IOException("timeout"),
        )

        assertEquals(ListenableWorker.Result.success(), offline.doWork())
        assertEquals(syncSteps, calls)
        assertFalse(stale.exists())
        assertTrue(fresh.isFile)

        val recovered = worker(settings)
        assertEquals(offline.id, recovered.id)
        assertEquals(ListenableWorker.Result.success(), recovered.doWork())
        assertEquals(syncSteps + syncSteps, calls)
        assertTrue(fresh.isFile)

        val privateRun = worker(settings.copy(incognitoMode = true))
        assertEquals(ListenableWorker.Result.success(), privateRun.doWork())
        assertEquals(syncSteps + syncSteps + listOf("settings", "prune", "cleanup"), calls)
    }

    @Test
    fun cancellationExceptionIsRethrownInsteadOfSwallowed() = runTest(dispatcher) {
        val stopped = CancellationException("worker stopped")
        val worker = worker(
            AppSettings(incognitoMode = false, backgroundSubscriptionSync = true),
            subscriptionFailure = stopped,
        )

        try {
            worker.doWork()
            throw AssertionError("Expected worker cancellation")
        } catch (actual: CancellationException) {
            assertEquals("worker stopped", actual.message)
        }
        assertEquals(listOf("settings", "subscriptions"), calls)
    }

    @Test
    fun pruneAppTempCachesRemovesOnlyStaleExportsAndTmpFiles() {
        val now = 1_750_000_000_000L
        val stale = now - staleAge
        val fresh = now - TimeUnit.MINUTES.toMillis(30)
        val exports = cache.newFolder("raven-exports")
        val oldDir = exports.resolve("old").apply {
            assertTrue(mkdir())
            resolve("payload").createAt(fresh)
            assertTrue(setLastModified(stale))
        }
        val newDir = exports.resolve("new").apply {
            assertTrue(mkdir())
            resolve("payload").createAt(fresh)
            assertTrue(setLastModified(fresh))
        }
        val oldExport = exports.resolve("old.zip").createAt(stale)
        val newExport = exports.resolve("new.zip").createAt(fresh)
        val oldTmp = cache.root.resolve("old.tmp").createAt(stale)
        val newTmp = cache.root.resolve("new.tmp").createAt(fresh)
        val ordinary = cache.root.resolve("old.txt").createAt(stale)

        RavenBackgroundMaintenanceWorker.pruneAppTempCaches(context, now)

        assertFalse(oldDir.exists())
        assertFalse(oldExport.exists())
        assertFalse(oldTmp.exists())
        assertTrue(newDir.resolve("payload").isFile)
        assertTrue(newExport.isFile)
        assertTrue(newTmp.isFile)
        assertTrue(ordinary.isFile)
    }

    @Test
    fun disabledSyncSkipsSubscriptionsWhileKeepingWebDavAndCleanup() = runTest(dispatcher) {
        val worker = worker(AppSettings(incognitoMode = false, backgroundSubscriptionSync = false))

        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertEquals(listOf("settings", "webdav", "prune", "cleanup"), calls)
    }

    private fun File.createAt(timestamp: Long) = apply {
        assertTrue(createNewFile())
        assertTrue(setLastModified(timestamp))
    }

    private fun worker(
        settings: AppSettings,
        subscriptionFailure: Exception? = null,
        webDavFailure: IOException? = null,
        newSubscriptions: Int = 0,
        newSeries: Int = 0,
        afterSync: AppSettings = settings,
        unreadCount: () -> Int = { throw AssertionError("Unexpected unread query") },
    ): RavenBackgroundMaintenanceWorker {
        val dispatchers = CustomAppDispatchers(dispatcher)
        val preferences = Shadow.newInstanceOf(PreferencesRepository::class.java)
        var current = settings
        Shadow.extract<PreferencesShadow>(preferences).read = {
            calls.add("settings")
            current
        }
        val subscriptions = Shadow.newInstanceOf(SubscriptionRepository::class.java)
        Shadow.extract<SubscriptionsShadow>(subscriptions).read = { includeUnlocked ->
            assertFalse(includeUnlocked)
            calls.add("unread")
            flowOf(unreadCount())
        }
        val series = Shadow.newInstanceOf(SeriesFollowSyncRunner::class.java)
        Shadow.extract<SeriesShadow>(series).sync = {
            calls.add("series")
            current = afterSync
            SeriesFollowSyncSummary(newlyDiscoveredCount = newSeries)
        }
        val runner = object : SubscriptionSyncRunner(
            subscriptions, preferences, SiteRegistry(emptyList()), dispatchers, seriesFollowRunner = series,
        ) {
            override suspend fun syncAll(
                includeTags: Boolean,
                includeSavedSearches: Boolean,
                includeSeries: Boolean,
                siteFilter: SiteId?,
                onSourceStarted: (String) -> Unit,
                onSourceFinished: (String, SourceCheckOutcome) -> Unit,
                forceRefresh: Boolean,
            ): SubscriptionSyncSummary {
                calls.add("subscriptions")
                subscriptionFailure?.let { throw it }
                return SubscriptionSyncSummary(newlyDiscoveredCount = newSubscriptions)
            }
        }
        val inbox = object : UpdateInboxDao by ReflectionHelpers.createNullProxy(UpdateInboxDao::class.java) {
            override suspend fun prune(limit: Int) {
                assertEquals(UpdateInboxDao.MAX_INBOX_ITEMS, limit)
                calls.add("prune")
            }
        }
        val webDav = Shadow.newInstanceOf(WebDavSyncClient::class.java)
        Shadow.extract<WebDavShadow>(webDav).sync = {
            calls.add("webdav")
            webDavFailure?.let { throw it }
        }
        val cleanup = Shadow.newInstanceOf(OfflineAutoCleanup::class.java)
        Shadow.extract<CleanupShadow>(cleanup).clean = { calls.add("cleanup") }
        return RavenBackgroundMaintenanceWorker(
            context,
            workerParameters(),
            BackgroundMaintenanceSources(preferences, runner, inbox, series, subscriptions),
            BackgroundMaintenanceTargets(
                downloads = Shadow.newInstanceOf(DownloadCoordinator::class.java),
                offlineCleanup = cleanup,
                storage = Shadow.newInstanceOf(StorageRootManager::class.java),
                privateLibrary = Shadow.newInstanceOf(PrivateLibraryAccess::class.java),
                webDavSyncClient = webDav,
                webDavCredentialStore = WebDavCredentialStore(context),
                dispatchers = dispatchers,
            ),
        )
    }

    private fun workerParameters() = WorkerParameters(
        UUID(0, 1), Data.EMPTY, emptyList(), WorkerParameters.RuntimeExtras(), 0, 0,
        { it.run() }, dispatcher,
        ReflectionHelpers.createNullProxy(TaskExecutor::class.java),
        object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ): ListenableWorker? = null
        },
        ReflectionHelpers.createNullProxy(ProgressUpdater::class.java),
        ReflectionHelpers.createNullProxy(ForegroundUpdater::class.java),
    )

    // Robolectric supplies no-arg constructors for these instrumented concrete dependencies.
    @Implements(PreferencesRepository::class, isInAndroidSdk = false)
    class PreferencesShadow {
        lateinit var read: () -> AppSettings
        @Implementation suspend fun currentSettings(): AppSettings = read()
    }

    @Implements(SeriesFollowSyncRunner::class, isInAndroidSdk = false)
    class SeriesShadow {
        lateinit var sync: () -> SeriesFollowSyncSummary
        @Implementation
        suspend fun syncAll(forceRefresh: Boolean): SeriesFollowSyncSummary = sync()
    }

    @Implements(WebDavSyncClient::class, isInAndroidSdk = false)
    class WebDavShadow {
        lateinit var sync: () -> Unit
        @Implementation suspend fun runAutoSync(store: WebDavCredentialStore) = sync()
    }

    @Implements(OfflineAutoCleanup::class, isInAndroidSdk = false)
    class CleanupShadow {
        lateinit var clean: () -> Unit
        @Implementation suspend fun run() = clean()
    }

    @Implements(StorageRootManager::class, isInAndroidSdk = false)
    class StorageShadow {
        @Implementation fun getCanWriteDownloads() = false
    }

    @Implements(SubscriptionRepository::class, isInAndroidSdk = false)
    class SubscriptionsShadow {
        lateinit var read: (Boolean) -> Flow<Int>
        @Implementation fun observeUnreadCount(includeUnlocked: Boolean): Flow<Int> = read(includeUnlocked)
    }

    @Implements(DownloadCoordinator::class, isInAndroidSdk = false)
    class DownloadsShadow

    @Implements(PrivateLibraryAccess::class, isInAndroidSdk = false)
    class LibraryShadow
}
