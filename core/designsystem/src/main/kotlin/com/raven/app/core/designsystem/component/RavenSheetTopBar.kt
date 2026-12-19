package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Standard single-view sheet top bar: Cancel sits on the leading side as a low-emphasis neutral
 * text action, while [RavenSheetDoneAction] carries the sheet's single primary commit.
 */
@Composable
fun RavenSheetCancelAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    text: String = "取消",
    enabled: Boolean = true,
) {
    RavenTextButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        tone = RavenTextButtonTone.Neutral,
        size = RavenButtonSize.Small,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
    )
}

/** Trailing Done action for the single-view sheet top bar; shows inline loading while committing. */
@Composable
fun RavenSheetDoneAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    text: String = "完成",
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    RavenTextButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        loading = loading,
        accent = true,
        size = RavenButtonSize.Small,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
    )
}