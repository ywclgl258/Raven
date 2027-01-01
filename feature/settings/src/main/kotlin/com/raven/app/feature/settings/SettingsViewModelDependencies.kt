package com.raven.app.feature.settings

import coil3.ImageLoader
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.network.ConfigurableDohDns
import com.raven.app.core.network.MirrorLatencyWeightedSelector
import com.raven.app.core.network.NetworkDiagnostics
import com.raven.app.core.network.NetworkMonitor
import com.raven.app.core.network.SiteRotationMonitor
import com.raven.app.core.security.PrivacyLockStore
import com.raven.app.core.sitespi.SiteRegistry

/** [SettingsViewModel] 的仓储与运行时依赖。 */
internal data class SettingsViewModelDependencies(
    val preferencesRepository: PreferencesRepository,
    val siteRegistry: SiteRegistry,
    val galleryPageRepository: GalleryPageRepository,
    val storageRootManager: StorageRootManager,
    val networkDiagnostics: NetworkDiagnostics,
    val networkMonitor: NetworkMonitor,
    val ravenUpdater: RavenUpdater,
    val appInfo: RavenAppInfo,
    val dispatchers: AppDispatchers,
    val tagDictionaryRepository: TagDictionaryRepository? = null,
    val downloadCaches: DownloadCaches? = null,
    val imageLoader: ImageLoader? = null,
    val privacyLockStore: PrivacyLockStore? = null,
    val privateLibrary: PrivateLibraryAccess? = null,
    val appLockCoordinator: AppLockSessionCoordinator? = null,
    val dohDns: ConfigurableDohDns? = null,
    val rotationMonitor: SiteRotationMonitor? = null,
    val weightedSelector: MirrorLatencyWeightedSelector? = null,
)
