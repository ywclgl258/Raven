package com.raven.app.feature.settings

import android.content.res.AssetManager
import android.os.Build
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.storage.DuplicateSource
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.deleteLocalBookCompletely
import com.raven.app.core.network.ApplicationScope
import com.raven.app.core.network.RavenOkHttpPool
import com.raven.app.core.security.PrivacyLockStore
import com.raven.app.core.sitespi.ChallengeHtmlTransport
import com.raven.app.feature.settings.auth.WebViewChallengeHtmlTransport
import com.raven.app.feature.settings.lansync.AndroidLanSyncDiscoveryBridge
import com.raven.app.feature.settings.lansync.LanMediaCatalog
import com.raven.app.feature.settings.lansync.LanSyncClient
import com.raven.app.feature.settings.lansync.LanSyncDiscoveryBridge
import com.raven.app.feature.settings.lansync.LanSyncServer
import java.io.File
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module

fun AssetManager.siteConfigPublicKey(asset: String = "mirror-signing-public.der"): ByteArray? = try {
    open(asset).use { it.readBytes() }
} catch (_: java.io.FileNotFoundException) {
    RavenLog.i("SettingsServices", "Missing public key asset $asset")
    null
}

internal val settingsServicesModule: Module = module {
    includes(storageSettingsModule)
    single { StartupUpdateController(get<ApplicationScope>(), get()) }
    single<ChallengeHtmlTransport> {
        WebViewChallengeHtmlTransport(context = androidContext(), sessionStore = get())
    }
    single { LauncherAppearance(androidContext()) }
    single { PrivateSpaceCoordinator(get(named(PrivacyLockStore.PRIVATE_SPACE_PREFS_NAME)), get(), get()) }

    single {
        val assets = androidContext().assets
        RemoteMirrorConfigSyncer(
            client = get<RavenOkHttpPool>().externalApiClient,
            pacer = get(),
            store = get(),
            registry = get(),
            publicKey = { assets.siteConfigPublicKey() },
        )
    }

    single<BackupSafBridge> {
        AndroidBackupSafBridge(
            context = androidContext(),
            dispatchers = get(),
        )
    }

    single<ApkSignatureVerifier> {
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(androidContext())
        AndroidApkSignatureVerifier(
            context = androidContext(),
            appInfo = info,
        )
    }

    single {
        val appContext = androidContext()
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(appContext)
        val updatesDir = File(appContext.cacheDir, "updates")
        RavenUpdater(
            appInfo = info,
            metadataClient = get<RavenOkHttpPool>().externalApiClient,
            downloadClient = get<RavenOkHttpPool>().externalDownloadClient,
            updatesDir = updatesDir,
            signatureVerifier = get(),
            stateStore = FileUpdateStateStore(
                stateFile = File(updatesDir, "updater-state.json"),
                dispatchers = get(),
            ),
            dispatchers = get(),
        )
    }

    single {
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(androidContext())
        FeedbackClient(
            httpClient = FeedbackClient.diagnosticClient(get<RavenOkHttpPool>().externalApiClient),
            appInfo = info,
            dispatchers = get(),
        )
    }

    single {
        val appContext = androidContext()
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(appContext)
        EhTagTranslationSyncer(
            apiClient = get<RavenOkHttpPool>().externalApiClient,
            tagDictionaryRepository = get(),
            preferencesRepository = get(),
            appInfo = info,
            dispatchers = get(),
        )
    }

    single {
        val appContext = androidContext()
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(appContext)
        WebDavSyncClient(
            apiClient = get<RavenOkHttpPool>().externalApiClient,
            backupDataRepository = get(),
            backupCodec = get(),
            backupValidator = get(),
            preferencesRepository = get(),
            appInfo = info,
            dispatchers = get(),
            autoSyncScope = get<ApplicationScope>(),
        )
    }

    single<StorageMigrationExecutor> {
        val coordinator = get<DownloadCoordinator>()
        StorageMigrationExecutor { onProgress ->
            coordinator.migrateToSharedStorage(onProgress)
        }
    }

    single<DuplicateCopyDeleter> {
        val coordinator = get<DownloadCoordinator>()
        val localImporter = get<LocalLibraryImporter>()
        val shelfRepository = get<ShelfRepository>()
        val historyRepository = get<HistoryRepository>()
        DuplicateCopyDeleter { copy ->
            when (copy.source) {
                DuplicateSource.DOWNLOAD -> coordinator.delete(copy.id, sourceRoot = copy.sourceRoot)
                DuplicateSource.LOCAL -> deleteLocalBookCompletely(
                    bookId = copy.mediaId,
                    localLibraryImporter = localImporter,
                    shelfRepository = shelfRepository,
                    historyRepository = historyRepository,
                    favoriteRepository = getOrNull(),
                    bookmarkRepository = getOrNull(),
                )
            }
        }
    }

    single { com.raven.app.core.media.playback.VideoCachePackager(get()) }
    single {
        LanMediaCatalog(
            privateLibrary = get(),
            downloads = get(),
            storageRootManager = get(),
            videos = get(),
            galleries = get(),
            tempDir = androidContext().cacheDir,
        )
    }

    factory<LanSyncDiscoveryBridge> {
        AndroidLanSyncDiscoveryBridge(
            context = androidContext(),
            dispatchers = get(),
        )
    }

    factory {
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(androidContext())
        LanSyncServer(
            backupDataRepository = get(),
            backupValidator = get(),
            trustStore = get(),
            appVersion = info.versionName,
            dispatchers = get(),
            media = get(),
            defaultDeviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Raven 设备",
        )
    }

    factory {
        val info = getOrNull<RavenAppInfo>() ?: RavenAppInfo.fromContext(androidContext())
        LanSyncClient(
            backupDataRepository = get(),
            backupValidator = get(),
            trustStore = get(),
            appVersion = info.versionName,
            dispatchers = get(),
            media = get(),
            defaultDeviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Raven 设备",
        )
    }
}
