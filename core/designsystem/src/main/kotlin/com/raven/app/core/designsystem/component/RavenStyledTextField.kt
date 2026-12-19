package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularSmallTextStyle
import com.raven.app.core.designsystem.theme.tabular

/** Six canonical text-field input variants in Raven Design System v3.1. */
enum class RavenTextFieldVariant {
    SingleLine,
    MultiLine,
    Password,
    Number,
    Pin,
    Url,
}

/** Seven semantic interaction states supported by [RavenStyledTextField]. */
enum class RavenTextFieldState {
    Empty,
    Focused,
    Filled,
    Error,
    Disabled,
    ReadOnly,
    Loading,
}

/** Configuration bundle for [RavenStyledTextField] keeping its parameter surface compact. */
@Immutable
data class RavenTextFieldConfig(
    val label: String? = null,
    val placeholder: String? = null,
    val supportingText: String? = null,
    val errorText: String? = null,
    val unitSuffix: String? = null,
    val maxChars: Int? = null,
    val state: RavenTextFieldState? = null,
    val enabled: Boolean = true,
    val readOnly: Boolean = false,
    val loading: Boolean = false,
    val keyboardActions: KeyboardActions = KeyboardActions.Default,
    val leadingIcon: ImageVector? = null,
)

/** Variant-driven v3.1 text field supporting all 6 [RavenTextFieldVariant] modes and 7 states. */
@Composable
fun RavenStyledTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    variant: RavenTextFieldVariant = RavenTextFieldVariant.SingleLine,
    config: RavenTextFieldConfig = RavenTextFieldConfig(),
) {
    val colors = LocalRavenColors.current
    val isDisabled = !config.enabled || config.state == RavenTextFieldState.Disabled
    val isReadOnly = config.readOnly || config.state == RavenTextFieldState.ReadOnly
    val isLoading = config.loading || config.state == RavenTextFieldState.Loading
    val isError = !config.errorText.isNullOrBlank() || config.state == RavenTextFieldState.Error
    var passwordVisible by rememberSaveable(variant) { mutableStateOf(false) }

    val shape = if (variant == RavenTextFieldVariant.SingleLine) RavenShapes.CapsuleShape else RavenShapes.ControlShape
    val containerColor = if (isDisabled || isReadOnly) colors.surface1 else colors.surface2
    val stateSemantics = Modifier.semantics {
        if (isDisabled) stateDescription = "不可编辑" else if (isReadOnly) stateDescription = "只读"
    }
    val sizeModifier = if (variant == RavenTextFieldVariant.MultiLine) modifier.heightIn(min = 96.dp, max = 240.dp) else modifier
    val maskInput = variant == RavenTextFieldVariant.Password && !passwordVisible
    val useTabular = variant == RavenTextFieldVariant.Number || variant == RavenTextFieldVariant.Pin

    val hasSupporting = !(if (isError) config.errorText else config.supportingText).isNullOrEmpty() ||
        variant == RavenTextFieldVariant.MultiLine || config.maxChars != null
    val supportingSlot: (@Composable () -> Unit)? = if (hasSupporting) {
        { StyledFieldSupportingRow(variant, value.length, config, isError) }
    } else {
        null
    }

    RavenTextField(
        value = value,
        onValueChange = { next ->
            onValueChange(config.maxChars?.let { next.take(it.coerceAtLeast(0)) } ?: next)
        },
        modifier = sizeModifier.then(stateSemantics),
        options = RavenTextFieldOptions(
            enabled = !isDisabled,
            readOnly = isReadOnly,
            textStyle = if (useTabular) MaterialTheme.typography.bodyMedium.tabular() else MaterialTheme.typography.bodyMedium,
            label = config.label?.let { text -> { Text(text) } },
            placeholder = config.placeholder?.let { text -> { Text(text) } },
            leadingIcon = config.leadingIcon?.let { icon -> { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) } },
            trailingIcon = {
                StyledFieldTrailingSlot(
                    variant = variant,
                    value = value,
                    config = config,
                    isLoading = isLoading,
                    isError = isError,
                    interactive = !isDisabled && !isReadOnly,
                    passwordVisible = passwordVisible,
                    onTogglePassword = { passwordVisible = !passwordVisible },
                    onClear = { onValueChange("") },
                )
            },
            supportingText = supportingSlot,
            isError = isError,
            maskInput = maskInput,
            keyboardOptions = keyboardOptionsForVariant(variant),
            keyboardActions = config.keyboardActions,
            singleLine = variant != RavenTextFieldVariant.MultiLine,
            minLines = if (variant == RavenTextFieldVariant.MultiLine) 3 else 1,
            shape = shape,
            containerColor = containerColor,
        ),
    )
}

