package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteId

/**
 * Snapshot of a gallery whose full image set was unlocked through a visible, human-completed
 * per-page verification flow. Produced by the Android unlock Activity (in `:feature:settings`)
 * and consumed by the site plugin when it next loads the detail.
 *
 * Never persisted to disk: it only bridges one user-initiated unlock session to the plugin.
 */
data class UnlockedGallery(
    val siteId: SiteId,
    val albumId: String,
    /** Full ordered image URLs (standard variant), one per photo. */
    val imageUrls: List<String>,
    /** Optional higher-quality originals aligned by index with [imageUrls]. */
    val originalUrls: List<String?> = emptyList(),
    val capturedAt: Long = System.currentTimeMillis(),
)

/**
 * Process-wide bridge between the unlock Activity and the gallery plugin.
 * Intentionally volatile in-memory only; the encrypted challenge session itself still lives in
 * [SiteSessionStore] and is never exposed here.
 */
object GalleryUnlockCache {
    @Volatile
    private var entry: UnlockedGallery? = null

    fun put(gallery: UnlockedGallery) {
        if (gallery.imageUrls.isNotEmpty()) entry = gallery
    }

    fun take(siteId: SiteId, albumId: String): UnlockedGallery? {
        val current = entry ?: return null
        return current.takeIf { it.siteId == siteId && it.albumId == albumId }
    }

    fun clear() {
        entry = null
    }
}
