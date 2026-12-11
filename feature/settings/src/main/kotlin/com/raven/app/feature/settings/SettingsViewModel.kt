package com.raven.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.StorageRootManager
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

/**
 * Coordinates preferences and the state and actions of the settings hub.
 *
 * Preference writes live in `SettingsViewModelWrites.kt`; app-lock, cache, diagnostics and updater
 * actions live in `SettingsViewModelActions.kt` (same-package extensions, so call sites are unchanged).
 */
class SettingsViewModel(
    private val preferencesRepository: PreferencesRepository,
    internal val siteRegistry: SiteRegistry,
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
    internal val appLockCoordinator: AppLockSessionCoordinator? = null,
) : ViewModel() {
    internal val auxState = MutableStateFlow(SettingsAuxState(authSites = initialAuthSiteItems(siteRegistry)))
    internal val caches = SettingsCacheController(
        scope = viewModelScope,
        dispatchers = dispatchers,
        state = auxState,
        sites = siteRegistry,
        gallery = galleryPageRepository,
        playback = downloadCaches,
        images = imageLoader,
    )
    internal val pins = SettingsPinController(
        viewModelScope, dispatchers, auxState, preferencesRepository, privacyLockStore, appLockCoordinator,
    )
    internal val diagnostics = SettingsDiagnosticsController(viewModelScope, dispatchers, auxState, siteRegistry, networkDiagnostics)
    internal val updater = SettingsUpdateController(viewModelScope, auxState, ravenUpdater)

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

    private suspend fun refreshStorageStatus() {
        val status = try {
            storageRootManager.statusAsync()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            RavenLog.w("Settings", "storage status unavailable (${error.javaClass.simpleName})")
            null
        }
        auxState.update { it.copy(storageStatus = status) }
    }

    private suspend fun refreshAuthStatuses() {
        val items = withContext(dispatchers.io) { readAuthSiteItems(siteRegistry) }
        auxState.update { it.copy(authSites = items) }
    }

    internal fun acknowledgeFeedback(id: Long) {
        auxState.update { state ->
            if (state.pendingFeedback.firstOrNull()?.id == id) {
                state.copy(pendingFeedback = state.pendingFeedback.drop(1))
            } else state
        }
    }

    internal fun writePreference(successMessage: String? = null, write: suspend PreferencesRepository.() -> Unit) {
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
