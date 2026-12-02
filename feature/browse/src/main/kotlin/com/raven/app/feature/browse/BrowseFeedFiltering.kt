package com.raven.app.feature.browse

import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

internal class BrowseFeedFiltering(
    private val tagCache: MediaTagCacheRepository?,
    private val ioDispatcher: CoroutineDispatcher,
    private val tagDictionary: TagDictionary,
) {
    suspend fun loadCachedTags(siteId: SiteId, items: List<MediaItem>): Map<String, List<TagRef>> {
        if (tagCache == null || items.isEmpty()) return emptyMap()
        return try {
            withContext(ioDispatcher) { tagCache.getTagsBySiteAndIds(siteId, items.map { it.id }) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            RavenLog.w("BrowseFeed", "Cached tags unavailable (${failure.javaClass.simpleName})")
            emptyMap()
        }
    }

    fun countAllowed(
        items: List<MediaItem>,
        blockedTerms: Collection<String>,
        blockedEnabled: Boolean,
        cachedTags: Map<String, List<TagRef>>,
        matches: (MediaItem) -> Boolean = { true },
    ): Int = items.count { item ->
        ContentFilter.isAllowed(
            item = item,
            blockedTerms = blockedTerms,
            tagDictionary = tagDictionary,
            extraTags = cachedTags[item.compositeKey].orEmpty(),
            enabled = blockedEnabled,
        ) && matches(item)
    }
}
