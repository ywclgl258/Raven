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
    val busy: Boolean = false,
    val message: String? = null,
)

internal class StorageHealthViewModel(
    private val repository: StorageHealthRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow(StorageHealthUiState())
    val uiState = _uiState.asStateFlow()

    fun refresh() = updateStorage()

    fun clear(category: StorageHealthCategory) = updateStorage { repository.clear(category) }

    fun clearFinishedCaches() = updateStorage { repository.clearFinishedCaches() }

    private fun updateStorage(clear: (suspend () -> Unit)? = null) {
        if (_uiState.value.busy) return
        val previousSizes = _uiState.value.sizes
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
            val sizes = try {
                repository.measure()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = message ?: "无法读取存储占用，请重试"
                previousSizes
            }
            if (clear != null && message == null) {
                message = if (sizes.values.sum() < previousSizes.values.sum()) {
                    "清理完成"
                } else {
                    "此次清理未释放空间"
                }
            }
            _uiState.value = StorageHealthUiState(sizes = sizes, message = message)
        }
    }
}
