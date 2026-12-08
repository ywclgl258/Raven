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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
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

/** 本地库面板层：本地导入面板与本地书籍网格卡。 */
@Composable
internal fun LocalImportPanel(
    importState: LocalImportState,
    onImportArchive: () -> Unit,
    onImportFolder: () -> Unit,
    onImportVideo: () -> Unit,
    onImportNovel: () -> Unit,
    onDismissStatus: () -> Unit,
    modifier: Modifier = Modifier,
    onCancelImport: () -> Unit = {},
    onRetryImport: () -> Unit = {},
) {
    val colors = LocalRavenColors.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LocalImportProgress(importState, onDismissStatus, onCancelImport, onRetryImport)

        RavenGroupedSection(title = "快速导入与打开") {
            RavenGroupedRow(
                title = "导入 CBZ / ZIP 漫画包",
                subtitle = "自动自然排序并按内容去重",
                icon = RavenIcons.Outlined.FolderZip,
                enabled = !importState.isImporting,
                showChevron = true,
                onClick = onImportArchive,
                modifier = Modifier.testTag("local_import_cbz_button"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "导入图片目录",
                subtitle = "选择包含漫画或写真图页的文件夹",
                icon = RavenIcons.Outlined.FolderOpen,
                enabled = !importState.isImporting,
                showChevron = true,
                onClick = onImportFolder,
                modifier = Modifier.testTag("local_import_folder_button"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "导入本地视频",
                subtitle = "支持 MP4 / MKV / WebM / MOV 等常见格式",
                icon = RavenIcons.Outlined.Movie,
                enabled = !importState.isImporting,
                showChevron = true,
                onClick = onImportVideo,
                modifier = Modifier.testTag("local_import_video_button"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "导入 EPUB / TXT 小说",
                subtitle = "自动解析章节，可在轻小说阅读器中直接阅读",
                icon = RavenIcons.Outlined.MenuBook,
                enabled = !importState.isImporting,
                showChevron = true,
                onClick = onImportNovel,
                modifier = Modifier.testTag("local_import_novel_button"),
            )
        }
    }
}
