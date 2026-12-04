package com.raven.app.core.designsystem.component

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest

/** Only the root entry of the selected destination receives reselect events. */
val LocalTopDestinationReselectEvents = staticCompositionLocalOf<SharedFlow<Unit>?> { null }

@Composable
fun RavenReselectScrollEffect(state: LazyListState, enabled: Boolean = true) {
    OnReselectScroll(state, enabled) { reduced ->
        if (reduced) state.scrollToItem(0) else state.animateScrollToItem(0)
    }
}

@Composable
fun RavenReselectScrollEffect(state: LazyGridState, enabled: Boolean = true) {
    OnReselectScroll(state, enabled) { reduced ->
        if (reduced) state.scrollToItem(0) else state.animateScrollToItem(0)
    }
}

@Composable
fun RavenReselectScrollEffect(state: LazyStaggeredGridState, enabled: Boolean = true) {
    OnReselectScroll(state, enabled) { reduced ->
        if (reduced) state.scrollToItem(0) else state.animateScrollToItem(0)
    }
}

@Composable
private fun OnReselectScroll(state: ScrollableState, enabled: Boolean, scrollToTop: suspend (Boolean) -> Unit) {
    val events = LocalTopDestinationReselectEvents.current ?: return
    if (!enabled) return
    val reduced = LocalMotionReduced.current
    LaunchedEffect(events, state, reduced) {
        events.collectLatest { if (state.canScrollBackward) scrollToTop(reduced) }
    }
}
