package com.raven.app.core.database.repository

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow

/** Multi-site saved-search surface for [SubscriptionRepository]. */
fun SubscriptionRepository.observeSavedSearches(): Flow<List<SavedSearch>> = savedSearchStore.observeSavedSearches()

fun SubscriptionRepository.observeSavedSearch(id: String): Flow<SavedSearch?> = savedSearchStore.observeSavedSearch(id)

suspend fun SubscriptionRepository.saveSavedSearch(search: SavedSearch): SavedSearch =
    savedSearchStore.saveSavedSearch(search)

suspend fun SubscriptionRepository.renameSavedSearch(id: String, name: String) =
    savedSearchStore.renameSavedSearch(id, name)

/** Commit each responding site's baseline with its inbox entries, including a successful empty page. */
suspend fun SubscriptionRepository.recordSavedSearchResults(
    search: SavedSearch,
    succeeded: Set<SiteId>,
    items: List<MediaItem>,
    now: Long,
): Pair<Int, Boolean> = savedSearchStore.recordSavedSearchResults(search, succeeded, items, now)

suspend fun SubscriptionRepository.deleteSavedSearch(id: String) = savedSearchStore.deleteSavedSearch(id)

