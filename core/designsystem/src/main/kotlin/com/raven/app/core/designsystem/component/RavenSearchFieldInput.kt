package com.raven.app.core.designsystem.component

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange

private const val MAX_PENDING_QUERIES = 32

/** Holds the editor's selection and composition while the caller owns the search query. */
internal class RavenSearchFieldInput(initialQuery: String) {
    var focused by mutableStateOf(false)
    val state = TextFieldState(initialText = initialQuery, initialSelection = TextRange(initialQuery.length))

    private val pendingDispatched = ArrayDeque<String>()
    private var lastExternalQuery = initialQuery
    private var lastObservedText = initialQuery

    fun syncExternalQuery(query: String) {
        val currentText = state.text.toString()
        if (query == lastExternalQuery) {
            if (!focused && query != currentText && pendingDispatched.isEmpty()) reset(query)
            return
        }

        lastExternalQuery = query
        val matchedIndex = pendingDispatched.indexOf(query)
        if (matchedIndex >= 0) {
            // An echo can arrive after newer edits. Leave their text and selection in the field.
            repeat(matchedIndex + 1) { pendingDispatched.removeFirst() }
        } else if (query != currentText) {
            reset(query)
        }
    }

    fun onStateTextChanged(updated: String, onQueryChange: (String) -> Unit) {
        if (updated == lastObservedText) return
        lastObservedText = updated
        if (pendingDispatched.size >= MAX_PENDING_QUERIES) pendingDispatched.removeFirst()
        pendingDispatched.addLast(updated)
        onQueryChange(updated)
    }

    fun clearFromButton() {
        reset("")
        if (lastExternalQuery.isNotEmpty()) pendingDispatched.addLast("")
    }

    fun escape(clearFocus: () -> Unit, onClear: () -> Unit) {
        if (state.text.isEmpty()) {
            clearFocus()
        } else {
            reset("")
            onClear()
        }
    }

    private fun reset(query: String) {
        pendingDispatched.clear()
        lastObservedText = query
        state.setTextAndPlaceCursorAtEnd(query)
    }
}

internal fun Modifier.ravenSearchInput(
    focusRequester: FocusRequester?,
    onFocusChanged: (Boolean) -> Unit,
    onEscape: () -> Unit,
): Modifier = then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
    .onFocusChanged { onFocusChanged(it.isFocused) }
    .onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyUp || event.key != Key.Escape) return@onPreviewKeyEvent false
        onEscape()
        true
    }
