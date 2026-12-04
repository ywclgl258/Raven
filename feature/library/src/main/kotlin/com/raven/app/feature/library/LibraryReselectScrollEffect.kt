package com.raven.app.feature.library

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import kotlinx.coroutines.flow.SharedFlow

/** Emits whenever the user re-taps the already-selected top-level Library destination. */
val LocalLibraryReselectEvents = staticCompositionLocalOf<SharedFlow<Unit>?> { null }

@Composable
internal fun LibraryReselectScrollEffect(
    listState: LazyListState,
    enabled: Boolean = true,
) {
    val events = LocalLibraryReselectEvents.current
    val motionReduced = LocalMotionReduced.current
    LaunchedEffect(events, listState, enabled, motionReduced) {
        if (!enabled || events == null) return@LaunchedEffect
        events.collect {
            if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
                if (motionReduced) listState.scrollToItem(0) else listState.animateScrollToItem(0)
            }
        }
    }
}

@Composable
internal fun LibraryReselectScrollEffect(
    staggeredGridState: LazyStaggeredGridState,
    enabled: Boolean = true,
) {
    val events = LocalLibraryReselectEvents.current
    val motionReduced = LocalMotionReduced.current
    LaunchedEffect(events, staggeredGridState, enabled, motionReduced) {
        if (!enabled || events == null) return@LaunchedEffect
        events.collect {
            if (staggeredGridState.firstVisibleItemIndex > 0 || staggeredGridState.firstVisibleItemScrollOffset > 0) {
                if (motionReduced) {
                    staggeredGridState.scrollToItem(0)
                } else {
                    staggeredGridState.animateScrollToItem(0)
                }
            }
        }
    }
}

@Composable
internal fun LibraryReselectScrollEffect(
    gridState: LazyGridState,
    enabled: Boolean = true,
) {
    val events = LocalLibraryReselectEvents.current
    val motionReduced = LocalMotionReduced.current
    LaunchedEffect(events, gridState, enabled, motionReduced) {
        if (!enabled || events == null) return@LaunchedEffect
        events.collect {
            if (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0) {
                if (motionReduced) gridState.scrollToItem(0) else gridState.animateScrollToItem(0)
            }
        }
    }
}
