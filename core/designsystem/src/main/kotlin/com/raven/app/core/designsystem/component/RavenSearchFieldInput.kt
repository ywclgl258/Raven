package com.raven.app.core.designsystem.component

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
import androidx.compose.ui.text.input.TextFieldValue

private const val MAX_PENDING_QUERIES = 32

/** Holds the editor's selection and composition while the caller owns the search query. */
internal class RavenSearchFieldInput(initialQuery: String) {
    var focused by mutableStateOf(false)
    var value by mutableStateOf(textWithEndCursor(initialQuery))
        private set

    private val pendingDispatched = ArrayDeque<String>()
    private var lastExternalQuery = initialQuery

    fun syncExternalQuery(query: String) {
        if (query == lastExternalQuery) {
            if (!focused && query != value.text && pendingDispatched.isEmpty()) reset(query)
            return
        }

        lastExternalQuery = query
        val matchedIndex = pendingDispatched.indexOf(query)
        if (matchedIndex >= 0) {
            // An echo can arrive after newer edits. Leave their text and selection in the field.
            repeat(matchedIndex + 1) { pendingDispatched.removeFirst() }
        } else if (query != value.text) {
            reset(query)
        }
    }

    fun edit(updated: TextFieldValue, onQueryChange: (String) -> Unit) {
        val textChanged = updated.text != value.text
        value = updated
        if (!textChanged) return

        if (pendingDispatched.size >= MAX_PENDING_QUERIES) pendingDispatched.removeFirst()
        pendingDispatched.addLast(updated.text)
        onQueryChange(updated.text)
    }

    fun clearFromButton() {
        reset("")
        if (lastExternalQuery.isNotEmpty()) pendingDispatched.addLast("")
    }

    fun escape(clearFocus: () -> Unit, onClear: () -> Unit) {
        if (value.text.isEmpty()) {
            clearFocus()
        } else {
            reset("")
            onClear()
        }
    }

    private fun reset(query: String) {
        pendingDispatched.clear()
        value = textWithEndCursor(query)
    }
}

private fun textWithEndCursor(text: String) = TextFieldValue(text = text, selection = TextRange(text.length))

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
