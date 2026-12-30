package com.raven.app.v2

import android.content.Context
import android.net.ConnectivityManager
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import com.raven.app.RavenApplication
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.model.SiteId
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.download.DownloadWakeup
import com.raven.app.core.media.download.awaitDownloadWakeupFinished
import com.raven.app.core.media.download.downloadWakeupResult
import com.raven.app.core.media.download.enqueueDownloadWakeup
import com.raven.app.shared.bridge.BundledWasm
import com.raven.app.shared.bridge.RavenCoreBridge
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.android.ext.android.getKoin
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "RavenV2Audio"
internal const val AUDIO_JOB_ID = "audio_id"

private data class DevicePrivacy(
    val global: Boolean,
    val privateSites: List<String>,
    val hiddenSites: List<String>,
) {
    fun applyTo(bridge: RavenCoreBridge) = bridge.setPlatformPrivacy(global, privateSites, hiddenSites)
}

// A cold worker and the shell must share the same database listener, privacy state and HTTP pool.
internal object AndroidV2Core {
    private val opening = Mutex()
    private val loading = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var verifiedSites: Map<String, BundledWasm>? = null

    // APK assets are immutable for this process. Cache only descriptors, never code or sessions.
    suspend fun catalog(context: Context): Map<String, BundledWasm> = loading.withLock {
        verifiedSites ?: AndroidRavenV2Runtime.discoverAvailableSites(context.applicationContext).also {
            check(it.isNotEmpty()) { "未找到通过校验的站点插件，请检查安装包。" }
            verifiedSites = it
        }
    }

    @Volatile private var accounts: AndroidPageAccounts? = null
    private var core: RavenCoreBridge? = null

    suspend fun open(context: Context): RavenCoreBridge = opening.withLock {
        core?.let { return@withLock it }
        val db = context.getDatabasePath("raven-v2.db").also { it.parentFile?.mkdirs() }
        val bridge = RavenCoreBridge.open(db.absolutePath)
        try {
            val application = context.applicationContext as? RavenApplication
            bridge.configureAudioDownloads(context.noBackupFilesDir.resolve("offline-v2").absolutePath)
            if (application != null) {
                val reader = AndroidPageAccounts(application)
                bridge.setAccountPort(reader::read)
                val store = application.getKoin().get<SettingsDataStore>()
                val policy = store.settings.map { settings ->
                    DevicePrivacy(
                        settings.incognitoMode,
                        settings.incognitoSiteIds.toList(),
                        settings.hiddenSiteIds.map { it.value },
                    )
                }.distinctUntilChanged()
                // Install the current restrictions before exposing the bridge to UI or workers.
                policy.first().applyTo(bridge)
                scope.launch {
                    while (true) {
                        try {
                            policy.collect { it.applyTo(bridge) }
                            return@launch
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            RavenLog.w(TAG, "Platform privacy unavailable: ${error.javaClass.simpleName}")
                            val all = (SiteId.ALL_LIVE + SiteId.FROZEN).map { it.value }
                            bridge.setPlatformPrivacy(true, emptyList(), all)
                            delay(30_000L)
                        }
                    }
                }
                accounts = reader
            }
        } catch (error: Throwable) {
            bridge.close()
            throw error
        }
        core = bridge
        val app = context.applicationContext
        scope.launch { schedule(app, bridge) }
        scope.launch { watchSubscriptionWork(app, bridge) }
        bridge
    }

    private suspend fun schedule(context: Context, bridge: RavenCoreBridge) {
        while (true) {
            try {
                bridge.scheduleFileDownloads { id, delayMs ->
                    scheduleAudioWork(context, id, delayMs)
                    awaitDownloadWakeupFinished(context, id)
                }
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                RavenLog.w(TAG, "File queue scheduling failed: ${error.javaClass.simpleName}")
                delay(30_000L)
            }
        }
    }

    suspend fun load(context: Context, bridge: RavenCoreBridge, entry: BundledWasm) {
        // An account may need the platform registry. Public plugins and cold workers must not wait for it.
        accounts?.prepare(SiteId(entry.id))
        loading.withLock {
            syncSystemProxy(context, bridge)
            if (bridge.listPlugins().any(entry::matches)) return@withLock
            val override = File(context.filesDir, "v2-plugins").resolve(entry.filename)
            val asset = { context.assets.open("v2-plugins/${entry.filename}") }
            if (override.isFile) {
                entry.load(bridge, override.inputStream(), fallback = asset)
            } else {
                entry.load(bridge, asset())
            }
        }
    }

    fun syncSystemProxy(context: Context, bridge: RavenCoreBridge) {
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val proxyInfo = cm?.defaultProxy
            val host = proxyInfo?.host?.trim().takeIf { !it.isNullOrEmpty() }
                ?: System.getProperty("http.proxyHost")?.trim().takeIf { !it.isNullOrEmpty() }
            val port = proxyInfo?.port?.takeIf { it > 0 }
                ?: System.getProperty("http.proxyPort")?.toIntOrNull()?.takeIf { it > 0 }
            val bypassHosts = proxyInfo?.exclusionList?.toList().orEmpty()
                .map(String::trim)
                .filter(String::isNotEmpty)
            if (host != null && port != null) {
                bridge.setSystemProxy("http://$host:$port", bypassHosts)
            } else {
                bridge.setSystemProxy(null, emptyList())
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            RavenLog.w(TAG, "Failed to sync Android system proxy to Rust core", e)
        }
    }
}

internal suspend fun scheduleAudioWork(context: Context, id: String, delayMs: Long) {
    val request = OneTimeWorkRequestBuilder<AndroidAudioWorker>()
        .setInputData(workDataOf(AUDIO_JOB_ID to id))
    enqueueDownloadWakeup(context, id, delayMs, DownloadWakeup.QUEUE_WAKEUP, request).await()
}

class AndroidAudioWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString(AUDIO_JOB_ID) ?: return@withContext Result.failure()
        val done = try {
            val bridge = AndroidV2Core.open(applicationContext)
            bridge.handleFileWakeup(id) { siteId ->
                val catalog = AndroidV2Core.catalog(applicationContext)
                AndroidV2Core.load(applicationContext, bridge, catalog.getValue(siteId))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            RavenLog.w(TAG, "File worker interrupted: ${error.javaClass.simpleName}")
            false
        }
        downloadWakeupResult(done)
    }
}
