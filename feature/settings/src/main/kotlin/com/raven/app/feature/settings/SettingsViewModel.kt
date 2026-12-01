package com.raven.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.ThemeMode
import com.raven.app.core.network.NetworkDiagnostics
import com.raven.app.core.network.NetworkMonitor
import com.raven.app.core.security.PrivacyLockStore
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Coordinates preferences and the state and actions of the settings hub. */
class SettingsViewModel(
    private val preferencesRepository: PreferencesRepository,
    blockedTermsRepository: BlockedTermsRepository,
    private val siteRegistry: SiteRegistry,
    galleryPageRepository: GalleryPageRepository,
    private val storageRootManager: StorageRootManager,
    networkDiagnostics: NetworkDiagnostics,
    networkMonitor: NetworkMonitor,
    ravenUpdater: RavenUpdater,
    appInfo: RavenAppInfo,
    private val dispatchers: AppDispatchers,
    tagDictionaryRepository: TagDictionaryRepository? = null,
    downloadCaches: DownloadCaches? = null,
    imageLoader: ImageLoader? = null,
    privacyLockStore: PrivacyLockStore? = null,
    privateLibrary: PrivateLibraryAccess? = null,
    private val appLockCoordinator: AppLockSessionCoordinator? = null,
) : ViewModel() {
    private val auxState = MutableStateFlow(SettingsAuxState(authSites = initialAuthSiteItems(siteRegistry)))
    private val caches = SettingsCacheController(
        scope = viewModelScope,
        dispatchers = dispatchers,
        state = auxState,
        sites = siteRegistry,
        gallery = galleryPageRepository,
        playback = downloadCaches,
        images = imageLoader,
    )
    private val pins = SettingsPinController(viewModelScope, dispatchers, auxState, preferencesRepository, privacyLockStore)
    private val diagnostics = SettingsDiagnosticsController(viewModelScope, dispatchers, auxState, siteRegistry, networkDiagnostics)
    private val updater = SettingsUpdateController(viewModelScope, auxState, ravenUpdater)

    val uiState: StateFlow<SettingsUiState> = settingsUiState(
        scope = viewModelScope,
        preferences = preferencesRepository,
        blockedTerms = blockedTermsRepository,
        sites = siteRegistry,
        networkMonitor = networkMonitor,
        appInfo = appInfo,
        tagDictionary = tagDictionaryRepository,
        privateLibrary = privateLibrary,
        appLockCoordinator = appLockCoordinator,
        auxState = auxState,
    )

    init {
        refreshOverview()
    }

    /** Refreshes transient settings data, including on resume after account or storage changes. */
    fun refreshOverview() {
        refreshAuthStatuses()
        refreshReadingCacheStats()
        refreshMediaCacheStats()
        refreshPinStatus()
        refreshStorageStatus()
    }

    fun setThemeMode(mode: ThemeMode) = writePreference { setThemeMode(mode) }
    fun setDynamicColorEnabled(enabled: Boolean) = writePreference { setDynamicColorEnabled(enabled) }
    fun setReduceTransparency(enabled: Boolean) = writePreference { setReduceTransparency(enabled) }
    fun setUiSoundEffectsEnabled(enabled: Boolean) = writePreference { setUiSoundEffectsEnabled(enabled) }
    fun setTranslateTags(enabled: Boolean) = writePreference { setTranslateTags(enabled) }

    fun setAutoFullscreen(enabled: Boolean) = writePreference { setAutoFullscreen(enabled) }

    fun setPreferredQuality(quality: String) = writePreference { setPreferredQuality(quality) }

    fun setDefaultPlaybackSpeed(speed: Float) {
        val snapped = SettingsFormatters.snapPlaybackSpeed(speed)
        writePreference { setDefaultPlaybackSpeed(snapped) }
    }

    fun setStreamCacheEnabled(enabled: Boolean) = writePreference { setStreamCacheEnabled(enabled) }

    fun setSeekCacheEnabled(enabled: Boolean) = writePreference { setSeekCacheEnabled(enabled) }

    fun setBlockedTermsEnabled(enabled: Boolean) = writePreference { setBlockedTermsEnabled(enabled) }

    fun setBlockTagsGlobally(enabled: Boolean) = writePreference { setBlockTagsGlobally(enabled) }

    fun setAutoplayVideo(enabled: Boolean) = writePreference { setAutoplayVideo(enabled) }

    fun setBackgroundAudioPlayback(enabled: Boolean) = writePreference { setBackgroundAudioPlayback(enabled) }

    fun setReaderTapZonesEnabled(enabled: Boolean) = writePreference { setReaderTapZonesEnabled(enabled) }

    fun setReaderShowStatusBar(enabled: Boolean) = writePreference { setReaderShowStatusBar(enabled) }

    fun setReaderPrefetchPages(pages: Int) = writePreference { setReaderPrefetchPages(pages) }

    fun setReaderMemoryBudgetMb(budgetMb: Int) = writePreference { setReaderMemoryBudgetMb(budgetMb) }

    fun setReaderAutoSplitWidePages(enabled: Boolean) = writePreference { setReaderAutoSplitWidePages(enabled) }

    fun setImageLoadConcurrency(threads: Int) = writePreference { setImageLoadConcurrency(threads) }

    fun setOfflineCleanup(policy: OfflineAutoCleanupPolicy) = writePreference { setOfflineCleanup(policy) }

    fun setSeriesRetentionMaxChapters(maxChapters: Int) = writePreference {
        setSeriesRetentionMaxChapters(maxChapters.coerceAtLeast(0))
    }

    fun setAutoDeleteReadChapters(enabled: Boolean) = writePreference { setAutoDeleteReadChapters(enabled) }

    fun setSeriesAutoCacheCount(count: Int) = writePreference { setSeriesAutoCacheCount(count) }

    fun setBackgroundSubscriptionSync(enabled: Boolean) = writePreference { setBackgroundSubscriptionSync(enabled) }

    fun setUpdateNotificationsEnabled(enabled: Boolean) = writePreference { setUpdateNotificationsEnabled(enabled) }

    fun refreshPinStatus() = pins.refreshPinStatus()

    fun configureAppPin(
        pin: String,
        onResult: (Boolean) -> Unit = {},
        currentPin: String? = null,
        biometricVerified: Boolean = false,
    ): Boolean = pins.configureAppPin(pin, onResult, currentPin, biometricVerified)

    fun clearAppPin(
        currentPin: String? = null,
        biometricVerified: Boolean = false,
        onResult: (Boolean) -> Unit = {},
    ) = pins.clearAppPin(currentPin, biometricVerified, onResult)

    fun setAppLockEnabled(
        enabled: Boolean,
        currentPin: String? = null,
        biometricVerified: Boolean = false,
        onResult: (Boolean) -> Unit = {},
    ) = pins.setAppLockEnabled(enabled, currentPin, biometricVerified, onResult)

    fun configureDecoyPin(
        decoyPin: String,
        currentMainPin: String? = null,
        biometricVerified: Boolean = false,
        onResult: (Boolean) -> Unit = {},
    ): Boolean = pins.configureDecoyPin(decoyPin, currentMainPin, biometricVerified, onResult)

    fun clearDecoyPin(
        currentMainPin: String? = null,
        biometricVerified: Boolean = false,
        onResult: (Boolean) -> Unit = {},
    ) = pins.clearDecoyPin(currentMainPin, biometricVerified, onResult)

    fun setAppLockTimeoutSeconds(seconds: Int) = writePreference { setAppLockTimeoutSeconds(seconds) }

    fun setPrivacyScreenSecure(enabled: Boolean) = writePreference { setPrivacyScreenSecure(enabled) }
    fun setIncognitoMode(enabled: Boolean) = writePreference { setIncognitoMode(enabled) }
    fun setSiteIncognito(siteId: SiteId, enabled: Boolean) = writePreference { setSiteIncognito(siteId, enabled) }
    fun setSafeCoverMode(enabled: Boolean) {
        appLockCoordinator?.setSafeCoverMode(enabled)
    }

    fun resetAllFeatureTutorials() {
        viewModelScope.launch(dispatchers.io) {
            preferencesRepository.resetAllTutorials()
            auxState.update { it.copy(feedbackMessage = "已重置全部功能新手引导，重新进入对应页面即可再次查看") }
        }
    }

    fun refreshMediaCacheStats() = caches.refreshMedia()
    fun clearStreamingCache() = caches.clearStreaming()
    fun clearSeekCaches() = caches.clearSeek()
    fun clearStreamingAndSeekCaches() = caches.clearStreamingAndSeek()
    fun clearImageCache() = caches.clearImages()
    fun clearAllCaches() = caches.clearAll()
    fun refreshReadingCacheStats() = caches.refreshReading()
    fun clearAllReadingCaches() = caches.clearReading()

    fun setDownloadUnmeteredOnly(enabled: Boolean) = writePreference { setDownloadUnmeteredOnly(enabled) }

    fun refreshStorageStatus() {
        viewModelScope.launch {
            val status = runCatching { storageRootManager.statusAsync() }.getOrNull()
            auxState.update { it.copy(storageStatus = status) }
        }
    }

    fun setStartupDefaultSiteId(siteId: SiteId?) {
        if (siteId != null && siteRegistry.get(siteId) == null) return
        writePreference { setStartupDefaultSiteId(siteId) }
    }

    fun refreshAuthStatuses() {
        viewModelScope.launch {
            val items = withContext(dispatchers.io) {
                siteRegistry.allPlugins().filter { it.authProvider.mode != AuthMode.None }.map { plugin ->
                    val state = runCatching { plugin.authProvider.currentAuthState() }
                        .getOrDefault(AuthState(isAuthenticated = false))
                    AuthSiteAccountItem(plugin.descriptor, plugin.authProvider.mode, state)
                }
            }
            auxState.update { it.copy(authSites = items) }
        }
    }

    fun prepareDiagnosticsSnapshot(siteId: SiteId? = null) =
        diagnostics.prepareDiagnosticsSnapshot(siteId ?: uiState.value.settings.activeSiteId)

    fun runLiveNetworkDiagnostics(siteId: SiteId? = null) = diagnostics.runLiveNetworkDiagnostics(
        siteId ?: auxState.value.diagnostics.selectedSiteId ?: uiState.value.settings.activeSiteId,
    )

    fun resetMirrorLease(siteId: SiteId) = diagnostics.resetMirrorLease(siteId)

    fun setAutoUpdateCheck(enabled: Boolean) = writePreference { setAutoUpdateCheck(enabled) }
    fun checkForUpdates(manual: Boolean = true) = updater.checkForUpdates(manual)
    fun downloadAvailableUpdate() = updater.downloadAvailableUpdate()
    fun dismissUpdateSheet() = updater.dismissUpdateSheet()

    fun clearFeedback() {
        auxState.update { it.copy(feedbackMessage = null) }
    }

    private fun writePreference(write: suspend PreferencesRepository.() -> Unit) {
        viewModelScope.launch { preferencesRepository.write() }
    }
}
