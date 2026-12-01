package com.raven.app.feature.browse

import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal class HomeBrowsePosition(
    private val scope: CoroutineScope,
    private val registry: SiteRegistry,
    private val sites: BrowseSiteSelection,
    private val preferences: PreferencesRepository,
    private val positions: BrowsePositionRepository,
) {
    val dismissedKey = MutableStateFlow<String?>(null)
    private val latestSettings = MutableStateFlow(AppSettings())
    private var saveJob: Job? = null

    suspend fun observeSettings() {
        preferences.settings.collect { latestSettings.value = it }
    }

    fun save(workId: String, throughPage: Int, shelfId: String, restored: () -> BrowsePosition?) {
        val cleanWorkId = workId.trim()
        if (cleanWorkId.isEmpty()) return
        // Capture the site and language before debouncing, so a site switch cannot redirect the write.
        val settings = latestSettings.value
        val siteId = sites.resolve(settings.activeSiteId)
        if (siteId.isGlobal || settings.isIncognitoForSite(siteId)) return
        val key = HomeViewModel.homePositionKey(siteId, registry.homeLanguage(siteId, settings))
        val page = throughPage.coerceAtLeast(1)
        val existing = restored()
        if (page <= 1 && existing != null && existing.positionKey == key && existing.throughPage > 1) return
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(BROWSE_POSITION_DEBOUNCE_MS)
            positions.save(BrowsePosition(key, siteId, cleanWorkId, page, shelfId, updatedAt = 0L))
        }
    }

    fun dismiss() {
        scope.launch {
            val settings = preferences.currentSettings()
            val siteId = sites.resolve(settings.activeSiteId)
            dismissedKey.value = HomeViewModel.homePositionKey(siteId, registry.homeLanguage(siteId, settings))
        }
    }
}
