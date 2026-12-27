package com.raven.app

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.coreDatabaseModule
import com.raven.app.core.database.datastore.atomicPreferencesDataStore
import com.raven.app.core.media.coreMediaModule
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.RavenOkHttpPool
import com.raven.app.core.network.SiteErrorReporter
import com.raven.app.core.network.coreNetworkModule
import com.raven.app.core.security.SessionVault
import com.raven.app.core.security.coreSecurityModule
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.browse.browseFeatureModule
import com.raven.app.feature.library.libraryFeatureModule
import com.raven.app.feature.player.playerFeatureModule
import com.raven.app.feature.reader.readerFeatureModule
import com.raven.app.feature.settings.AppLockSessionCoordinator
import com.raven.app.feature.settings.FeedbackDiagnosticSource
import com.raven.app.feature.settings.RavenAppInfo
import com.raven.app.feature.settings.SiteCatalogSyncer
import com.raven.app.feature.settings.settingsFeatureModule
import com.raven.app.feature.settings.siteConfigPublicKey
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.Json
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.workmanager.dsl.workerOf
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Builds the initial [SiteRegistry] sorting all multi-bound [SitePlugin]s strictly by
 * [SiteId.ALL_LIVE] order and verifying all live sites (including the audio site) are
 * registered without duplicates.
 */
fun createOrderedSiteRegistry(plugins: Collection<SitePlugin>): SiteRegistry {
    val order = SiteId.ALL_LIVE.withIndex().associate { (index, id) -> id to index }
    val ordered = plugins.sortedBy { order[it.id] ?: Int.MAX_VALUE }
    val registry = SiteRegistry(ordered)
    val registeredIds = registry.allPlugins().map { it.id }
    val missing = SiteId.ALL_LIVE.filterNot { it in registeredIds }
    check(missing.isEmpty()) {
        "Missing live SitePlugin registrations: ${missing.joinToString { it.value }}"
    }
    check(registeredIds == SiteId.ALL_LIVE) {
        "Unexpected SiteRegistry ordering/contents: expected ${SiteId.ALL_LIVE.map { it.value }}, got ${registeredIds.map { it.value }}"
    }
    return registry
}

/**
 * Application-level Koin DI module per `ARCHITECTURE.md` §3.1–§3.2.
 *
 * - Creates the registry before the verified baseline is installed on the IO dispatcher.
 * - Provides [RavenAppInfo] sourced directly from `:app`'s generated [BuildConfig].
 * - Provides shared [TagDictionary.default].
 */
val appModule: Module = module {
    single<TagDictionary> { TagDictionary.default }

    single<RavenAppInfo> { ravenBuildInfo() }

    single<FeedbackDiagnosticSource> { RavenDiagnostics }
    single<SiteErrorReporter> { RavenDiagnostics }

    single<SiteRegistry> {
        val local = getAll<SitePlugin>()
        if (local.isEmpty()) SiteRegistry(emptyList()) else createOrderedSiteRegistry(local)
    }
    single {
        val settings = get<com.raven.app.core.database.datastore.SettingsDataStore>()
        SiteBootstrap(androidContext(), get(), get(), get(), get<RavenOkHttpPool>().externalDownloadClient, get()) { id ->
            settings.privacy.isIncognitoForSiteAsync(id.value)
        }
    }
    single {
        val context = androidContext()
        val http = get<HttpClientAdapter>()
        val sessions = get<SessionVault>()
        val runner = if (android.os.Build.VERSION.SDK_INT >= 29) IsolatedSiteRunner(context, http, sessions) else null
        SiteCatalogSyncer(
            client = get<RavenOkHttpPool>().externalApiClient,
            pacer = get(),
            store = atomicPreferencesDataStore(
                context.noBackupFilesDir.resolve("site_catalog.preferences_pb"),
                AtomicFiles::publish,
            ),
            registry = get(),
            publicKey = { context.assets.siteConfigPublicKey() },
            loadRule = get<SiteBootstrap>()::loadRule,
            loadRustRule = get<SiteBootstrap>()::loadRustRule,
            codeKey = { context.assets.siteConfigPublicKey("site-code-signing-public.der") },
            baseIndex = { context.assets.open("site-base-index.json").bufferedReader().use { it.readText() } },
            hostVersion = BuildConfig.VERSION_CODE.toLong(),
            inspect = if (android.os.Build.VERSION.SDK_INT >= 29 && runner != null) { descriptor, bundle ->
                Json.decodeFromString<SiteDescriptor>(runner.call(descriptor, bundle, "inspect", ""))
            } else null,
            inspectAccountMenu = if (android.os.Build.VERSION.SDK_INT >= 29 && runner != null) runner::accountMenu else null,
            inspectChannels = if (android.os.Build.VERSION.SDK_INT >= 29 && runner != null) { descriptor, bundle ->
                val reply = runner.call(descriptor, bundle, "inspect", "channels-v1")
                if (reply.startsWith("channels-v1\n")) {
                    Json.decodeFromString<Map<String, List<SiteSectionSpec>>>(reply.substringAfter('\n'))
                } else emptyMap()
            } else null,
            loadCode = if (android.os.Build.VERSION.SDK_INT >= 29 && runner != null) { original, bundle ->
                val auth = original.authProvider
                val provider = if (original.id.isLive && auth.credentialEndpoints.isNotEmpty()) {
                    SiteWorkerAuth(original, sessions) { login ->
                        runner.call(original.descriptor, bundle, "login", login.payload, login)
                    }
                } else auth
                val workerIncompatible = AtomicBoolean(false)
                PublicSitePlugin(
                    host = original,
                    signedOrigins = bundle.ownsOrigins,
                    needsHost = { workerIncompatible.get() || sessions.getChallengeSession(original.id) != null },
                    authProvider = provider,
                    onWorkerIncompatible = { workerIncompatible.set(true) },
                ) { operation, payload ->
                    runner.call(original.descriptor, bundle, operation, payload, index = original.videoSource?.publicIndex)
                }
            } else null,
        )
    }
    single {
        AppLockSessionCoordinator(
            privacyLockStore = get(),
            dispatchers = get(),
        )
    }

    single {
        BackgroundMaintenanceSources(
            preferencesRepository = get(),
            subscriptionSyncRunner = get(),
            maintenanceInbox = get(),
            seriesFollowSyncRunner = get(),
            subscriptions = get(),
        )
    }
    single {
        BackgroundMaintenanceTargets(
            downloads = get(),
            offlineCleanup = get(),
            storage = get(),
            privateLibrary = get(),
            webDavSyncClient = get(),
            webDavCredentialStore = get(),
            dispatchers = get(),
        )
    }

    workerOf(::RavenBackgroundMaintenanceWorker)
}

internal fun ravenBuildInfo(): RavenAppInfo = RavenAppInfo(
    versionName = BuildConfig.VERSION_NAME,
    versionCode = BuildConfig.VERSION_CODE.toLong(),
    isDebug = BuildConfig.DEBUG,
    packageName = BuildConfig.APPLICATION_ID,
    releaseCertSha256 = BuildConfig.RELEASE_CERT_SHA256.ifBlank { null },
)

/**
 * Host-only Koin graph loaded by [RavenApplication] and verified in `AppDiGraphTest`.
 */
val allRavenKoinModules: List<Module> = listOf(
    coreSecurityModule,
    coreNetworkModule,
    coreDatabaseModule(AtomicFiles::publish),
    coreMediaModule,
    browseFeatureModule,
    libraryFeatureModule,
    playerFeatureModule,
    readerFeatureModule,
    settingsFeatureModule,
    appModule,
)
