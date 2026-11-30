package com.raven.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class StorageHealthUiState(
    val sizes: Map<StorageHealthCategory, Long> = emptyMap(),
    val pinnedVideoCount: Int = 0,
    val pinnedGalleryCount: Int = 0,
    val busy: Boolean = false,
    val message: String? = null,
)

internal class StorageHealthViewModel(
    private val repository: StorageHealthRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow(StorageHealthUiState())
    val uiState = _uiState.asStateFlow()

    fun refresh() = updateStorage()

    fun clear(category: StorageHealthCategory) = updateStorage(clearedCategory = category) { repository.clear(category) }

    fun clearFinishedCaches() = updateStorage { repository.clearFinishedCaches() }

    private fun updateStorage(
        clearedCategory: StorageHealthCategory? = null,
        clear: (suspend () -> Unit)? = null,
    ) {
        if (_uiState.value.busy) return
        val previousState = _uiState.value
        val previousSizes = previousState.sizes
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            var message: String? = null
            if (clear != null) {
                try {
                    clear()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    message = "部分内容未能清理，请刷新后重试"
                }
            }
            val measurement = try {
                repository.measureSnapshot()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = message ?: "无法读取存储占用，请重试"
                StorageHealthMeasurement(
                    sizes = previousSizes,
                    pinnedVideoCount = previousState.pinnedVideoCount,
                    pinnedGalleryCount = previousState.pinnedGalleryCount,
                )
            }
            val sizes = measurement.sizes
            if (clear != null && message == null) {
                val skippedPinned = when (clearedCategory) {
                    StorageHealthCategory.VIDEO_DOWNLOADS -> measurement.pinnedVideoCount
                    StorageHealthCategory.GALLERY_DOWNLOADS -> measurement.pinnedGalleryCount
                    else -> 0
                }
                message = when {
                    sizes.values.sum() < previousSizes.values.sum() && skippedPinned > 0 ->
                        "清理完成（已跳过 $skippedPinned 项标记保留的下载）"
                    sizes.values.sum() < previousSizes.values.sum() -> "清理完成"
                    skippedPinned > 0 -> "所有可清理条目均已标记「保留」（跳过 $skippedPinned 项）"
                    else -> "此次清理未释放空间"
                }
            }
            _uiState.value = StorageHealthUiState(
                sizes = sizes,
                pinnedVideoCount = measurement.pinnedVideoCount,
                pinnedGalleryCount = measurement.pinnedGalleryCount,
                message = message,
            )
        }
    }
}
