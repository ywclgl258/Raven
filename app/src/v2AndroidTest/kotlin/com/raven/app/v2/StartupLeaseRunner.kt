package com.raven.app.v2

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.AndroidJUnitRunner
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import com.raven.app.MainActivity
import com.raven.app.RavenApplication
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.LIBRARY_DATABASE_NAME
import com.raven.app.core.database.NativeSqliteConnection
import com.raven.app.core.database.datastore.SettingsKeys
import com.raven.app.core.database.datastore.SqlitePreferenceDataStore
import com.raven.app.core.database.datastore.SwitchablePreferencesDataStore
import com.raven.app.core.media.download.GalleryDownloadService
import com.raven.app.core.media.download.VideoDownloadService
import com.raven.app.core.media.playback.AudioPlaybackService
import com.raven.app.core.media.playback.RavenPlaybackService
import com.raven.app.shared.bridge.RavenCoreBridge
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.koin.core.context.GlobalContext

/** Acquire the v21 lease before the real Application can initialize its graph. */
class StartupLeaseRunner : AndroidJUnitRunner() {
    private var lease: AutoCloseable? = null

    fun releaseLease() {
        lease?.close()
        lease = null
    }

    override fun onCreate(arguments: Bundle) {
        check(arguments.getString("class") == StartupLeaseTest::class.java.name)
        check(Build.HARDWARE in setOf("ranchu", "goldfish") && Build.SUPPORTED_ABIS.first() == "x86_64")
        check(targetContext.packageName == "com.raven.app.debug")
        check(targetContext.getSystemService(ConnectivityManager::class.java).activeNetwork == null) {
            "Cold startup requires an offline AVD"
        }
        val library = targetContext.getDatabasePath(LIBRARY_DATABASE_NAME)
        val preferences = targetContext.getDatabasePath("raven_preferences.db")
        val destination = targetContext.getDatabasePath("raven-v2.db")
        val directory = checkNotNull(library.parentFile)
        check(directory.isDirectory || directory.mkdirs())
        check(directory.listFiles().orEmpty().none { it.name.startsWith("raven", ignoreCase = true) })
        RustParsers.loadOrThrow()
        startDefaultLibrary(library)
        NativeSqliteConnection.open(preferences.absolutePath).use { store ->
            runBlocking {
                SqlitePreferenceDataStore(store).edit { it[SettingsKeys.PRIVACY_SCREEN_SECURE] = true }
            }
        }
        lease = RavenCoreBridge.beginV20Cutover(library.absolutePath, destination.absolutePath)
        super.onCreate(arguments)
    }
}

class StartupProbeWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        runs.incrementAndGet()
        return Result.success()
    }

    companion object {
        val runs = AtomicInteger()
    }
}

class StartupLeaseTest {
    @Test
    fun busyStartupOutlastsPreferenceTimeoutAndResumesOnce() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(instrumentation is StartupLeaseRunner)
        val runner = instrumentation as StartupLeaseRunner
        val app = runner.targetContext.applicationContext as RavenApplication
        assertFalse(app.runtimeReady)
        assertNull(GlobalContext.getOrNull())
        val work = WorkManager.getInstance(app)
        val request = OneTimeWorkRequestBuilder<StartupProbeWorker>()
            .setBackoffCriteria(BackoffPolicy.LINEAR, WorkRequest.MIN_BACKOFF_MILLIS, TimeUnit.MILLISECONDS)
            .build()
        try {
            work.enqueue(request).result.get(10, TimeUnit.SECONDS)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var first: MainActivity
                scenario.onActivity { activity ->
                    first = activity
                    assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                }
                scenario.recreate()
                scenario.onActivity { activity ->
                    assertNotSame(first, activity)
                    first = activity
                    assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                }
                val notices = app.getSystemService(NotificationManager::class.java)
                val original = notices.activeNotifications.map { it.key }.toSet()
                val services = listOf(
                    VideoDownloadService::class.java, GalleryDownloadService::class.java,
                    AudioPlaybackService::class.java, RavenPlaybackService::class.java,
                )
                services.forEach { service ->
                    val started = app.startService(Intent(app, service))
                    assertEquals(service.name, started?.className)
                }
                if (Build.VERSION.SDK_INT >= 26) {
                    services.forEach { service ->
                        val started = app.startForegroundService(Intent(app, service))
                        assertEquals(service.name, started?.className)
                    }
                }
                val began = SystemClock.elapsedRealtime()
                runBlocking { delay(SwitchablePreferencesDataStore.DEFAULT_GATE_TIMEOUT_MS + 500L) }
                val waited = SystemClock.elapsedRealtime() - began
                assertFalse(app.runtimeReady)
                assertNull(GlobalContext.getOrNull())
                assertEquals(original, notices.activeNotifications.map { it.key }.toSet())
                assertEquals(0, StartupProbeWorker.runs.get())
                val attempts = checkNotNull(work.getWorkInfoById(request.id).get(10, TimeUnit.SECONDS)).runAttemptCount
                assertTrue(attempts > 0)
                runner.releaseLease()
                runBlocking {
                    withTimeout(45_000) {
                        while (!app.runtimeReady) delay(50)
                        val router = GlobalContext.get().get<SwitchablePreferencesDataStore>()
                        assertEquals(true, router.data.first()[SettingsKeys.PRIVACY_SCREEN_SECURE])
                        assertFalse(router.isUsingEmergencyStore)
                        while (work.getWorkInfoById(request.id).get(10, TimeUnit.SECONDS)?.state != WorkInfo.State.SUCCEEDED) {
                            delay(100)
                        }
                    }
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    assertNotSame(first, activity)
                    assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                }
                assertEquals(1, StartupProbeWorker.runs.get())
                instrumentation.sendStatus(2, Bundle().apply {
                    putString("foregroundServices", if (Build.VERSION.SDK_INT >= 26) services.size.toString() else "0")
                    putString("servicesWhileBlocked", services.size.toString())
                    putString("startupWaitMs", waited.toString())
                    putString("workerAttemptsWhileBlocked", attempts.toString())
                    putString("workerRuns", StartupProbeWorker.runs.get().toString())
                })
            }
        } finally {
            runner.releaseLease()
            work.cancelWorkById(request.id)
        }
    }
}
