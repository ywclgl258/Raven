package com.raven.app.shared.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenShapes
import com.raven.app.shared.designsystem.theme.RavenSpacing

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

/**
 * HarmonyOS v5.0 tonal capsule search pill (`surface2`, zero heavy outline at rest, `focusRing` on
 * keyboard focus, IME Search action, and compact clear action).
 */
@Composable
fun RavenSearchPill(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "搜索",
    enabled: Boolean = true,
) {
    val colors = LocalRavenColors.current
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .heightIn(min = 42.dp)
            .onFocusChanged { focused = it.isFocused }
            .ravenFocusRing(focused = focused, shape = RavenShapes.CapsuleShape, enabled = enabled)
            .clip(RavenShapes.CapsuleShape)
            .background(if (focused) colors.surface3 else colors.surface2)
            .padding(horizontal = RavenSpacing.Item, vertical = RavenSpacing.Inline),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
    ) {
        RavenIcon(
            imageVector = RavenIcons.Search,
            contentDescription = null,
            tint = if (focused) colors.brandText else colors.inkTertiary,
            size = 18.dp,
        )
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.inkPrimary),
                cursorBrush = SolidColor(colors.brand),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty() && enabled) {
            Box(
                modifier = Modifier
                    .ravenTouchTarget(48.dp)
                    .clip(RavenShapes.PillShape)
                    .clickable(role = Role.Button, onClick = { onValueChange("") })
                    .padding(RavenSpacing.Tight),
                contentAlignment = Alignment.Center,
            ) {
                RavenIcon(
                    imageVector = RavenIcons.Close,
                    contentDescription = "清除搜索",
                    tint = colors.inkSecondary,
                    size = 16.dp,
                )
            }
        }
    }
}
