package com.raven.app.core.designsystem.component

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange

private const val MAX_PENDING_VALUES = 32

/**
 * Bidirectional sync bridge between external string state and Compose [TextFieldState] that
 * suppresses initial/recreation emissions, lagged echoes, and programmatic-reset feedback loops.
 */
internal class SyncedTextFieldBridge(initialValue: String) {
    val state = TextFieldState(initialText = initialValue, initialSelection = TextRange(initialValue.length))

    private val pendingDispatched = ArrayDeque<String>()
    private var lastExternalValue = initialValue
    private var lastObservedText = initialValue

    fun syncExternalValue(value: String) {
        if (value == lastExternalValue) return
        lastExternalValue = value
        val matchedIndex = pendingDispatched.indexOf(value)
        if (matchedIndex >= 0) {
            repeat(matchedIndex + 1) { pendingDispatched.removeFirst() }
        } else if (value != state.text.toString()) {
            pendingDispatched.clear()
            lastObservedText = value
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }

    fun onStateTextChanged(updated: String, onValueChange: (String) -> Unit) {
        if (updated == lastObservedText) return
        lastObservedText = updated
        if (pendingDispatched.size >= MAX_PENDING_VALUES) pendingDispatched.removeFirst()
        pendingDispatched.addLast(updated)
        onValueChange(updated)
    }
}

@Composable
fun rememberSyncedTextFieldState(
    value: String,
    onValueChange: (String) -> Unit,
): TextFieldState {
    val bridge = remember { SyncedTextFieldBridge(value) }
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    LaunchedEffect(value) { bridge.syncExternalValue(value) }
    LaunchedEffect(bridge) {
        snapshotFlow { bridge.state.text.toString() }.collect { bridge.onStateTextChanged(it, latestOnValueChange) }
    }
    return bridge.state
}
