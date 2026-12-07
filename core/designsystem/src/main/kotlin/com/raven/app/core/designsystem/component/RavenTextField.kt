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
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenShapes

/**
 * Unified Dark Obsidian precision text field (`Surface2` default, `ControlStroke` border,
 * `ErrorFill` error ring, `InkPrimary` error text with `ErrorOutline` + `Assertive` live region).
 */
@Suppress("LongParameterList")
@Composable
fun RavenTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    maskInput: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    shape: Shape = RavenShapes.ControlShape,
    containerColor: Color = LocalRavenColors.current.surface2,
) {
    val colors = LocalRavenColors.current
    val resolvedColors = resolveRavenTextFieldColors(colors, containerColor, readOnly)
    val resolvedTrailing: (@Composable () -> Unit)? = trailingIcon ?: if (isError) {
        { Icon(RavenIcons.Outlined.ErrorOutline, contentDescription = null, tint = colors.error, modifier = Modifier.size(16.dp)) }
    } else {
        null
    }
    val resolvedSupporting: (@Composable () -> Unit)? = supportingText?.let { slot ->
        { Box(modifier = if (isError) Modifier.semantics { liveRegion = LiveRegionMode.Assertive } else Modifier) { slot() } }
    }
    if (maskInput) {
        RavenSecureTextField(
            value, onValueChange, modifier, enabled, readOnly, textStyle, label, placeholder,
            leadingIcon, resolvedTrailing, resolvedSupporting, isError, keyboardOptions,
            keyboardActions, interactionSource, shape, resolvedColors,
        )
    } else {
        OutlinedTextField(
            value = value, onValueChange = onValueChange, modifier = modifier, enabled = enabled, readOnly = readOnly,
            textStyle = textStyle, label = label, placeholder = placeholder, leadingIcon = leadingIcon,
            trailingIcon = resolvedTrailing, supportingText = resolvedSupporting, isError = isError,
            keyboardOptions = keyboardOptions, keyboardActions = keyboardActions, singleLine = singleLine,
            maxLines = maxLines, minLines = minLines, interactionSource = interactionSource,
            shape = shape, colors = resolvedColors,
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun RavenSecureTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    readOnly: Boolean,
    textStyle: TextStyle,
    label: (@Composable () -> Unit)?,
    placeholder: (@Composable () -> Unit)?,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    supportingText: (@Composable () -> Unit)?,
    isError: Boolean,
    keyboardOptions: KeyboardOptions,
    keyboardActions: KeyboardActions,
    interactionSource: MutableInteractionSource,
    shape: Shape,
    fieldColors: TextFieldColors,
) {
    val state = rememberTextFieldState(initialText = value)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestActions by rememberUpdatedState(keyboardActions)
    LaunchedEffect(value) {
        if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { latestOnValueChange(it) }
    }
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
        state = state, modifier = modifier, enabled = enabled, textStyle = textStyle,
        label = label?.let { slot -> { slot() } }, placeholder = placeholder,
        leadingIcon = leadingIcon, trailingIcon = trailingIcon, supportingText = supportingText,
        isError = isError, inputTransformation = if (readOnly) InputTransformation { revertAllChanges() } else null,
        textObfuscationMode = TextObfuscationMode.Hidden, keyboardOptions = keyboardOptions,
        onKeyboardAction = actionHandler, shape = shape, colors = fieldColors, interactionSource = interactionSource,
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
