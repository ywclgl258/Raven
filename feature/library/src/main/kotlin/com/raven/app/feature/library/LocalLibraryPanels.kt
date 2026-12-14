package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

@Composable
internal fun LocalImportProgress(
    importState: LocalImportState,
    onDismissStatus: () -> Unit,
    onCancelImport: () -> Unit,
    onRetryImport: () -> Unit,
) {
    val colors = LocalRavenColors.current
    if (importState.isImporting) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RavenShapes.ControlShape)
                .background(colors.surface2)
                .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RavenCircularProgress(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = colors.crimson,
            )
            Text(
                text = importState.progressMessage ?: "正在导入本地内容…",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkPrimary,
                modifier = Modifier.weight(1f),
            )
            RavenTextButton(
                text = "取消",
                onClick = onCancelImport,
                size = RavenButtonSize.Small,
                tone = RavenTextButtonTone.Neutral,
            )
        }
    } else if (!importState.lastMessage.isNullOrBlank()) {
        LibraryFeedbackBanner(
            message = importState.lastMessage,
            tone = if (importState.isError) RavenStatusTone.ERROR else RavenStatusTone.SUCCESS,
            onDismiss = onDismissStatus,
            actionLabel = if (importState.canRetry) "重试导入" else null,
            onActionClick = if (importState.canRetry) onRetryImport else null,
        )
    }
}

@Composable
internal fun LocalLibraryControlsRow(
    uiState: LocalLibraryUiState,
    filters: LocalLibraryFilterActions,
    pickers: LocalImportPickers,
) {
    val empty = uiState.totalCount == 0 && uiState.kindFilter == LocalLibraryKindFilter.ALL
    var expanded by rememberSaveable { mutableStateOf(false) }
    val allKinds = stringResource(R.string.library_filter_all_kinds)
    Column {
        if (!empty) {
            LibraryFilterRow(actions = {
                RavenTextButton(
                    text = stringResource(R.string.library_import),
                    onClick = { expanded = !expanded },
                    leadingIcon = if (expanded) RavenIcons.Outlined.ExpandLess else RavenIcons.Outlined.Add,
                )
            }) {
                LibraryFilterPicker(
                    title = stringResource(R.string.library_filter_kind),
                    options = LocalLibraryKindFilter.entries,
                    current = uiState.kindFilter,
                    label = { if (it == LocalLibraryKindFilter.ALL) allKinds else it.label },
                    onSelect = filters.selectKindFilter,
                )
                LibraryFilterPicker(
                    title = stringResource(R.string.library_filter_sort),
                    options = LocalLibrarySort.entries,
                    current = uiState.sort,
                    label = LocalLibrarySort::label,
                    onSelect = filters.selectSort,
                )
            }
        }
        if (empty || expanded) LocalImportOptions(pickers, enabled = !uiState.importState.isImporting)
    }
}

@Composable
private fun LocalImportOptions(pickers: LocalImportPickers, enabled: Boolean) {
    val options = listOf(
        ImportOption("导入 CBZ / ZIP 漫画包", "自动自然排序并按内容去重", RavenIcons.Outlined.FolderZip, "cbz", pickers.archive),
        ImportOption("导入图片目录", "选择包含漫画或写真图页的文件夹", RavenIcons.Outlined.FolderOpen, "folder", pickers.folder),
        ImportOption("导入本地视频", "支持 MP4 / MKV / WebM / MOV 等常见格式", RavenIcons.Outlined.Movie, "video", pickers.video),
        ImportOption("导入 EPUB / TXT 小说", "自动解析章节，可在轻小说阅读器中直接阅读", RavenIcons.Outlined.MenuBook, "novel", pickers.novel),
    )
    RavenGroupedSection(title = "快速导入与打开") {
        options.forEachIndexed { index, option ->
            if (index > 0) RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = option.title,
                subtitle = option.subtitle,
                icon = option.icon,
                enabled = enabled,
                showChevron = true,
                onClick = option.onClick,
                modifier = Modifier.testTag("local_import_${option.key}_button"),
            )
        }
    }
}

private class ImportOption(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val key: String,
    val onClick: () -> Unit,
)
