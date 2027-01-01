package com.raven.app.feature.settings

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.model.TagDictionaryStats
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.network.NetworkMonitor
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

private data class NetworkSummary(
    val isMetered: Boolean,
    val isConnected: Boolean,
    val routeEpoch: Long,
    val copyDirect: Boolean,
    val backupMediaCdn: Boolean,
)

internal fun settingsUiState(
    scope: CoroutineScope,
    preferences: PreferencesRepository,
    sites: SiteRegistry,
    networkMonitor: NetworkMonitor,
    appInfo: RavenAppInfo,
    tagDictionary: TagDictionaryRepository?,
    privateLibrary: PrivateLibraryAccess?,
    appLockCoordinator: AppLockSessionCoordinator?,
    auxState: StateFlow<SettingsAuxState>,
): StateFlow<SettingsUiState> {
    val tagStats = tagDictionary?.observeStats() ?: flowOf(
        TagDictionaryStats(builtInCount = TagDictionary.default.builtInSize, communityCount = 0, customCount = 0),
    )
    val network = combine(
        networkMonitor.connectivity,
        networkMonitor.routeEpoch,
        networkMonitor.copyDirectEnabled,
        networkMonitor.backupMediaCdnEnabled,
    ) { connectivity, epoch, direct, backupCdn ->
        NetworkSummary(connectivity.isMetered, connectivity.isConnected, epoch, direct, backupCdn)
    }
    val visibility = privateLibrary?.observe() ?: flowOf<PrivateLibraryVisibility?>(null)
    val lockSession = appLockCoordinator?.state ?: flowOf(AppLockSessionState())
    val settingsAndVisibility = combine(preferences.settings, visibility, lockSession, sites.catalog) { settings, policy, lockState, _ ->
        Triple(settings, policy, lockState)
    }

    return combine(settingsAndVisibility, tagStats, network, auxState) { (settings, policy, lockState), dictStats, net, aux ->
        val visiblePlugins = sites.allPlugins().filter { policy?.allowsSite(it.id) != false }
        val activePlugin = visiblePlugins.firstOrNull { it.id == settings.activeSiteId }
            ?: visiblePlugins.firstOrNull()
            ?: sites.get(settings.activeSiteId)
            ?: sites.allPlugins().firstOrNull()
        SettingsUiState(
            settings = settings,
            activeSite = activePlugin?.descriptor,
            activeSiteSupportsAuth = activePlugin != null && activePlugin.authProvider.mode != AuthMode.None,
            tagDictionaryStats = dictStats,
            authSites = aux.authSites.filter { sites.get(it.descriptor.id) != null && policy?.allowsSite(it.descriptor.id) != false },
            allSites = settings.sortSitesByUsage(visiblePlugins.map { it.descriptor }) { it.id },
            readingCache = aux.readingCache,
            mediaCache = aux.mediaCache,
            hasAppPin = aux.hasAppPin,
            hasDecoyPin = aux.hasDecoyPin,
            safeCoverMode = lockState.safeCoverMode || lockState.isDecoySession,
            isDecoySession = lockState.isDecoySession,
            storageStatus = aux.storageStatus,
            isMeteredNetwork = net.isMetered,
            isConnectedNetwork = net.isConnected,
            routeEpoch = net.routeEpoch,
            copyDirectEnabled = net.copyDirect,
            backupMediaCdnEnabled = net.backupMediaCdn,
            diagnostics = aux.diagnostics,
            updateState = aux.updateState,
            appInfo = appInfo,
            feedbackMessage = aux.pendingFeedback.firstOrNull()?.message,
        )
    }.stateIn(
        scope = scope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SettingsUiState(
            copyDirectEnabled = networkMonitor.copyDirectEnabled.value,
            backupMediaCdnEnabled = networkMonitor.backupMediaCdnEnabled.value,
            allSites = sites.allDescriptors(),
            authSites = initialAuthSiteItems(sites),
            appInfo = appInfo,
        ),
    )
}

internal fun initialAuthSiteItems(sites: SiteRegistry): List<AuthSiteAccountItem> =
    sites.allPlugins()
        .filter { it.authProvider.mode != AuthMode.None }
        .map { AuthSiteAccountItem(descriptor = it.descriptor, authMode = it.authProvider.mode) }

internal suspend fun readAuthSiteItems(sites: SiteRegistry): List<AuthSiteAccountItem> =
    sites.allPlugins().filter { it.authProvider.mode != AuthMode.None }.map { plugin ->
        val state = try {
            plugin.authProvider.currentAuthState()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AuthState(isAuthenticated = false)
        }
        AuthSiteAccountItem(plugin.descriptor, plugin.authProvider.mode, state)
    }
