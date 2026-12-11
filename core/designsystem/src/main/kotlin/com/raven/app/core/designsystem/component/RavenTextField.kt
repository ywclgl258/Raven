package com.raven.app.core.designsystem.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActionScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors

/**
 * Unified Dark Obsidian precision text field (`Surface2` default, `ControlStroke` border,
 * `ErrorFill` error ring, `InkPrimary` error text with `ErrorOutline` + `Assertive` live region).
 */
@Composable
fun RavenTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    options: RavenTextFieldOptions = RavenTextFieldOptions(),
) {
    val colors = LocalRavenColors.current
    val textStyle: TextStyle = options.textStyle ?: MaterialTheme.typography.bodyMedium
    val containerColor: Color = options.containerColor ?: colors.surface2
    val resolvedColors = resolveRavenTextFieldColors(colors, containerColor, options.readOnly)
    val resolvedTrailing: (@Composable () -> Unit)? = options.trailingIcon ?: if (options.isError) {
        { Icon(RavenIcons.Outlined.ErrorOutline, contentDescription = null, tint = colors.error, modifier = Modifier.size(16.dp)) }
    } else {
        null
    }
    val resolvedSupporting: (@Composable () -> Unit)? = options.supportingText?.let { slot ->
        { Box(modifier = if (options.isError) Modifier.semantics { liveRegion = LiveRegionMode.Assertive } else Modifier) { slot() } }
    }
    if (options.maskInput) {
        RavenSecureTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier,
            options = options,
            resolvedTrailing = resolvedTrailing,
            resolvedSupporting = resolvedSupporting,
            fieldColors = resolvedColors,
        )
    } else {
        val interactionSource = options.interactionSource ?: remember { MutableInteractionSource() }
        OutlinedTextField(
            value = value, onValueChange = onValueChange, modifier = modifier,
            enabled = options.enabled, readOnly = options.readOnly,
            textStyle = textStyle, label = options.label, placeholder = options.placeholder,
            leadingIcon = options.leadingIcon, trailingIcon = resolvedTrailing,
            supportingText = resolvedSupporting, isError = options.isError,
            keyboardOptions = options.keyboardOptions, keyboardActions = options.keyboardActions,
            singleLine = options.singleLine, maxLines = options.maxLines, minLines = options.minLines,
            interactionSource = interactionSource, shape = options.shape, colors = resolvedColors,
        )
    }
}

@Composable
private fun RavenSecureTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    options: RavenTextFieldOptions,
    resolvedTrailing: (@Composable () -> Unit)?,
    resolvedSupporting: (@Composable () -> Unit)?,
    fieldColors: TextFieldColors,
) {
    val textStyle: TextStyle = options.textStyle ?: MaterialTheme.typography.bodyMedium
    val keyboardOptions: KeyboardOptions = options.keyboardOptions
    val keyboardActions: KeyboardActions = options.keyboardActions
    val interactionSource = options.interactionSource ?: remember { MutableInteractionSource() }
    val state = rememberSyncedTextFieldState(value, onValueChange)
    val latestActions by rememberUpdatedState(keyboardActions)
    val actionHandler = remember(keyboardOptions.imeAction) {
        KeyboardActionHandler { defaultAction ->
            val scope = object : KeyboardActionScope {
                override fun defaultKeyboardAction(imeAction: ImeAction) = defaultAction()
            }
            val callback = when (keyboardOptions.imeAction) {
                ImeAction.Done -> latestActions.onDone
                ImeAction.Go -> latestActions.onGo
                ImeAction.Next -> latestActions.onNext
                ImeAction.Previous -> latestActions.onPrevious
                ImeAction.Search -> latestActions.onSearch
                ImeAction.Send -> latestActions.onSend
                else -> null
            }
            if (callback != null) scope.callback() else defaultAction()
        }
    }
    OutlinedSecureTextField(
        state = state, modifier = modifier, enabled = options.enabled, textStyle = textStyle,
        label = options.label?.let { slot -> { slot() } }, placeholder = options.placeholder,
        leadingIcon = options.leadingIcon, trailingIcon = resolvedTrailing, supportingText = resolvedSupporting,
        isError = options.isError, inputTransformation = if (options.readOnly) InputTransformation { revertAllChanges() } else null,
        textObfuscationMode = TextObfuscationMode.Hidden, keyboardOptions = keyboardOptions,
        onKeyboardAction = actionHandler, shape = options.shape, colors = fieldColors,
        interactionSource = interactionSource,
    )
}

@Composable
internal fun resolveRavenTextFieldColors(
    colors: RavenExtendedColors,
    containerColor: Color,
    readOnly: Boolean,
): TextFieldColors {
    val activeText = if (readOnly) colors.inkSecondary else colors.inkPrimary
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = activeText,
        unfocusedTextColor = activeText,
        disabledTextColor = colors.inkQuaternary,
        errorTextColor = colors.inkPrimary,
        focusedContainerColor = containerColor,
        unfocusedContainerColor = containerColor,
        disabledContainerColor = colors.surface1,
        errorContainerColor = containerColor,
        cursorColor = colors.crimson,
        errorCursorColor = colors.errorFill,
        focusedBorderColor = colors.crimson,
        unfocusedBorderColor = colors.controlStroke,
        disabledBorderColor = colors.hairline,
        errorBorderColor = colors.errorFill,
        focusedLabelColor = colors.crimson,
        unfocusedLabelColor = colors.inkSecondary,
        disabledLabelColor = colors.inkQuaternary,
        errorLabelColor = colors.error,
        focusedPlaceholderColor = colors.inkQuaternary,
        unfocusedPlaceholderColor = colors.inkQuaternary,
        disabledPlaceholderColor = colors.inkQuaternary,
        focusedLeadingIconColor = colors.crimson,
        unfocusedLeadingIconColor = colors.inkSecondary,
        disabledLeadingIconColor = colors.inkQuaternary,
        focusedTrailingIconColor = colors.inkPrimary,
        unfocusedTrailingIconColor = colors.inkSecondary,
        disabledTrailingIconColor = colors.inkQuaternary,
        focusedSupportingTextColor = colors.inkSecondary,
        unfocusedSupportingTextColor = colors.inkTertiary,
        disabledSupportingTextColor = colors.inkQuaternary,
        errorSupportingTextColor = colors.inkPrimary,
    )
}
