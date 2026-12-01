package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerPictureSheet(
    resizeMode: VideoResizeMode,
    mirrored: Boolean,
    onSelectResizeMode: (VideoResizeMode) -> Unit,
    onSetMirrored: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenBottomSheet(onDismissRequest = onDismiss, title = "画面") {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenGroupedSection(title = "画面比例") {
                VideoResizeMode.entries.forEachIndexed { index, mode ->
                    if (index > 0) RavenGroupedDivider()
                    RavenGroupedRow(
                        title = mode.label,
                        trailingContent = if (mode == resizeMode) {
                            { Icon(RavenIcons.Outlined.Check, contentDescription = "已选中", tint = colors.crimson) }
                        } else {
                            null
                        },
                        onClick = { onSelectResizeMode(mode) },
                    )
                }
            }
            RavenGroupedSection {
                RavenGroupedSwitchRow(
                    title = "水平镜像",
                    checked = mirrored,
                    onCheckedChange = onSetMirrored,
                )
            }
        }
    }
}
