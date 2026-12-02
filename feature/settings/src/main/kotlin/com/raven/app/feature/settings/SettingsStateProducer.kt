package com.raven.app.feature.settings

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.model.TagDictionaryStats
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.network.NetworkMonitor
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private data class NetworkSummary(val isMetered: Boolean, val isConnected: Boolean, val routeEpoch: Long)

@OptIn(ExperimentalCoroutinesApi::class)
internal fun settingsUiState(
    scope: CoroutineScope,
    preferences: PreferencesRepository,
    blockedTerms: BlockedTermsRepository,
    sites: SiteRegistry,
    networkMonitor: NetworkMonitor,
    appInfo: RavenAppInfo,
    tagDictionary: TagDictionaryRepository?,
    privateLibrary: PrivateLibraryAccess?,
    appLockCoordinator: AppLockSessionCoordinator?,
    auxState: StateFlow<SettingsAuxState>,
): StateFlow<SettingsUiState> {
    val activeBlockedCount = preferences.settings.map { it.activeSiteId }.distinctUntilChanged().flatMapLatest { siteId ->
        blockedTerms.observeEffectiveTermsBySite(siteId).map { it.size }
    }
    val tagStats = tagDictionary?.observeStats() ?: flowOf(
        TagDictionaryStats(builtInCount = TagDictionary.default.builtInSize, communityCount = 0, customCount = 0),
    )
    val network = combine(networkMonitor.isMetered, networkMonitor.isConnected, networkMonitor.routeEpoch) { metered, connected, epoch ->
        NetworkSummary(metered, connected, epoch)
    }
    val visibility = privateLibrary?.observe() ?: flowOf<PrivateLibraryVisibility?>(null)
    val lockSession = appLockCoordinator?.state ?: flowOf(AppLockSessionState())
    val settingsAndVisibility = combine(preferences.settings, visibility, lockSession) { settings, policy, lockState ->
        Triple(settings, policy, lockState)
    }

    return combine(settingsAndVisibility, activeBlockedCount, tagStats, network, auxState) { (settings, policy, lockState), blockedCount, dictStats, net, aux ->
        val visiblePlugins = sites.allPlugins().filter { policy?.allowsSite(it.id) != false }
        val activePlugin = visiblePlugins.firstOrNull { it.id == settings.activeSiteId }
            ?: visiblePlugins.firstOrNull()
            ?: sites.get(settings.activeSiteId)
            ?: sites.allPlugins().firstOrNull()
        SettingsUiState(
            settings = settings,
            activeSite = activePlugin?.descriptor,
            activeSiteSupportsAuth = activePlugin != null && activePlugin.authProvider.mode != AuthMode.None,
            activeSiteBlockedTermsCount = blockedCount,
            tagDictionaryStats = dictStats,
            authSites = aux.authSites.filter { policy?.allowsSite(it.descriptor.id) != false },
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
            diagnostics = aux.diagnostics,
            updateState = aux.updateState,
            appInfo = appInfo,
            feedbackMessage = aux.pendingFeedback.firstOrNull()?.message,
        )
    }.stateIn(
        scope = scope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SettingsUiState(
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
