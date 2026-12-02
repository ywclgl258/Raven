package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SiteFunctionsUiState(
    val site: SiteDescriptor? = null,
    val isActiveSite: Boolean = false,
    val supportsLanguageFilter: Boolean = false,
    val comicLanguage: ComicLanguage = ComicLanguage.ALL,
    val supportsGalleryReader: Boolean = false,
    val readerMode: ReaderMode = ReaderMode.STRIP,
    val translateTags: Boolean = true,
    val isSiteIncognito: Boolean = false,
    val supportsAuth: Boolean = false,
    val authState: AuthState = AuthState(isAuthenticated = false),
    val favoriteCount: Int = 0,
    val downloadCount: Int = 0,
    val subscriptionCount: Int = 0,
    val blockedTermCount: Int = 0,
    val feedSections: List<SiteSectionSpec> = emptyList(),
    val directorySections: List<SiteSectionSpec> = emptyList(),
)

internal data class SiteCounts(
    val favorites: Int,
    val downloads: Int,
    val subscriptions: Int,
    val blockedTerms: Int,
)

class SiteFunctionsViewModel(
    val route: RavenRoute.SiteFunctions,
    private val siteRegistry: SiteRegistry,
    private val preferencesRepository: PreferencesRepository,
    private val favoriteRepository: FavoriteRepository,
    private val downloadStateRepository: DownloadStateRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val blockedTermsRepository: BlockedTermsRepository,
    private val dispatchers: AppDispatchers,
) : ViewModel() {

    val siteId: SiteId? = runCatching { SiteId.of(route.siteId) }.getOrNull()
    private val plugin: SitePlugin? = siteId?.let(siteRegistry::get)
    private val authStateFlow = MutableStateFlow(AuthState(isAuthenticated = false))

    private val countsFlow = if (siteId != null) {
        combine(
            favoriteRepository.observeBySite(siteId),
            downloadStateRepository.observeBySite(siteId),
            subscriptionRepository.observeSubscriptions(siteId),
            blockedTermsRepository.observeEffectiveTermsBySite(siteId),
        ) { favs, dls, subs, blocked ->
            SiteCounts(
                favorites = favs.size,
                downloads = dls.size,
                subscriptions = subs.size,
                blockedTerms = blocked.size,
            )
        }
    } else {
        flowOf(SiteCounts(favorites = 0, downloads = 0, subscriptions = 0, blockedTerms = 0))
    }

    private val readerPrefsFlow = if (siteId != null) {
        combine(
            preferencesRepository.observeSiteReaderPreferences(siteId),
            preferencesRepository.observeGlobalReaderPreferences(),
        ) { siteOverride, globalDefault ->
            siteOverride ?: globalDefault
        }
    } else {
        preferencesRepository.observeGlobalReaderPreferences()
    }

    val uiState: StateFlow<SiteFunctionsUiState> = combine(
        preferencesRepository.settings,
        readerPrefsFlow,
        countsFlow,
        authStateFlow,
    ) { settings, readerPrefs, counts, auth ->
        val descriptor = plugin?.descriptor
        val supportsLang = siteId != null && descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true
        val supportsGallery = descriptor?.supportedKinds?.any { it.isGallery } == true
        val supportsAuth = descriptor?.hasCapability(SiteCapability.AUTH) == true ||
            descriptor?.hasCapability(SiteCapability.COOKIE_IMPORT) == true

        val rawFeedSections = descriptor?.sections?.filterNot { it.isDirectory }.orEmpty()
        val rawDirectorySections = buildList {
            plugin?.directorySource?.directorySections()?.let(::addAll)
            descriptor?.sections?.filter { it.isDirectory }?.forEach { spec ->
                if (none { it.id == spec.id }) add(spec)
            }
        }
        val feedSections = if (siteId != null) {
            settings.sortSectionsByUsage(siteId, rawFeedSections) { it.id }
        } else {
            rawFeedSections
        }
        val directorySections = if (siteId != null) {
            settings.sortSectionsByUsage(siteId, rawDirectorySections) { it.id }
        } else {
            rawDirectorySections
        }

        SiteFunctionsUiState(
            site = descriptor,
            isActiveSite = siteId != null && settings.activeSiteId == siteId,
            supportsLanguageFilter = supportsLang,
            comicLanguage = if (supportsLang) settings.languageFor(siteId) else ComicLanguage.ALL,
            supportsGalleryReader = supportsGallery,
            readerMode = readerPrefs.mode,
            translateTags = settings.translateTags,
            isSiteIncognito = siteId != null && siteId.value in settings.incognitoSiteIds,
            supportsAuth = supportsAuth,
            authState = auth,
            favoriteCount = counts.favorites,
            downloadCount = counts.downloads,
            subscriptionCount = counts.subscriptions,
            blockedTermCount = counts.blockedTerms,
            feedSections = feedSections,
            directorySections = directorySections,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SiteFunctionsUiState(site = plugin?.descriptor),
    )

    private var authRefresh: Job? = null

    fun refreshAuthState() {
        val targetPlugin = plugin ?: return
        authRefresh?.cancel()
        authRefresh = viewModelScope.launch {
            val state = try {
                withContext(dispatchers.io) { targetPlugin.authProvider.currentAuthState() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                RavenLog.w("SiteFunctions", "Auth lookup failed (${error.javaClass.simpleName})")
                AuthState(isAuthenticated = false)
            }
            ensureActive()
            authStateFlow.value = state
        }
    }

    fun activateSite() {
        val id = siteId ?: return
        if (plugin == null) return
        viewModelScope.launch {
            preferencesRepository.selectActiveSiteAndRecordOpen(id)
        }
    }

    /** 供 `SiteQuickPrefsSheet` 使用：将当前站点设为冷启动默认站点。 */
    fun setStartupDefaultSite() {
        val id = siteId ?: return
        viewModelScope.launch {
            preferencesRepository.setStartupDefaultSiteId(id)
        }
    }

    fun setComicLanguage(language: ComicLanguage) {
        val id = siteId ?: return
        viewModelScope.launch {
            preferencesRepository.setSiteLanguage(id, language)
        }
    }

    fun setReaderMode(mode: ReaderMode) {
        val id = siteId ?: return
        viewModelScope.launch {
            val existing = preferencesRepository.observeSiteReaderPreferences(id).first()
                ?: preferencesRepository.observeGlobalReaderPreferences().first().copy(siteId = id, mediaId = null)
            preferencesRepository.saveReaderPreferences(existing.copy(siteId = id, mediaId = null, mode = mode))
        }
    }

    fun setTranslateTags(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setTranslateTags(enabled)
        }
    }

    fun setSiteIncognito(enabled: Boolean) {
        val id = siteId ?: return
        viewModelScope.launch {
            preferencesRepository.setSiteIncognito(id, enabled)
        }
    }
}
