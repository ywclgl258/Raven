package com.raven.app.core.media.download

import com.raven.app.core.database.dao.DownloadItemDao
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.DownloadItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Shares the same eligibility query between the storage preview and the maintenance worker. */
class OfflineAutoCleanup(
    private val dao: DownloadItemDao,
    private val preferences: PreferencesRepository,
    private val downloads: DownloadCoordinator,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val activeMediaKeys: () -> Set<String> = { emptySet() },
) {
    private val lock = Mutex()

    suspend fun preview(): List<DownloadItem> {
        val active = activeMediaKeys()
        return candidates()
            .filter { "${it.siteId}:${it.mediaId}" !in active }
            .map { it.toDomain() }
    }

    suspend fun run() = lock.withLock {
        val active = activeMediaKeys()
        for (candidate in candidates().take(100)) {
            if ("${candidate.siteId}:${candidate.mediaId}" in active) continue
            // Recheck the current row and all protection flags before deleting a file.
            if (candidates(candidate.id).singleOrNull() == candidate) {
                try {
                    downloads.delete(candidate.id)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    // Isolate individual delete errors so remaining eligible items can still be cleaned up.
                }
            }
        }
    }

    private suspend fun candidates(downloadId: String? = null): List<com.raven.app.core.database.entity.DownloadItemEntity> {
        val settings = preferences.currentSettings()
        val days = settings.offlineCleanup.days
        if (days == 0) return emptyList()
        val hidden = settings.hiddenSiteIds.map { it.value }
        return dao.autoCleanupCandidates(clockMs() - days * DAY_MS, hidden, downloadId)
    }

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}
