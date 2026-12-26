package com.raven.app.core.database.repository

import com.raven.app.core.common.NativeBackupPreview
import com.raven.app.core.database.Change
import com.raven.app.core.database.NativeSqliteConnection
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.model.BackupSummary
import com.raven.app.core.model.RavenBackupPayload
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Stream the validated preview into the transaction that also publishes the settings journal.
 * Even an empty collection is sent so native code applies local caps and repairs legacy rows.
 * Shelves and their children must stay adjacent to retain the two modification timestamps.
 */
internal suspend fun NativeSqliteConnection.mergeBackup(
    incoming: RavenBackupPayload,
    metadata: RavenBackupPayload,
    now: Long,
): BackupSummary {
    suspend fun <T> merge(change: Change, entries: List<T>, bind: (T) -> Array<Any?>): Pair<Int, Int> {
        var offset = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val end = minOf(entries.size, offset + 150)
            val rows = entries.subList(offset, end).map(bind)
            val result = mergeBackupRows(change, entries.size, offset, rows, now, incoming.shelfItems.size)
            offset = end
            if (offset == entries.size) {
                check(result >= 0) { "Incomplete restore for $change" }
                return change.operation to result
            }
            check(result == -1) { "Unexpected final batch for $change" }
        }
    }

    merge(Change.SaveAnnotation, incoming.novelAnnotations) { it.toEntity().arguments() }
    merge(Change.SaveSession, incoming.readingSessions) { it.toEntity().arguments() }
    merge(Change.RestorePlayback, incoming.playbackPreferences) { it.toEntity().arguments() }
    merge(Change.RestoreReader, incoming.readerPreferences) { it.toEntity().arguments() }
    return metadata.summary(mapOf(
        merge(Change.RestoreWatch, incoming.watchProgress) { it.toEntity().arguments() },
        merge(Change.RestoreReading, incoming.readingProgress) { row ->
            // The stored fallback work id is derived after inheriting series metadata.
            row.toEntity().copy(seriesId = row.seriesId).arguments()
        },
        merge(Change.RestoreFavorite, incoming.favorites) { it.toEntity().arguments() },
        merge(Change.RestoreShelf, incoming.shelves) { it.toEntity().arguments() },
        merge(Change.RestoreItem, incoming.shelfItems) { it.toEntity().arguments() },
        merge(Change.RestoreSmart, incoming.smartShelves) { it.toEntity().arguments() },
        merge(Change.RestorePage, incoming.pageBookmarks) { it.toEntity().arguments() },
        merge(Change.RestoreTime, incoming.timeBookmarks) { it.toEntity().arguments() },
        merge(Change.RestoreImage, incoming.imageFavorites) { it.toEntity().arguments() },
        merge(Change.RestoreSubscription, incoming.tagSubscriptions) { it.toEntity().arguments() },
        merge(Change.RestoreFollow, incoming.seriesFollows) { it.toEntity().arguments() },
        merge(Change.RestoreSavedSearch, incoming.savedSearches) { it.toEntity().arguments() },
        merge(Change.RestoreInbox, incoming.updateInbox) { it.toEntity().arguments() },
        merge(Change.RestoreTerm, incoming.blockedTerms) { it.toEntity().arguments() },
        merge(Change.RestoreSearch, incoming.searchHistory) { it.toEntity().arguments() },
        merge(Change.RestoreTranslation, incoming.customTagTranslations) { it.toEntity().arguments() },
    ))
}

internal fun NativeSqliteConnection.mergeBackup(
    preview: NativeBackupPreview,
    metadata: RavenBackupPayload,
    now: Long,
): BackupSummary = metadata.summary(mergePrepared(preview, now))

private fun RavenBackupPayload.summary(counts: Map<Int, Int>) = BackupSummary(
    schemaVersion = schemaVersion,
    exportedAt = exportedAt,
    appVersion = appVersion,
    watchHistoryCount = counts.getValue(Change.RestoreWatch.operation),
    readingHistoryCount = counts.getValue(Change.RestoreReading.operation),
    favoritesCount = counts.getValue(Change.RestoreFavorite.operation),
    shelvesCount = counts.getValue(Change.RestoreShelf.operation),
    shelfItemsCount = counts.getValue(Change.RestoreItem.operation),
    smartShelvesCount = counts.getValue(Change.RestoreSmart.operation),
    pageBookmarksCount = counts.getValue(Change.RestorePage.operation),
    timeBookmarksCount = counts.getValue(Change.RestoreTime.operation),
    imageFavoritesCount = counts.getValue(Change.RestoreImage.operation),
    tagSubscriptionsCount = counts.getValue(Change.RestoreSubscription.operation),
    seriesFollowsCount = counts.getValue(Change.RestoreFollow.operation),
    savedSearchesCount = counts.getValue(Change.RestoreSavedSearch.operation),
    updateInboxCount = counts.getValue(Change.RestoreInbox.operation),
    blockedTermsCount = counts.getValue(Change.RestoreTerm.operation),
    searchHistoryCount = counts.getValue(Change.RestoreSearch.operation),
    customTagTranslationsCount = counts.getValue(Change.RestoreTranslation.operation),
)
