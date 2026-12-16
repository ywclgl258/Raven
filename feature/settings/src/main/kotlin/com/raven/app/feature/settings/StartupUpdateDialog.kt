package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonRow
import com.raven.app.core.designsystem.component.RavenDialog
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
fun StartupUpdateDialog(
    state: StartupUpdateState,
    onDownload: () -> Unit,
    onRetryHistory: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val update = state.update
    val release = update.release
    val size = RavenFormatters.formatByteSize(release.asset.sizeBytes)
    var expanded by rememberSaveable(release.tagName) { mutableStateOf(false) }
    val hasDetails = remember(state.history) { state.history.versions.any { it.points != it.summary } }
    RavenDialog(
        onDismissRequest = onDismiss,
        dismissOnScrimClick = !update.isDownloading,
        dismissOnBackPress = !update.isDownloading,
    ) {
        RavenSectionHeader(
            title = "新版本已准备好",
            subtitle = "v${state.currentVersion}  →  ${release.tagName}  ·  $size",
            actionLabel = if (expanded) "看摘要" else "看详情",
            onActionClick = if (hasDetails) ({ expanded = !expanded }) else null,
            showActionChevron = false,
            horizontalPadding = 0.dp,
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).testTag("startup_update_history"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(state.history.versions, key = { it.tag }) { ReleaseHighlightsSection(it, expanded) }
            if (state.loadingHistory) {
                item { Text("正在加载更新记录…", style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary) }
            } else if (!state.history.complete) {
                item { RavenTextButton("部分更新记录未加载，点此重试", onClick = onRetryHistory, maxLines = 2) }
            }
        }
        UpdateDownloadStatus(update, update.downloadProgress)
        update.downloadError?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
        }
        StartupUpdateActions(update, onDownload, onDismiss)
    }
}

@Composable
private fun ReleaseHighlightsSection(version: ReleaseHighlights, expanded: Boolean) {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            version.tag,
            style = MaterialTheme.typography.titleSmall,
            color = colors.crimson,
            modifier = Modifier.semantics { heading() },
        )
        val points = if (expanded) version.points else version.summary
        points.ifEmpty { listOf("此版本未提供更新说明") }.forEach { point ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("•", style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary)
                Text(point, style = MaterialTheme.typography.bodyMedium, color = colors.inkPrimary)
            }
        }
    }
}

@Composable
private fun StartupUpdateActions(update: UpdateUiState.Available, onDownload: () -> Unit, onDismiss: () -> Unit) {
    val label = when {
        update.downloadError != null -> "重试"
        update.release.cachedApk != null -> "立即安装"
        else -> "下载并安装"
    }
    RavenButtonRow(
        primary = { modifier ->
            SettingsPrimaryButton(
                text = label,
                onClick = onDownload,
                loading = update.isDownloading,
                modifier = modifier.testTag("startup_update_install"),
            )
        },
        secondary = { modifier ->
            SettingsSecondaryButton(
                text = if (update.isDownloading) "取消下载" else "稍后再说",
                onClick = onDismiss,
                modifier = modifier,
            )
        },
    )
}
