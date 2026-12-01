package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.isRavenDynamicColorSupported
import com.raven.app.core.model.ThemeMode

@Composable
internal fun ThemeAppearanceSettings(
    mode: ThemeMode,
    dynamicColorEnabled: Boolean,
    onSelectMode: (ThemeMode) -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
) {
    RavenGroupedSection(title = "应用主题") {
        Column(Modifier.selectableGroup()) {
            themeModeLabels.forEach { (option, label) ->
                val selected = mode == option
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(selected = selected, role = Role.RadioButton) { onSelectMode(option) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RadioButton(selected = selected, onClick = null)
                    Text(text = label, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        RavenGroupedDivider()
        val supported = isRavenDynamicColorSupported
        RavenGroupedRow(
            title = "动态配色",
            subtitle = if (supported) "使用 Android 系统配色" else "需要 Android 12 或更高版本",
            icon = RavenIcons.Outlined.Palette,
            enabled = supported,
            modifier = Modifier.testTag("settings_dynamic_color").toggleable(
                value = supported && dynamicColorEnabled,
                enabled = supported,
                role = Role.Switch,
                onValueChange = onToggleDynamicColor,
            ),
            trailingContent = {
                Switch(checked = supported && dynamicColorEnabled, onCheckedChange = null, enabled = supported)
            },
        )
    }
}

private val themeModeLabels = mapOf(
    ThemeMode.SYSTEM to "跟随系统",
    ThemeMode.LIGHT to "浅色",
    ThemeMode.DARK to "深色",
)
