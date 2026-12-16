package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.reader.UpscaleEngineEntry
import com.raven.app.core.media.reader.UpscaleEngineState
import com.raven.app.core.media.reader.UpscaleModelEntry
import com.raven.app.core.media.reader.UpscaleModelState

/**
 * State and callbacks of the AI upscale rows.
 *
 * The settings screen owns the [UpscaleModelViewModel]; every layer below it only receives this
 * snapshot, so no non-screen composable has to hold a ViewModel.
 */
internal data class UpscaleModelRowState(
    val state: UpscaleModelState,
    val model: UpscaleModelEntry?,
    val engine: UpscaleEngineRowState,
    val onDownload: () -> Unit,
    val onDelete: () -> Unit,
)

/** Native engine row: ~10.5 MB, downloaded only after an explicit confirmation. */
internal data class UpscaleEngineRowState(
    val state: UpscaleEngineState,
    val entry: UpscaleEngineEntry?,
    val onDownload: () -> Unit,
    val onDelete: () -> Unit,
)

@Composable
internal fun AiUpscaleModelRow(upscale: UpscaleModelRowState) {
    Column(modifier = Modifier.fillMaxWidth()) {
        AiUpscaleEngineRow(upscale.engine)
        AiUpscaleModelPackageRow(upscale)
    }
}

@Composable
private fun AiUpscaleEngineRow(engine: UpscaleEngineRowState) {
    val colors = LocalRavenColors.current
    val entry = engine.entry
    var confirming by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("settings_ai_upscale_engine"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Memory,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "AI 超分引擎（按需下载）",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.inkPrimary,
                )
                Text(
                    text = engineStatusText(engine.state, entry, confirming),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                )
            }
            if (entry != null) {
                RavenTextButton(
                    text = engineActionLabel(engine.state, confirming),
                    onClick = {
                        when (engine.state) {
                            is UpscaleEngineState.Ready, is UpscaleEngineState.Downloading -> engine.onDelete()
                            else -> confirming = !confirming
                        }
                    },
                    size = RavenButtonSize.Small,
                    modifier = Modifier.testTag("settings_ai_upscale_engine_action"),
                )
            }
        }
        val downloading = engine.state as? UpscaleEngineState.Downloading
        if (downloading != null) {
            RavenCrimsonProgressBar(
                fraction = downloading.downloadedBytes.toFloat() /
                    downloading.totalBytes.coerceAtLeast(1L).toFloat(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (confirming && entry != null && engine.state !is UpscaleEngineState.Ready) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "首次使用需下载 ${megabytes(entry.sizeBytes)} MB，之后离线可用。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkTertiary,
                    modifier = Modifier.weight(1f),
                )
                RavenTextButton(
                    text = "确认下载",
                    onClick = {
                        confirming = false
                        engine.onDownload()
                    },
                    size = RavenButtonSize.Small,
                    modifier = Modifier.testTag("settings_ai_upscale_engine_confirm"),
                )
            }
        }
    }
}

@Composable
private fun AiUpscaleModelPackageRow(upscale: UpscaleModelRowState) {
    val state = upscale.state
    val model = upscale.model ?: return
    val colors = LocalRavenColors.current
    var confirming by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("settings_ai_upscale_model"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Memory,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "AI 超分模型（按需下载）",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.inkPrimary,
                )
                Text(
                    text = statusText(state, model, confirming),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                )
            }
            RavenTextButton(
                text = actionLabel(state, confirming),
                onClick = {
                    when (state) {
                        is UpscaleModelState.Ready, is UpscaleModelState.Downloading -> upscale.onDelete()
                        else -> confirming = !confirming
                    }
                },
                size = RavenButtonSize.Small,
                modifier = Modifier.testTag("settings_ai_upscale_action"),
            )
        }
        val downloading = state as? UpscaleModelState.Downloading
        if (downloading != null) {
            Spacer(modifier = Modifier.height(2.dp))
            RavenCrimsonProgressBar(
                fraction = downloading.downloadedBytes.toFloat() /
                    downloading.totalBytes.coerceAtLeast(1L).toFloat(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (confirming && state !is UpscaleModelState.Ready && state !is UpscaleModelState.Downloading) {
            AiUpscaleModelConfirmRow(
                sizeBytes = model.sizeBytes,
                onConfirm = {
                    confirming = false
                    upscale.onDownload()
                },
            )
        }
        Text(
            text = "模型来自 Qualcomm 的 GitHub 发布页。引擎和模型下载后会校验 SHA-256，未安装时显示原图。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkTertiary,
        )
    }
}

@Composable
private fun AiUpscaleModelConfirmRow(sizeBytes: Long, onConfirm: () -> Unit) {
    val colors = LocalRavenColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "首次使用需下载 ${megabytes(sizeBytes)} MB，之后离线可用。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkTertiary,
            modifier = Modifier.weight(1f),
        )
        RavenTextButton(
            text = "确认下载",
            onClick = onConfirm,
            size = RavenButtonSize.Small,
            modifier = Modifier.testTag("settings_ai_upscale_confirm"),
        )
    }
}

private fun engineActionLabel(state: UpscaleEngineState, confirming: Boolean): String = when (state) {
    is UpscaleEngineState.Ready -> "删除"
    is UpscaleEngineState.Downloading -> "取消"
    is UpscaleEngineState.Failed -> "重试"
    UpscaleEngineState.NotInstalled -> if (confirming) "取消" else "下载"
}

private fun engineStatusText(
    state: UpscaleEngineState,
    entry: UpscaleEngineEntry?,
    confirming: Boolean,
): String = when {
    entry == null -> "当前设备架构暂未提供引擎"
    state is UpscaleEngineState.Ready -> "已就绪 · ${entry.abi} · SHA-256 已校验"
    state is UpscaleEngineState.Downloading ->
        "下载中 ${percent(state.downloadedBytes, state.totalBytes)}% · ${megabytes(entry.sizeBytes)} MB"
    state is UpscaleEngineState.Failed -> "下载失败：${state.message}"
    confirming -> "等待确认下载"
    else -> "ncnn · ${megabytes(entry.sizeBytes)} MB · 未安装"
}

private fun actionLabel(state: UpscaleModelState, confirming: Boolean): String = when (state) {
    is UpscaleModelState.Ready -> "删除"
    is UpscaleModelState.Downloading -> "取消"
    is UpscaleModelState.Failed -> "重试"
    UpscaleModelState.NotDownloaded -> if (confirming) "取消" else "下载"
}

private fun statusText(state: UpscaleModelState, model: UpscaleModelEntry, confirming: Boolean): String = when (state) {
    is UpscaleModelState.Ready -> "已就绪 · ${model.displayName} · ${model.license}"
    is UpscaleModelState.Downloading -> "下载中 ${percent(state.downloadedBytes, state.totalBytes)}% · ${model.displayName}"
    is UpscaleModelState.Failed -> "下载失败：${state.message}"
    UpscaleModelState.NotDownloaded -> if (confirming) {
        "等待确认下载"
    } else {
        "${model.displayName} · ${megabytes(model.sizeBytes)} MB · ${model.description}"
    }
}

private fun percent(downloaded: Long, total: Long): Int {
    val safeTotal = total.coerceAtLeast(1L)
    return ((downloaded * 100L) / safeTotal).toInt().coerceIn(0, 100)
}

private fun megabytes(bytes: Long): String = "%.1f".format(bytes / (1024.0 * 1024.0))
