package com.raven.app.feature.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.raven.app.core.designsystem.component.RavenDangerButton
import com.raven.app.core.designsystem.component.RavenMorphIconButton
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenTextField
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

/**
 * Settings primary button delegating to the unified [RavenPrimaryButton] / [RavenDangerButton] family.
 */
@Composable
internal fun SettingsPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    destructive: Boolean = false,
    icon: ImageVector? = null,
    success: Boolean = false,
    failure: Boolean = false,
) {
    if (destructive) {
        RavenDangerButton(
            text = text,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            loading = loading,
            leadingIcon = icon,
        )
    } else {
        RavenPrimaryButton(
            text = text,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            loading = loading,
            success = success,
            failure = failure,
            variant = RavenPrimaryButtonVariant.Cta,
            leadingIcon = icon,
        )
    }
}

/**
 * Settings secondary button delegating to the unified [RavenSecondaryButton] / [RavenDangerButton] family.
 */
@Composable
internal fun SettingsSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    icon: ImageVector? = null,
) {
    if (destructive) {
        RavenDangerButton(
            text = text,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            outlined = true,
            leadingIcon = icon,
        )
    } else {
        RavenSecondaryButton(
            text = text,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            leadingIcon = icon,
        )
    }
}

/**
 * Unified Obsidian text field for credentials, passwords, and cookie strings.
 */
@Composable
internal fun SettingsTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 6,
    isPassword: Boolean = false,
    passwordVisible: Boolean = false,
    onTogglePasswordVisibility: (() -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val colors = LocalRavenColors.current

    RavenTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        isError = isError,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
            )
        },
        placeholder = placeholder?.let { hint ->
            {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkTertiary,
                )
            }
        },
        supportingText = supportingText?.let { support ->
            {
                Text(
                    text = support,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isError) colors.error else colors.inkTertiary,
                )
            }
        },
        visualTransformation = if (isPassword && !passwordVisible) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        trailingIcon = if (isPassword && onTogglePasswordVisibility != null) {
            {
                RavenMorphIconButton(
                    glyph = if (passwordVisible) RavenMorphIcons.VisibilityOff else RavenMorphIcons.VisibilityOn,
                    contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                    onClick = onTogglePasswordVisibility,
                    tint = colors.inkSecondary,
                    springPreset = MorphSpringPreset.SNAPPY,
                )
            }
        } else {
            null
        },
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        shape = RavenShapes.ControlShape,
        containerColor = colors.surface2,
    )
}
