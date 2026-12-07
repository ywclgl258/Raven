package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import com.raven.app.core.designsystem.R
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect

/**
 * The SINGLE unified search input pill used across all screens in Raven
 * (Search, Cross-Site Search, Favorites, Downloads, Shelves, Subscriptions, Backup).
 *
 * Uses `Surface2` (`#1B1B22`) pill geometry with crisp focus hairline, `>= 48dp` interactive height,
 * and 200% font-scale resilience via [BasicTextField].
 */
@Composable
fun RavenSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "搜索作品、标签、作者…",
    onSearch: ((String) -> Unit)? = null,
    onClear: (() -> Unit)? = null,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    focusRequester: FocusRequester? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val input = remember { RavenSearchFieldInput(query) }
    val focusManager = LocalFocusManager.current
    val feedback = LocalRavenFeedback.current
    val clearQuery = onClear ?: { onQueryChange("") }
    val latestOnQueryChange by rememberUpdatedState(onQueryChange)
    val accessibilityHint = placeholder.ifBlank { stringResource(R.string.raven_nav_search) }
    SideEffect { input.syncExternalQuery(query) }
    LaunchedEffect(input) {
        snapshotFlow { input.state.text.toString() }
            .collect { input.onStateTextChanged(it, latestOnQueryChange) }
    }

    val queryIsEmpty = input.state.text.isEmpty()
    RavenSearchFieldContent(
        focused = input.focused,
        placeholder = placeholder,
        queryIsEmpty = queryIsEmpty,
        showClear = !queryIsEmpty && enabled && !readOnly,
        onClear = {
            feedback.perform(RavenFeedbackEffect.TAP)
            input.clearFromButton()
            clearQuery()
        },
        modifier = modifier,
        trailingContent = trailingContent,
    ) {
        val colors = LocalRavenColors.current
        BasicTextField(
            state = input.state,
            enabled = enabled,
            readOnly = readOnly,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.inkPrimary),
            cursorBrush = SolidColor(colors.crimson),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { onSearch?.invoke(input.state.text.toString()) },
            modifier = Modifier
                .fillMaxWidth()
                .semantics { hintText = accessibilityHint }
                .ravenSearchInput(
                    focusRequester = focusRequester,
                    onFocusChanged = { input.focused = it },
                    onEscape = { input.escape(clearFocus = { focusManager.clearFocus() }, onClear = clearQuery) },
                ),
        )
    }
}
