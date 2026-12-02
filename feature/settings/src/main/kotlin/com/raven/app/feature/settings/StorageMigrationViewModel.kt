package com.raven.app.feature.settings

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.storage.StorageMigrationResult
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.media.storage.StorageStatus
import com.raven.app.core.model.StorageLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates pausing active download writers and running SHA-256 verified migration from
 * PRIVATE to SHARED storage. Production delegates directly to [DownloadCoordinator.migrateToSharedStorage].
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

/**
 * ViewModel backing the dedicated `StorageMigrationScreen` (single-screen layout, no modal dialogs).
 */
class StorageMigrationViewModel(
    private val storageRootManager: StorageRootManager,
    private val migrationExecutor: StorageMigrationExecutor,
    private val dispatchers: AppDispatchers,
    private val preferencesRepository: PreferencesRepository? = null,
) : ViewModel() {

    constructor(
        storageRootManager: StorageRootManager,
        downloadCoordinator: DownloadCoordinator,
        dispatchers: AppDispatchers,
        preferencesRepository: PreferencesRepository? = null,
    ) : this(
        storageRootManager = storageRootManager,
        migrationExecutor = StorageMigrationExecutor { onProgress ->
            downloadCoordinator.migrateToSharedStorage(onProgress)
        },
        dispatchers = dispatchers,
        preferencesRepository = preferencesRepository,
    )

    private val _uiState = MutableStateFlow(
        StorageMigrationUiState(
            privatePath = storageRootManager.layoutOf(StorageLocation.PRIVATE).root.path,
            sharedSupported = storageRootManager.isSharedSupported(),
        ),
    )
    val uiState: StateFlow<StorageMigrationUiState> = _uiState.asStateFlow()

    private var migrationJob: Job? = null
    private var refreshJob: Job? = null
    private var hasResumed = false

    init {
        refreshStatus()
    }

    fun onScreenResumed() {
        if (hasResumed) refreshStatus() else hasResumed = true
    }

    fun refreshStatus() {
        if (_uiState.value.isMigrating || refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true) }
            try {
                val refreshed = storageRootManager.statusAsync()
                val persistedPending = preferencesRepository?.currentSettings()?.pendingStorageLocation
                val cancelled = if (preferencesRepository != null) {
                    refreshed.pendingLocation != null && persistedPending == null
                } else {
                    _uiState.value.pendingSwitchCancelled
                }
                val status = if (cancelled) refreshed.copy(pendingLocation = null, note = "") else refreshed
                _uiState.update { it.copy(status = status, pendingSwitchCancelled = cancelled) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _uiState.update { it.copy(errorMessage = failure.message ?: "无法读取存储状态") }
            } finally {
                _uiState.update { it.copy(isRefreshing = false) }
            }
        }
    }

    fun permissionIntent(): Intent? = storageRootManager.permissionIntent()

    fun startMigrationToShared() {
        val current = _uiState.value
        if (!current.canStartMigrationToShared) {
            val status = current.status
            val reason = when {
                !current.sharedSupported -> "当前设备不支持外部公共存储目录"
                status == null || !status.sharedPermissionGranted -> "请先授予所有文件访问权限后再开始迁移"
                status.pendingLocation != null -> "下载位置已预约切换，请重启应用后生效"
                status.activeLocation == StorageLocation.SHARED -> "当前已处于公共存储目录"
                else -> "当前无法启动迁移，请稍后重试"
            }
            _uiState.update { it.copy(errorMessage = reason) }
            return
        }

        if (migrationJob?.isActive == true) return
        refreshJob?.cancel()
        migrationJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isMigrating = true,
                    progress = MigrationProgressState(),
                    lastResult = null,
                    errorMessage = null,
                    infoMessage = null,
                )
            }
            var committedResult: StorageMigrationResult? = null
            try {
                val result = withContext(dispatchers.io) {
                    migrationExecutor.migrateToShared { doneBytes, totalBytes, fileName ->
                        _uiState.update { state ->
                            state.copy(
                                progress = MigrationProgressState(
                                    doneBytes = doneBytes,
                                    totalBytes = totalBytes,
                                    currentFileName = fileName,
                                ),
                            )
                        }
                    }.also { committedResult = it }
                }
                val refreshed = storageRootManager.statusAsync()
                _uiState.update {
                    it.copy(
                        status = refreshed,
                        pendingSwitchCancelled = false,
                        isMigrating = false,
                        progress = null,
                        lastResult = result,
                        errorMessage = null,
                        // Only claim what the migration actually verified: page payloads and
                        // sidecars pass SHA-256 here, Media3 spans are checked by the cache owner.
                        infoMessage = if (result.videoCachesVerified) {
                            "SHA-256 完整性校验全部通过。下次冷启动应用后将自动切换至公共目录，应用内原始文件已安全保留。"
                        } else {
                            "图集与索引文件已通过 SHA-256 校验；视频缓存由下载缓存自查。下次冷启动应用后将自动切换至公共目录，应用内原始文件已安全保留。"
                        },
                    )
                }
            } catch (ce: CancellationException) {
                val refreshed = withContext(NonCancellable) { storageRootManager.statusAsync() }
                val scheduled = refreshed.pendingLocation == StorageLocation.SHARED
                _uiState.update {
                    it.copy(
                        status = refreshed,
                        pendingSwitchCancelled = false,
                        isMigrating = false,
                        progress = null,
                        lastResult = committedResult.takeIf { scheduled },
                        infoMessage = if (scheduled) {
                            "已预约切换至公共目录，下次冷启动应用后生效。"
                        } else {
                            "迁移已取消，当前存储位置未更改。"
                        },
                    )
                }
                throw ce
            } catch (e: Exception) {
                val refreshed = runCatching { storageRootManager.statusAsync() }.getOrNull()
                _uiState.update {
                    it.copy(
                        status = refreshed ?: it.status,
                        isMigrating = false,
                        progress = null,
                        errorMessage = e.message ?: "迁移失败，下载位置保持不变",
                    )
                }
            }
        }
    }

    fun cancelMigration() {
        if (!_uiState.value.isMigrating) return
        migrationJob?.cancel()
    }

    fun requestSwitchToPrivateOnNextRestart() {
        if (!_uiState.value.canScheduleSwitchToPrivate) return
        viewModelScope.launch {
            try {
                withContext(dispatchers.io) {
                    storageRootManager.requestDeferredSwitch(StorageLocation.PRIVATE)
                }
                val refreshed = storageRootManager.statusAsync()
                _uiState.update {
                    it.copy(
                        status = refreshed,
                        pendingSwitchCancelled = false,
                        errorMessage = null,
                        infoMessage = "已预约切回应用内私有存储，下次冷启动应用后生效。公共目录已有文件不会被删除。",
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(errorMessage = e.message ?: "无法预约切换存储位置")
                }
            }
        }
    }

    fun cancelPendingSwitch() {
        if (!_uiState.value.canCancelPendingSwitch) return
        viewModelScope.launch {
            try {
                withContext(dispatchers.io) {
                    preferencesRepository?.setPendingStorageLocation(null)
                }
                _uiState.update { state ->
                    state.copy(
                        status = state.status?.copy(pendingLocation = null, note = ""),
                        pendingSwitchCancelled = true,
                        errorMessage = null,
                        infoMessage = "已取消预约的存储目录切换，下次重启应用将保持当前存储位置。",
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(errorMessage = e.message ?: "取消存储切换预约失败，请重试")
                }
            }
        }
    }
}
