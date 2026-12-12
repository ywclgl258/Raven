@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.media.storage.DuplicateCopy
import com.raven.app.core.media.storage.DuplicateSource
import com.raven.app.core.model.SiteId
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun CopySourcePath(colors: RavenExtendedColors, copy: DuplicateCopy) {
    if (copy.sourceRoot.isNotBlank()) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Folder,
                contentDescription = null,
                tint = colors.inkTertiary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = copy.sourceRoot,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkTertiary,
            )
        }
    }
}

/**
 * 单个副本行。`screenTones` 为屏级语义预算（DESIGN_SYSTEM §8.2）；缺省空集合表示调用方
 * 未接入屏级预算，此时按最严格口径处理：来源胶囊不占用语义容器额度，仅保留形状通道图标。
 */
@Composable
internal fun DuplicateCopyRow(
    colors: RavenExtendedColors,
    siteLabelProvider: (SiteId) -> String,
    deletingIdentityKey: Triple<DuplicateSource, String, String>?,
    onDeleteCopy: (DuplicateCopy) -> Unit,
    copy: DuplicateCopy,
    screenTones: Set<RavenStatusTone> = emptySet(),
) {
    HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
    val isDeleting = deletingIdentityKey == copy.identityKey
    val sourceLabel = if (copy.source == DuplicateSource.LOCAL) "本地导入" else "站点下载"
    val sourceTone = if (copy.source == DuplicateSource.LOCAL) RavenStatusTone.NEUTRAL else RavenStatusTone.SUCCESS

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = copy.title,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RavenStatusPill(
                    text = sourceLabel,
                    tone = resolveStatusTone(sourceTone, screenTones),
                    icon = statusIconFor(sourceTone),
                )
                RavenStatusPill(text = siteLabelProvider(copy.siteId))
                RavenStatusPill(
                    text = "${RavenFormatters.formatPageCount(copy.pageCount)} · ${RavenFormatters.formatByteSize(copy.sizeBytes)}",
                )
            }
            CopySourcePath(colors, copy)
        }

        RavenIconButton(
            onClick = { onDeleteCopy(copy) },
            enabled = !isDeleting && deletingIdentityKey == null,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("duplicate_delete_copy_${copy.id}"),
            contentDescription = "删除副本 ${copy.title}",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.DeleteOutline,
                contentDescription = null,
                tint = if (isDeleting) colors.inkTertiary else colors.error,
            )
        }
    }
}
