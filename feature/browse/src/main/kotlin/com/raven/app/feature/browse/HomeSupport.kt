package com.raven.app.feature.browse

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** 首页跨视口共享的流阶段与「恢复到上次作品」加载助手。从 `HomeScreen.kt` 拆分时抽出，供影院式与瀑布流首页共用。 */

internal enum class HomeStreamStage {
    AUTH_GATE,
    LOADING,
    ERROR,
    EMPTY,
    CONTENT,
}

/**
 * Loads pages until the saved work is visible instead of silently jumping to the top when the
 * anchor has not arrived yet. Aborts immediately on pagination errors instead of retrying in a
 * tight loop, and uses a collected [snapshotFlow] rather than polling.
 */
internal suspend fun jumpToSavedWork(
    targetId: String,
    readItems: () -> List<com.raven.app.core.model.MediaItem>,
    hasMore: () -> Boolean,
    isLoadingMore: () -> Boolean = { false },
    paginationError: () -> String? = { null },
    onLoadNextPage: () -> Unit,
    onFound: suspend (Int) -> Unit,
    host: SnackbarHostState,
) {
    for (attempt in 0 until MAX_RESTORE_PAGE_ATTEMPTS) {
        val index = readItems().indexOfFirst { it.id == targetId }
        if (index >= 0) {
            onFound(index)
            return
        }
        if (!hasMore()) break
        val prevCount = readItems().size
        onLoadNextPage()

        // Wait briefly for `isLoadingMore` to start, or for items/error/hasMore to settle immediately.
        withTimeoutOrNull(400L) {
            snapshotFlow {
                isLoadingMore() ||
                    readItems().size > prevCount ||
                    paginationError() != null ||
                    !hasMore()
            }.first { it }
        }
        // Now wait until the triggered page request finishes (success, error, or no more pages).
        withTimeoutOrNull(8_000L) {
            snapshotFlow {
                !isLoadingMore() &&
                    (readItems().size > prevCount || paginationError() != null || !hasMore())
            }.first { it }
        }

        val err = paginationError()
        if (!err.isNullOrBlank()) {
            host.showSnackbar("加载失败：$err", duration = SnackbarDuration.Short)
            return
        }
        if (readItems().size <= prevCount && !hasMore()) break
    }
    host.showSnackbar("当前已加载的内容里没有该位置，请继续向下浏览或重试", duration = SnackbarDuration.Short)
}

internal const val MAX_RESTORE_PAGE_ATTEMPTS: Int = 10
