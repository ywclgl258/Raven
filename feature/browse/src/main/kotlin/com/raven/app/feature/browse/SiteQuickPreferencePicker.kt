package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun <T> SitePreferencePicker(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenBottomSheet(onDismissRequest = onDismiss, title = title) {
        RavenGroupedSection {
            options.forEachIndexed { index, option ->
                if (index > 0) RavenGroupedDivider()
                RavenGroupedRow(
                    title = label(option),
                    trailingContent = if (selected == option) {
                        { Icon(RavenIcons.Outlined.Check, contentDescription = "已选中", tint = colors.crimson) }
                    } else null,
                    onClick = {
                        onSelect(option)
                        onDismiss()
                    },
                )
            }
        }
    }
}

@Composable
internal fun SiteQuickStatus(site: SiteDescriptor, uiState: SiteFunctionsUiState) {
    val colors = LocalRavenColors.current
    val isAgeConfirmation = site.hasCapability(SiteCapability.AGE_CONFIRMATION)
    val accessLabel = if (uiState.supportsAuth || isAgeConfirmation) {
        siteAccessStatusLabel(uiState.authState.isAuthenticated, isAgeConfirmation)
    } else null
    // 镜像 / 访问状态快捷态（RavenBottomSheet 已提供 16.dp 水平内边距）
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.ControlShape)
            .background(colors.surface2)
            .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = RavenIcons.Outlined.Public,
            contentDescription = null,
            tint = colors.crimson,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = buildString {
                append(if (site.mirrorHosts.isNotEmpty()) "${site.mirrorHosts.size + 1} 镜像节点" else "直连")
                if (accessLabel != null) {
                    append(" · ")
                    append(accessLabel)
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
            modifier = Modifier.weight(1f),
        )
        if (uiState.isActiveSite) {
            RavenStatusPill(text = "当前站点", tone = RavenStatusTone.ACCENT)
        }
    }

    val accessNote = site.accessNote
    if (!accessNote.isNullOrBlank()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Info,
                contentDescription = null,
                tint = colors.warning,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = accessNote,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
            )
        }
    }
}
