package com.raven.app.core.designsystem.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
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
    visualTransformation: VisualTransformation = VisualTransformation.None,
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
    val resolvedTrailing: (@Composable () -> Unit)? = trailingIcon ?: if (isError) {
        { Icon(RavenIcons.Outlined.ErrorOutline, contentDescription = null, tint = colors.error, modifier = Modifier.size(16.dp)) }
    } else {
        null
    }
    val resolvedSupporting: (@Composable () -> Unit)? = supportingText?.let { slot ->
        {
            Box(modifier = if (isError) Modifier.semantics { liveRegion = LiveRegionMode.Assertive } else Modifier) {
                slot()
            }
        }
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = resolvedTrailing,
        supportingText = resolvedSupporting,
        isError = isError,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        interactionSource = interactionSource,
        shape = shape,
        colors = resolveRavenTextFieldColors(colors, containerColor, readOnly),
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
