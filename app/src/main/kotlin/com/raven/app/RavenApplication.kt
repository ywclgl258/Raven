package com.raven.app

import android.app.Application
import android.view.View
import androidx.core.view.doOnPreDraw
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.RustCoreStartupVerifier
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.RavenDatabase
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.datastore.SwitchablePreferencesDataStore
import com.raven.app.core.database.datastore.activateSqlitePreferenceStore
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.reader.SrBitmapCache
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.network.ApplicationScope
import com.raven.app.core.network.NetworkMonitor
import com.raven.app.core.network.SessionCacheInvalidationBinding
import com.raven.app.core.network.SiteConnectionWarmer
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.suspendRunCatching
import com.raven.app.feature.settings.AppLockSessionCoordinator
import com.raven.app.feature.settings.EhTagTranslationSyncer
import com.raven.app.feature.settings.PrivateSpaceCoordinator
import com.raven.app.feature.settings.StartupUpdateController
import com.raven.app.feature.settings.RemoteMirrorConfigSyncer
import com.raven.app.feature.settings.SiteCatalogSyncer
import com.raven.app.feature.settings.syncIfDue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.koin.android.ext.android.getKoin
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.workmanager.factory.KoinWorkerFactory
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin

/**
 * Application entry point for Raven (`渡鸦`).
 *
 * Startup responsibilities:
 * 1. Installs [RavenDiagnostics] first so a crash during startup is still recorded.
 * 2. Initializes host Koin modules + WorkManager factory.
 * 3. Installs Coil 3's [SingletonImageLoader] backed by Koin's single site-partitioned [ImageLoader].
 * 4. Starts [NetworkMonitor] for IPv4/proxy/route-epoch invalidation and metered-network tracking.
 * 5. Runs [StorageRootManager.applyPendingOnColdStart] on [ApplicationScope] BEFORE starting
 *    [DownloadCoordinator], ensuring deferred storage switches and reinstall adoption complete
 *    before Media3 caches or disk sidecars open.
 */
class RavenApplication : Application(), SingletonImageLoader.Factory, Configuration.Provider {
    private val firstFrame = CompletableDeferred<Unit>()
    @Volatile private var privateSpaceRef: PrivateSpaceCoordinator? = null

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(KoinWorkerFactory())
            .build()

    /** Rust-owned preference store, separate from Room's [RavenDatabase.DATABASE_NAME]. */
    private val preferencesDatabaseName: String
        get() = "${RavenDatabase.DATABASE_NAME.removeSuffix(".db")}_preferences.db"