@Composable
private fun StyledFieldTrailingSlot(
    variant: RavenTextFieldVariant,
    value: String,
    config: RavenTextFieldConfig,
    isLoading: Boolean,
    isError: Boolean,
    interactive: Boolean,
    passwordVisible: Boolean,
    onTogglePassword: () -> Unit,
    onClear: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (isLoading) {
            RavenCircularProgress(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
        }
        if (variant == RavenTextFieldVariant.Number && !config.unitSuffix.isNullOrBlank()) {
            Text(
                text = config.unitSuffix,
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = colors.inkSecondary,
                modifier = Modifier.padding(end = 6.dp),
            )
        }
        if (variant == RavenTextFieldVariant.Password) {
            RavenIconButton(
                icon = if (passwordVisible) RavenIcons.Outlined.VisibilityOff else RavenIcons.Outlined.Visibility,
                contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                onClick = onTogglePassword,
                enabled = interactive,
                iconSize = 18.dp,
            )
        }
        if (variant == RavenTextFieldVariant.Url && value.isNotEmpty() && interactive) {
            RavenIconButton(icon = RavenIcons.Outlined.Close, contentDescription = "清空链接", onClick = onClear, iconSize = 16.dp)
        }
        if (isError) {
            Icon(RavenIcons.Outlined.ErrorOutline, contentDescription = null, tint = colors.error, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun StyledFieldSupportingRow(
    variant: RavenTextFieldVariant,
    valueLength: Int,
    config: RavenTextFieldConfig,
    isError: Boolean,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val message = if (isError) config.errorText.orEmpty() else config.supportingText.orEmpty()
    val showCounter = variant == RavenTextFieldVariant.MultiLine || config.maxChars != null
    if (message.isEmpty() && !showCounter) return

    val alpha = remember(message, isError, motionReduced) { Animatable(if (motionReduced || !isError) 1f else 0f) }
    LaunchedEffect(message, isError, motionReduced) {
        if (motionReduced || !isError) alpha.snapTo(1f)
        else alpha.animateTo(1f, tween(RavenMotion.CONTENT_REVEAL_MS, easing = RavenMotion.HarmonyDecelerationEasing))
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        if (message.isNotEmpty()) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) colors.inkPrimary else colors.inkTertiary,
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer { this.alpha = alpha.value },
            )
        }
        if (showCounter) {
            val counterText = config.maxChars?.let { "$valueLength/$it" } ?: valueLength.toString()
            Text(text = counterText, style = RavenTabularSmallTextStyle, color = colors.inkTertiary)
        }
    }
}

private val VariantKeyboardTypes: Map<RavenTextFieldVariant, KeyboardType> = mapOf(
    RavenTextFieldVariant.SingleLine to KeyboardType.Text,
    RavenTextFieldVariant.MultiLine to KeyboardType.Text,
    RavenTextFieldVariant.Password to KeyboardType.Password,
    RavenTextFieldVariant.Number to KeyboardType.Number,
    RavenTextFieldVariant.Pin to KeyboardType.NumberPassword,
    RavenTextFieldVariant.Url to KeyboardType.Uri,
)

private fun keyboardOptionsForVariant(variant: RavenTextFieldVariant): KeyboardOptions =
    KeyboardOptions(keyboardType = VariantKeyboardTypes.getValue(variant))
