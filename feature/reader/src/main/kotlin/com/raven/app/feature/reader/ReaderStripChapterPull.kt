package com.raven.app.feature.reader

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class StripChapterPullHint { CONTINUE, RELEASE }

internal class StripChapterPullConnection(
    private val thresholdPx: Float,
    private val canPull: () -> Boolean,
    private val onRelease: () -> Unit,
) : NestedScrollConnection {
    private var drag: DragInteraction.Start? = null
    private var distancePx = 0f
    private val _hint = MutableStateFlow<StripChapterPullHint?>(null)
    val hint = _hint.asStateFlow()

    private fun cancelPull() {
        distancePx = 0f
        _hint.value = null
    }

    fun onDragInteraction(interaction: DragInteraction) {
        when (interaction) {
            is DragInteraction.Start -> {
                cancelPull()
                drag = interaction
            }
            is DragInteraction.Stop -> if (drag === interaction.start) {
                drag = null
                val shouldAdvance = distancePx >= thresholdPx && canPull()
                cancelPull()
                if (shouldAdvance) onRelease()
            }
            is DragInteraction.Cancel -> if (drag === interaction.start) {
                drag = null
                cancelPull()
            }
        }
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && available.y > 0f) cancelPull()
        return Offset.Zero
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && drag != null && canPull() && available.y < 0f) {
            distancePx += -available.y
            _hint.value = if (distancePx >= thresholdPx) StripChapterPullHint.RELEASE else StripChapterPullHint.CONTINUE
        }
        return Offset.Zero
    }
}

@Composable
internal fun rememberStripChapterPull(
    listState: LazyListState,
    nextChapterId: String?,
    enabled: Boolean,
    onRelease: () -> Unit,
): StripChapterPullConnection {
    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnRelease by rememberUpdatedState(onRelease)
    val thresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
    val connection = remember(listState, nextChapterId, thresholdPx) {
        StripChapterPullConnection(
            thresholdPx = thresholdPx,
            canPull = { currentEnabled && !listState.canScrollForward },
            onRelease = { currentOnRelease() },
        )
    }
    LaunchedEffect(listState, connection) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction) connection.onDragInteraction(interaction)
        }
    }
    return connection
}
