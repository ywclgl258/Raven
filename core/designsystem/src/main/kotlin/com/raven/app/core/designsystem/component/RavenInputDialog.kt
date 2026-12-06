package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import kotlinx.coroutines.yield

/** Focused single-field modal for tasks such as renaming, creating a shelf, and adding a tag. */
@Composable
fun RavenInputDialog(
    onDismissRequest: () -> Unit,
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    message: String? = null,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    cancelLabel: String = "取消",
    confirmEnabled: Boolean = value.isNotBlank(),
    confirmLoading: Boolean = false,
    singleLine: Boolean = true,
) {
    val scrollState = rememberScrollState()
    RavenDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        dismissOnScrimClick = !confirmLoading,
        dismissOnBackPress = !confirmLoading,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenInputDialogHeading(title, message)
            RavenDialogTextInput(
                value = value,
                onValueChange = onValueChange,
                placeholder = placeholder,
                supportingText = supportingText,
                isError = isError,
                singleLine = singleLine,
                enabled = !confirmLoading,
                onDone = { if (confirmEnabled && !confirmLoading) onConfirm() },
            )
        }
        RavenButtonRow(
            secondary = { buttonModifier ->
                RavenSecondaryButton(
                    text = cancelLabel,
                    onClick = onDismissRequest,
                    enabled = !confirmLoading,
                    modifier = buttonModifier,
                )
            },
            primary = { buttonModifier ->
                RavenPrimaryButton(
                    text = confirmLabel,
                    onClick = onConfirm,
                    enabled = confirmEnabled,
                    loading = confirmLoading,
                    modifier = buttonModifier,
                )
            },
        )
    }
}

@Composable
private fun RavenInputDialogHeading(title: String, message: String?) {
    val colors = LocalRavenColors.current
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = colors.inkPrimary,
            modifier = Modifier.semantics { heading() },
        )
        if (!message.isNullOrBlank()) {
            Text(text = message, style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary)
        }
    }
}

@Composable
private fun RavenDialogTextInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String?,
    supportingText: String?,
    isError: Boolean,
    singleLine: Boolean,
    enabled: Boolean,
    onDone: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        yield()
        runCatching { focusRequester.requestFocus() }
    }
    RavenTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
        enabled = enabled,
        singleLine = singleLine,
        isError = isError,
        placeholder = placeholder?.let { hint ->
            { Text(text = hint, style = MaterialTheme.typography.bodyMedium, color = colors.inkQuaternary) }
        },
        supportingText = supportingText?.let { support ->
            {
                Text(
                    text = support,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isError) colors.error else colors.inkSecondary,
                )
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
    )
}

/** Compact blocking modal for waits that need to prevent other actions. */
@Composable
fun RavenLoadingDialog(
    message: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    onDismissRequest: () -> Unit = {},
    dismissable: Boolean = false,
) {
    val colors = LocalRavenColors.current
    RavenDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        dismissOnScrimClick = dismissable,
        dismissOnBackPress = dismissable,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            RavenCircularProgress(
                color = colors.crimson,
                trackColor = colors.surface3,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(28.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!title.isNullOrBlank()) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.inkPrimary,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                Text(text = message, style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary)
            }
        }
    }
}
