package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadGroupRow(
    onRename: (DownloadGroupSummary) -> Unit,
    onClear: (DownloadGroupSummary) -> Unit,
    group: DownloadGroupSummary,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = group.name,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${group.itemCount} 项 · 已完成 ${group.completedCount} · ${RavenFormatters.formatByteSize(group.totalBytes)}",
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        RavenIconButton(
            onClick = { onRename(group) },
            modifier = Modifier.testTag("rename_group_${group.name}"),
            contentDescription = "重命名${group.name}",
        ) {
            Icon(RavenIcons.Outlined.Edit, contentDescription = null, tint = colors.inkSecondary)
        }
        RavenIconButton(
            onClick = { onClear(group) },
            modifier = Modifier.testTag("clear_group_${group.name}"),
            contentDescription = "移除分组${group.name}",
        ) {
            Icon(RavenIcons.Outlined.DeleteOutline, contentDescription = null, tint = colors.error)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadGroupManagerSheet(
    groups: List<DownloadGroupSummary>,
    onCreate: () -> Unit,
    onRename: (DownloadGroupSummary) -> Unit,
    onClear: (DownloadGroupSummary) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "自定义分组",
        subtitle = "分组仅整理下载记录，不会移动或删除媒体文件",
        modifier = Modifier.testTag("downloads_group_manager"),
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenPrimaryButton(
                text = "新建分组并选择下载项",
                onClick = onCreate,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("downloads_create_group"),
                variant = RavenPrimaryButtonVariant.Cta,
            )
            if (groups.isEmpty()) {
                Text(
                    text = "还没有自定义分组。新建后可将多个下载任务一次归入同一组。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(groups, key = DownloadGroupSummary::name) { group ->
                        DownloadGroupRow(onRename, onClear, group)
                    }
                }
            }
        }
    }
}
