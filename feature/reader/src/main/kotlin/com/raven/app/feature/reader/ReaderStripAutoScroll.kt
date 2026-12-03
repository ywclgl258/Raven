package com.raven.app.feature.reader

import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal val STRIP_SCROLL_SPEED_RANGE = 20..300
private const val TOUCH_RESUME_DELAY_MS = 1_500L

/** null while any finger is down. Read again inside the frame to stop before recomposition. */
internal class StripScrollTouch {
    var resumeAtMs by mutableStateOf<Long?>(0L)
        private set

    fun Modifier.observeTouches(shouldResumeAfterTouch: () -> Boolean, stop: () -> Unit): Modifier =
        pointerInput(this@StripScrollTouch) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // Sample the policy on down, and keep that decision through the last pointer up.
                val resumeAfterTouch = shouldResumeAfterTouch()
                resumeAtMs = null
                try {
                    if (!resumeAfterTouch) stop()
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                    } while (event.changes.any { it.pressed })
                } finally {
                    // null keeps the scroll parked: a non-auto-resume gesture must never
                    // schedule a timed restart, even across recomposition races.
                    resumeAtMs = if (resumeAfterTouch) {
                        SystemClock.uptimeMillis() + TOUCH_RESUME_DELAY_MS
                    } else {
                        null
                    }
                }
            }
        }
}

@Composable
internal fun StripAutoScrollEffect(list: LazyListState, speedDp: Int, touch: StripScrollTouch) {
    if (LocalMotionReduced.current) return
    val speedPx = with(LocalDensity.current) { speedDp.coerceIn(STRIP_SCROLL_SPEED_RANGE).dp.toPx() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val resumeAt = touch.resumeAtMs
    LaunchedEffect(list, speedPx, touch, resumeAt, lifecycle) {
        if (resumeAt == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay((resumeAt - SystemClock.uptimeMillis()).coerceAtLeast(0L))
            while (isActive && touch.resumeAtMs == resumeAt) {
                // Wait without requesting frames at the end of a chapter, and let flings finish.
                snapshotFlow { list.canScrollForward && !list.isScrollInProgress }.first { it }
                // A jump or user drag can cancel this scroll mutation. Keep observing the list afterwards.
                coroutineScope {
                    launch {
                        list.scroll {
                            var previous = withFrameNanos { it }
                            while (list.canScrollForward && touch.resumeAtMs == resumeAt) {
                                val now = withFrameNanos { it }
                                if (touch.resumeAtMs != resumeAt) break
                                // Drop catch-up distance after a stalled frame instead of skipping content.
                                val elapsed = (now - previous).coerceIn(0L, 50_000_000L)
                                scrollBy(speedPx * (elapsed / 1_000_000_000f))
                                previous = now
                            }
                        }
                    }
                }
            }
        }
    }
}
