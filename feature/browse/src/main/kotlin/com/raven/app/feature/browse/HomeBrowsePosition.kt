package com.raven.app.feature.browse

import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private fun HomeUiState.positionKey(siteId: SiteId) =
    HomeViewModel.homePositionKey(siteId, comicLanguage, mediaKind?.takeUnless { it == activeSite?.primaryKind })

internal class HomeBrowsePosition(
    private val scope: CoroutineScope,
    private val positions: BrowsePositionRepository,
) {
    val dismissedKeys = MutableStateFlow<Set<String>>(emptySet())
    private val pending = mutableMapOf<String, Job>()

    fun save(workId: String, throughPage: Int, shelfId: String, origin: HomeUiState) {
        val siteId = origin.activeSite?.id ?: return
        val cleanWorkId = workId.trim()
        if (cleanWorkId.isEmpty() || origin.isIncognito) return
        val key = origin.positionKey(siteId)
        val page = throughPage.coerceAtLeast(1)
        // The first visible row can be reported before the saved multi-page anchor arrives.
        if (page == 1 && !origin.browsePositionLoaded) return
        val existing = origin.restoredPosition
        if (page <= 1 && existing != null && existing.positionKey == key && existing.throughPage > 1) return
        pending[key]?.cancel()
        pending[key] = scope.launch {
            try {
                delay(BROWSE_POSITION_DEBOUNCE_MS)
                positions.save(BrowsePosition(key, siteId, cleanWorkId, page, shelfId, updatedAt = 0L))
            } finally {
                if (pending[key] === coroutineContext[Job]) pending.remove(key)
            }
        }
    }

    fun dismiss(origin: HomeUiState) {
        val siteId = origin.activeSite?.id ?: return
        dismissedKeys.value += origin.positionKey(siteId)
    }
}
