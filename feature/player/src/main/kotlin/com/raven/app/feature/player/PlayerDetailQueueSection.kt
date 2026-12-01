package com.raven.app.feature.player

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal fun LazyListScope.playerDetailQueue(
    uiState: PlayerUiState,
    onConfirmQueueNext: () -> Unit,
    onEndQueue: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    // 1. Sequential Queue Next confirmation card
    val queue = uiState.queue
    if (queue != null) {
        item(key = "queue_next_card") {
            SequentialQueueNextCard(
                queue = queue,
                onConfirmNext = onConfirmQueueNext,
                onEndQueue = onEndQueue,
                onOpenQueue = onOpenQueue,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp),
            )
        }
    }
}