    internal fun observeFirstFrame(view: View) {
        if (!firstFrame.isCompleted) {
            view.doOnPreDraw { it.post { firstFrame.complete(Unit) } }
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (android.os.Build.VERSION.SDK_INT >= 28 && android.os.Process.isIsolated()) return

        // Diagnostics first: everything below can fail and must land in the rolling log.
        runCatching {
            RavenDiagnostics.install(
                context = this,
                info = ravenBuildInfo(),
                debuggable = BuildConfig.DEBUG,
            )
        }
        RavenLog.breadcrumb(TAG, "onCreate begin")

        // Koin can resolve long-lived database flows during authentication setup.
        // Select the host backend before those flows or a migration bind to it.
        RustCoreStartupVerifier.requireReady(requirePlugins = BuildConfig.RUST_PLUGINS, requireSqlite = BuildConfig.RUST_SQLITE)
        if (GlobalContext.getOrNull() == null) {
            startKoin {
                androidContext(this@RavenApplication)
                modules(allRavenKoinModules)
            }
        }
        RavenLog.breadcrumb(TAG, "Koin ready")

        SingletonImageLoader.setSafe(this)

        val koin = getKoin()
        val lockCoordinator = koin.get<AppLockSessionCoordinator>()
        val foreground = MutableStateFlow(false)
        lockCoordinator.attach(this) { visible ->
            privateSpaceRef?.onForegroundChanged(visible)
            foreground.value = visible
        }
        val applicationScope = koin.get<ApplicationScope>()
        val networkMonitor = koin.get<NetworkMonitor>()
        runCatching { networkMonitor.start(applicationScope) }
            .onFailure { RavenLog.w(TAG, "Failed to start NetworkMonitor", it) }

        val dispatchers = koin.get<AppDispatchers>()

        // Runs first on IO: the gated preference router blocks settings reads/writes until this
        // selects the backend, so nothing can observe the legacy store before the switch.
        applicationScope.launch(dispatchers.io) {
            val router = koin.get<SwitchablePreferencesDataStore>()
            if (BuildConfig.RUST_SQLITE) {
                suspendRunCatching {
                    // Dedicated Rust-owned preference database. Never the live Room file:
                    // P4 forbids Room and a second SQLite stack writing the same database.
                    val outcome = activateSqlitePreferenceStore(
                        router = router,
                        databaseFile = getDatabasePath(preferencesDatabaseName),
                        preferencesFile = SettingsDataStore.preferencesFile(this@RavenApplication),
                    )
                    RavenLog.i(TAG, "Preference import: $outcome; using Rust preference store")
                }.onFailure {
                    RavenLog.w(TAG, "Preference import failed; activating emergency in-memory store", it)
                    router.activateEmergencyInMemory()
                }
            } else {
                RavenLog.w(TAG, "RUST_SQLITE disabled; activating emergency in-memory preference store")
                router.activateEmergencyInMemory()
            }
        }

        applicationScope.launch(dispatchers.io) {
            // Resolve PrivateSpaceCoordinator off the main thread so database/storage setup never
            // delays the first frame, then bind and sync foreground state on Main.
            val privateSpace = koin.get<PrivateSpaceCoordinator>()
            launch(dispatchers.main) {
                privateSpaceRef = privateSpace
                privateSpace.onForegroundChanged(foreground.value)
            }
            // DB-backed and media singletons are resolved on IO so constructing Room, the site
            // registry, DownloadCoordinator, and TagDictionary never delays the first frame.
            val preferencesRepository = koin.get<PreferencesRepository>()
            val siteRegistry = koin.get<SiteRegistry>()
            val catalog = koin.get<SiteCatalogSyncer>()
            val sites = koin.get<SiteBootstrap>()
            launch {
                suspendRunCatching {
                    val settings = preferencesRepository.currentSettings()
                    val candidate = settings.startupDefaultSiteId
                        ?.takeIf { it.isLive && it !in settings.hiddenSiteIds }
                        ?: settings.activeSiteId.takeIf { it.isLive && it !in settings.hiddenSiteIds }
                    if (candidate != null && !settings.isIncognitoForSite(candidate)) {
                        koin.getOrNull<SiteConnectionWarmer>()?.warmSite(candidate, preconnectPrimary = true)
                    }
                }.onFailure { RavenLog.i(TAG, "Skipped startup site preconnect (${it.javaClass.simpleName})") }
            }
            launch {
                sites.start(catalog)
                if (sites.state.value != SiteStartup.READY) return@launch
                firstFrame.await()
                foreground.filter { it }.collect {
                    suspendRunCatching { catalog.refresh() }
                        .onFailure { RavenLog.w(TAG, "Keeping installed site catalog", it) }
                }
            }
            val storageRootManager = koin.get<StorageRootManager>()
            val audioController = koin.get<AudioPlaybackController>()

            // Constructing this binding attaches the Vault account-change listener. It is resolved
            // explicitly because Koin eager singletons require AndroidContext in JVM graph tests.
            runCatching { koin.get<SessionCacheInvalidationBinding>() }
                .onFailure { RavenLog.w(TAG, "Failed to attach session cache invalidation", it) }

            // Finish a restore interrupted between its Room commit and its settings write before
            // anything reads AppSettings, so the app never boots with restored data + stale settings.
            suspendRunCatching { koin.get<BackupDataRepository>().recoverPendingSettings() }
                .onFailure { RavenLog.w(TAG, "Failed to recover pending backup restore settings", it) }

            launch(dispatchers.io) {
                preferencesRepository.settings.collect(lockCoordinator::onSettingsLoaded)
            }
            launch(dispatchers.main) {
                lockCoordinator.state.collect { lockState ->
                    audioController.setSafeCoverMode(lockState.safeCoverMode || lockState.isDecoySession)
                }
            }
            launch {
                suspendRunCatching {
                    if (sites.awaitNavigation() == SiteStartup.READY) applyStartupDefaultSiteOnColdStart(preferencesRepository, siteRegistry)
                }.onFailure { RavenLog.w(TAG, "Failed to apply startup default site", it) }
            }
            launch {
                firstFrame.await()
                suspendRunCatching {
                    koin.get<StartupUpdateController>().check(preferencesRepository.currentSettings().autoUpdateCheck)
                }.onFailure { RavenLog.w(TAG, "Startup update check failed", it) }
            }
            launch {
                firstFrame.await()
                observeLauncherShortcuts(
                    context = this@RavenApplication,
                    appearance = koin.get(),
                )
            }
            launch {
                firstFrame.await()
                if (sites.awaitNavigation() != SiteStartup.READY) return@launch
                suspendRunCatching { koin.get<RemoteMirrorConfigSyncer>().syncIfDue() }
                    .onFailure { RavenLog.w(TAG, "Failed to refresh site mirrors", it) }
            }
            launch {
                suspendRunCatching { storageRootManager.applyPendingOnColdStart() }
                    .onFailure { RavenLog.w(TAG, "Failed to apply pending storage location on cold start", it) }
                sites.awaitNavigation()
                firstFrame.await()
                runCatching { RavenDiagnostics.collectProcessExitReasons(this@RavenApplication) }
                    .onFailure { RavenLog.w(TAG, "Failed to collect process exit reasons", it) }
                suspendRunCatching { koin.get<DownloadCoordinator>().start() }
                    .onFailure { RavenLog.w(TAG, "Failed to start DownloadCoordinator", it) }
                suspendRunCatching { RavenBackgroundMaintenanceWorker.schedulePeriodic(this@RavenApplication) }
                    .onFailure { RavenLog.w(TAG, "Failed to schedule periodic background maintenance", it) }
            }
            launch {
                firstFrame.await()
                suspendRunCatching { koin.get<TagDictionaryRepository>().hydrateRuntimeDictionary() }
                    .onFailure { RavenLog.w(TAG, "Failed to hydrate TagDictionary on startup", it) }
                suspendRunCatching { koin.get<EhTagTranslationSyncer>().syncIfDue() }
                    .onFailure { RavenLog.w(TAG, "Failed to auto-sync EhTagTranslation dictionary", it) }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        SrBitmapCache.trimActiveMemory(level)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        getKoin().get()

    companion object {
        private const val TAG: String = "RavenApplication"
    }
}
