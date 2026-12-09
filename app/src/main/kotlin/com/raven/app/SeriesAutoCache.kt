package com.raven.app

import android.content.Context
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.PowerManager
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.media.storage.availableStorageBytes
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.UpdateInboxItem
import kotlinx.coroutines.flow.first
import com.raven.app.core.database.repository.observeSeriesFollows

internal class SeriesAutoCache(
    private val context: Context,
    private val subscriptions: SubscriptionRepository,
    private val downloads: DownloadCoordinator,
    private val storage: StorageRootManager,
    private val privateLibrary: PrivateLibraryAccess,
) {
    suspend fun enqueueUnread(episodesPerSeries: Int) {
        if (!canCache()) return
        val limit = episodesPerSeries.coerceIn(1, 5)
        val policy = privateLibrary.current(includeUnlocked = false)
        val follows = subscriptions.observeSeriesFollows().first()
            .filter { it.autoDownload && policy.allowsMedia(it.siteId, it.seriesId) }
        if (follows.isEmpty()) return
        val activeOrCompleted = downloads.downloads.first()
            .filter { it.status != DownloadStatus.FAILED && it.status != DownloadStatus.CANCELLED }
            .mapTo(hashSetOf()) { "${it.siteId.value}:${it.mediaId}" }
        for (follow in follows) {
            val sourceId = "${follow.siteId.value}:${follow.seriesId}"
            val chapters = subscriptions.observeInboxBySource(InboxSourceKind.SERIES_FOLLOW, sourceId).first()
                .filter { !it.isRead && it.item.kind.isGallery && policy.allowsMedia(it.item.siteId, it.item.id) }
                .sortedWith(compareByDescending<UpdateInboxItem> { it.discoveredAt }.thenByDescending { it.id })
                .take(limit)
            for (chapter in chapters) {
                if (!canCache()) return
                if (chapter.item.compositeKey !in activeOrCompleted) {
                    downloads.enqueueGallery(
                        item = chapter.item,
                        groupName = follow.title,
                        keepQueuedOnFailure = true,
                    )
                    activeOrCompleted += chapter.item.compositeKey
                }
            }
        }
    }

    private fun canCache(): Boolean {
        if (!storage.canWriteDownloads) return false
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val battery = context.getSystemService(BatteryManager::class.java) ?: return false
        val power = context.getSystemService(PowerManager::class.java) ?: return false
        val freeBytes = runCatching { availableStorageBytes(storage.layout().root) }.getOrDefault(0L)
        return connectivity.activeNetwork != null && !connectivity.isActiveNetworkMetered &&
            !power.isPowerSaveMode && battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) >= 15 &&
            freeBytes > MIN_FREE_BYTES
    }

    private companion object {
        const val MIN_FREE_BYTES = 2L * 1024 * 1024 * 1024
    }
}
