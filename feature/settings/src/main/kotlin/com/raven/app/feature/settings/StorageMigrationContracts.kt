package com.raven.app.feature.settings

import com.raven.app.core.media.storage.StorageMigrationResult
import com.raven.app.core.media.storage.StorageStatus
import com.raven.app.core.model.StorageLocation

/**
 * Coordinates pausing active download writers and running SHA-256 verified migration from
 * PRIVATE to SHARED storage. Production delegates directly to `DownloadCoordinator.migrateToSharedStorage`.
 */
fun interface StorageMigrationExecutor {
    suspend fun migrateToShared(
        onProgress: (doneBytes: Long, totalBytes: Long, currentFileName: String) -> Unit,
    ): StorageMigrationResult
}

data class MigrationProgressState(
    val doneBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val currentFileName: String = "",
) {
    val fraction: Float
        get() = if (totalBytes <= 0L) 0f else (doneBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
}

data class StorageMigrationUiState(
    val privatePath: String = "",
    val sharedSupported: Boolean = false,
    val status: StorageStatus? = null,
    val pendingSwitchCancelled: Boolean = false,
    val isRefreshing: Boolean = false,
    val isMigrating: Boolean = false,
    val progress: MigrationProgressState? = null,
    val lastResult: StorageMigrationResult? = null,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
) {
    val effectivePendingLocation: StorageLocation?
        get() = if (pendingSwitchCancelled) null else status?.pendingLocation

    val canCancelPendingSwitch: Boolean
        get() = effectivePendingLocation != null && !isMigrating

    val canStartMigrationToShared: Boolean
        get() {
            val s = status ?: return false
            return sharedSupported &&
                s.activeLocation == StorageLocation.PRIVATE &&
                s.sharedPermissionGranted &&
                effectivePendingLocation == null &&
                !isMigrating
        }

    val canScheduleSwitchToPrivate: Boolean
        get() {
            val s = status ?: return false
            return s.activeLocation == StorageLocation.SHARED &&
                effectivePendingLocation != StorageLocation.PRIVATE &&
                !isMigrating
        }

    val canGrantSharedPermission: Boolean
        get() {
            val s = status ?: return false
            return sharedSupported && !s.sharedPermissionGranted && !isMigrating
        }
}
