package com.raven.app.feature.settings.lansync

import com.raven.app.core.database.domain.BackupMerger
import com.raven.app.core.model.RavenBackupPayload

data class LanSyncDiffStats(val newFavorites: Int, val progressUpdates: Int, val newShelves: Int) {
    val displayText: String
        get() = "新增 $newFavorites 条收藏 / 进度更新 $progressUpdates 条 / 新增 $newShelves 个片单"
}

/** Dry-run the same conflict resolution and collection limits as a confirmed pull. */
internal fun previewDiff(local: RavenBackupPayload, incoming: RavenBackupPayload): LanSyncDiffStats {
    val merged = BackupMerger.merge(local, incoming)
    val favorites = local.favorites.mapTo(HashSet()) { it.compositeKey }
    val shelves = local.shelves.mapTo(HashSet()) { it.id }
    val smartShelves = local.smartShelves.mapTo(HashSet()) { it.id }
    val watch = local.watchProgress.associateBy { it.compositeKey }
    val reading = local.readingProgress.associateBy { it.compositeKey }
    return LanSyncDiffStats(
        newFavorites = merged.favorites.count { it.compositeKey !in favorites },
        progressUpdates = merged.watchProgress.count { watch[it.compositeKey] != it } +
            merged.readingProgress.count { reading[it.compositeKey] != it },
        newShelves = merged.shelves.count { it.id !in shelves } + merged.smartShelves.count { it.id !in smartShelves },
    )
}
