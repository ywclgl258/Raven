package com.raven.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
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
import com.raven.app.core.sitespi.SiteRegistry
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Coordinates preferences and the state and actions of the settings hub. */
class SettingsViewModel(
    private val preferencesRepository: PreferencesRepository,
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
    private val pins = SettingsPinController(
        viewModelScope, dispatchers, auxState, preferencesRepository, privacyLockStore, appLockCoordinator,
    )
    private val diagnostics = SettingsDiagnosticsController(viewModelScope, dispatchers, auxState, siteRegistry, networkDiagnostics)
    private val updater = SettingsUpdateController(viewModelScope, auxState, ravenUpdater)

    val uiState: StateFlow<SettingsUiState> = settingsUiState(
        scope = viewModelScope,
        preferences = preferencesRepository,
        sites = siteRegistry,
        networkMonitor = networkMonitor,
        appInfo = appInfo,
        tagDictionary = tagDictionaryRepository,
        privateLibrary = privateLibrary,
        appLockCoordinator = appLockCoordinator,
        auxState = auxState,
    )

    internal val feedbackEvents = auxState.map { it.pendingFeedback.firstOrNull() }.distinctUntilChanged()
    private val overviewRequests = MutableStateFlow(0L)
    private var firstResume = true

    init {
        viewModelScope.launch {
            overviewRequests.collectLatest {
                coroutineScope {
                    launch { refreshAuthStatuses() }
                    launch { caches.refreshReadingStats() }
                    launch { caches.refreshMediaStats() }
                    launch { pins.readPinStatus() }
                    launch { refreshStorageStatus() }
                }
            }
        }
    }

    internal fun onScreenResumed() {
        if (firstResume) firstResume = false else refreshOverview()
    }

    fun refreshOverview() { overviewRequests.update { it + 1 } }

    fun setThemeMode(mode: ThemeMode) = writePreference { setThemeMode(mode) }
    fun setDynamicColorEnabled(enabled: Boolean) = writePreference { setDynamicColorEnabled(enabled) }
    fun setReduceTransparency(enabled: Boolean) = writePreference { setReduceTransparency(enabled) }
    fun setReduceMotion(enabled: Boolean) = writePreference { setReduceMotion(enabled) }
    fun setHapticFeedbackEnabled(enabled: Boolean) = writePreference { setHapticFeedbackEnabled(enabled) }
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
    fun setAutoplayVideo(enabled: Boolean) = writePreference { setAutoplayVideo(enabled) }
    fun setBackgroundAudioPlayback(enabled: Boolean) = writePreference { setBackgroundAudioPlayback(enabled) }

    fun setAutoPipEnabled(enabled: Boolean) = writePreference { setAutoPipEnabled(enabled) }
    fun setReaderTapZonesEnabled(enabled: Boolean) = writePreference { setReaderTapZonesEnabled(enabled) }
    fun setReaderShowStatusBar(enabled: Boolean) = writePreference { setReaderShowStatusBar(enabled) }
    fun setReaderPrefetchPages(pages: Int) = writePreference { setReaderPrefetchPages(pages) }
    fun setReaderMemoryBudgetMb(budgetMb: Int) = writePreference { setReaderMemoryBudgetMb(budgetMb) }
    fun setReaderAutoSplitWidePages(enabled: Boolean) = writePreference { setReaderAutoSplitWidePages(enabled) }
    fun setReaderImageUpscaleScale(factor: Int) = writePreference { setReaderImageUpscaleScale(factor) }
    fun setImageLoadConcurrency(threads: Int) = writePreference { setImageLoadConcurrency(threads) }
    fun setOfflineCleanup(policy: OfflineAutoCleanupPolicy) = writePreference { setOfflineCleanup(policy) }
    fun setSeriesRetentionMaxChapters(maxChapters: Int) = writePreference {
        setSeriesRetentionMaxChapters(maxChapters.coerceAtLeast(0))
    }
    fun setAutoDeleteReadChapters(enabled: Boolean) = writePreference { setAutoDeleteReadChapters(enabled) }
    fun setSeriesAutoCacheCount(count: Int) = writePreference { setSeriesAutoCacheCount(count) }
    fun setBackgroundSubscriptionSync(enabled: Boolean) = writePreference { setBackgroundSubscriptionSync(enabled) }
    fun setUpdateNotificationsEnabled(enabled: Boolean) = writePreference { setUpdateNotificationsEnabled(enabled) }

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

    fun setAppLockTimeoutSeconds(seconds: Int) = writePreference {
        if (appLockCoordinator?.state?.value?.allowsOwnerAccess != false) setAppLockTimeoutSeconds(seconds)
    }

    fun setPrivacyScreenSecure(enabled: Boolean) = writePreference { setPrivacyScreenSecure(enabled) }
    fun setIncognitoMode(enabled: Boolean) = writePreference { setIncognitoMode(enabled) }
    fun setSiteIncognito(siteId: SiteId, enabled: Boolean) = writePreference { setSiteIncognito(siteId, enabled) }
    fun setSafeCoverMode(enabled: Boolean) {
        appLockCoordinator?.setSafeCoverMode(enabled)
    }

    fun resetAllFeatureTutorials() = writePreference("已重置全部功能新手引导，重新进入对应页面即可再次查看") {
        resetAllTutorials()
    }

    fun clearStreamingCache() = caches.clearStreaming()
    fun clearSeekCaches() = caches.clearSeek()
    fun clearStreamingAndSeekCaches() = caches.clearStreamingAndSeek()
    fun clearImageCache() = caches.clearImages()
    fun clearAllCaches() = caches.clearAll()
    fun clearAllReadingCaches() = caches.clearReading()

    fun setDownloadUnmeteredOnly(enabled: Boolean) = writePreference { setDownloadUnmeteredOnly(enabled) }

    private suspend fun refreshStorageStatus() {
        val status = try {
            storageRootManager.statusAsync()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        auxState.update { it.copy(storageStatus = status) }
    }

    fun setStartupDefaultSiteId(siteId: SiteId?) {
        if (siteId != null && siteRegistry.get(siteId) == null) return
        writePreference { setStartupDefaultSiteId(siteId) }
    }

    private suspend fun refreshAuthStatuses() {
        val items = withContext(dispatchers.io) { readAuthSiteItems(siteRegistry) }
        auxState.update { it.copy(authSites = items) }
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

    internal fun acknowledgeFeedback(id: Long) {
        auxState.update { state ->
            if (state.pendingFeedback.firstOrNull()?.id == id) {
                state.copy(pendingFeedback = state.pendingFeedback.drop(1))
            } else state
        }
    }

    private fun writePreference(successMessage: String? = null, write: suspend PreferencesRepository.() -> Unit) {
        viewModelScope.launch {
            try {
                preferencesRepository.write()
                if (successMessage != null) auxState.update { it.withFeedback(successMessage) }
            } catch (_: IOException) {
                auxState.update { it.withFeedback("设置保存失败，请重试") }
            }
        }
    }
}
