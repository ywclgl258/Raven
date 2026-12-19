package com.raven.app.shared.designsystem.component

import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenShapes

/**
 * Canonical HarmonyOS v5.0 text input wrapper (sole authorized wrapper for bare M3
 * `OutlinedTextField`). Enforces `20dp` radius, `controlStroke` border, `focusRing`, and
 * `inkQuaternary` placeholder contrast rules (`DESIGN_GUIDE.md` §10).
 */
@Composable
fun RavenTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    isError: Boolean = false,
    singleLine: Boolean = true,
    enabled: Boolean = true,
) {
    val colors = LocalRavenColors.current
    var focused by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = singleLine,
        isError = isError,
        shape = RavenShapes.ControlShape,
        label = { Text(label) },
        placeholder = placeholder?.let { hint ->
            { Text(text = hint, color = colors.inkQuaternary) }
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = colors.inkPrimary,
            unfocusedTextColor = colors.inkPrimary,
            focusedBorderColor = colors.focusRing,
            unfocusedBorderColor = colors.controlStroke,
            errorBorderColor = colors.error,
            focusedLabelColor = colors.brandText,
            unfocusedLabelColor = colors.inkSecondary,
            errorLabelColor = colors.error,
            cursorColor = colors.brand,
            focusedPlaceholderColor = colors.inkQuaternary,
            unfocusedPlaceholderColor = colors.inkQuaternary,
        ),
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .ravenFocusRing(focused = focused, shape = RavenShapes.ControlShape, enabled = enabled),
    )
}
