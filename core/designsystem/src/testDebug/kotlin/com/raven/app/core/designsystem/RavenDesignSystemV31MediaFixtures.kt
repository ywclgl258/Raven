package com.raven.app.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenAvatar
import com.raven.app.core.designsystem.component.RavenAvatarSize
import com.raven.app.core.designsystem.component.RavenCheckbox
import com.raven.app.core.designsystem.component.RavenContinueWatchingRow
import com.raven.app.core.designsystem.component.RavenDownloadRow
import com.raven.app.core.designsystem.component.RavenDownloadRowState
import com.raven.app.core.designsystem.component.RavenDownloadRowUiModel
import com.raven.app.core.designsystem.component.RavenRadioButton
import com.raven.app.core.designsystem.component.RavenSegmentedTabs
import com.raven.app.core.designsystem.component.RavenSnackbar
import com.raven.app.core.designsystem.component.RavenSnackbarTone
import com.raven.app.core.designsystem.component.RavenSwitch
import com.raven.app.core.designsystem.component.RavenTriStateCheckbox
import com.raven.app.core.designsystem.theme.LocalRavenColors

private data class FixtureSnackbarVisuals(
    override val message: String,
    override val actionLabel: String? = null,
    override val withDismissAction: Boolean = false,
    override val duration: SnackbarDuration = SnackbarDuration.Short,
) : SnackbarVisuals

private class FixtureSnackbarData(
    override val visuals: SnackbarVisuals,
) : SnackbarData {
    override fun performAction() = Unit
    override fun dismiss() = Unit
}

@Composable
internal fun SnackbarAndAvatarFixture() {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("RavenSnackbar (12dp + 3dp Bar)", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
        RavenSnackbar(
            snackbarData = FixtureSnackbarData(FixtureSnackbarVisuals("已复制作品链接到剪贴板", withDismissAction = true)),
            tone = RavenSnackbarTone.NEUTRAL,
        )
        RavenSnackbar(
            snackbarData = FixtureSnackbarData(FixtureSnackbarVisuals("已同步 12 条收藏记录", actionLabel = "查看")),
            tone = RavenSnackbarTone.SUCCESS,
        )
        RavenSnackbar(
            snackbarData = FixtureSnackbarData(FixtureSnackbarVisuals("移动网络已暂停自动缓存", actionLabel = "继续")),
            tone = RavenSnackbarTone.WARNING,
        )
        RavenSnackbar(
            snackbarData = FixtureSnackbarData(FixtureSnackbarVisuals("目标站点返回 403，请重新登录", actionLabel = "登录")),
            tone = RavenSnackbarTone.ERROR,
        )
        Text("RavenAvatar (XS / SM / MD / LG)", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RavenAvatar(name = "Raven", size = RavenAvatarSize.XS)
            RavenAvatar(name = "渡鸦", size = RavenAvatarSize.SM)
            RavenAvatar(name = "Kuro", size = RavenAvatarSize.MD)
            RavenAvatar(name = "Night", size = RavenAvatarSize.LG)
        }
    }
}

@Composable
internal fun DownloadAndContinueFixture() {
    val rows = listOf(
        RavenDownloadRowUiModel(
            title = "Night Train · 4K Remaster",
            state = RavenDownloadRowState.COMPLETED,
            statusText = "已完成",
            progress = 1f,
            byteSummary = "2.4 GB",
            primaryActionLabel = "打开",
            secondaryActionLabel = "分享",
        ),
        RavenDownloadRowUiModel(
            title = "The Paper Observatory Ch.01-12",
            state = RavenDownloadRowState.DOWNLOADING,
            statusText = "下载中 64%",
            progress = 0.64f,
            byteSummary = "312 MB / 486 MB",
            primaryActionLabel = "暂停",
            secondaryActionLabel = "取消",
        ),
        RavenDownloadRowUiModel(
            title = "Winter Orchard Archive",
            state = RavenDownloadRowState.PAUSED_METERED,
            statusText = "计费网络暂停",
            progress = 0.28f,
            byteSummary = "98 MB / 350 MB",
            primaryActionLabel = "继续",
        ),
        RavenDownloadRowUiModel(
            title = "Lost Constellations EP.07",
            state = RavenDownloadRowState.FAILED,
            statusText = "连接超时",
            byteSummary = "0 B / 1.2 GB",
            primaryActionLabel = "重试",
            secondaryActionLabel = "删除",
        ),
        RavenDownloadRowUiModel(
            title = "Signal Hill Complete Box",
            state = RavenDownloadRowState.QUEUED,
            statusText = "排队中",
            byteSummary = "等待队列",
        ),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        rows.forEach { model ->
            RavenDownloadRow(model = model, onPrimaryAction = {}, onSecondaryAction = {})
        }
        RavenContinueWatchingRow(
            title = "The Atlas Room · Director's Cut",
            remainingTimeLabel = "剩余 18:42 · 62%",
            progressFraction = 0.62f,
            onClick = {},
            onRemoveClick = {},
        )
    }
}

@Composable
internal fun SelectionControlsAndTabsFixture() {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text("Radio · Checkbox · Switch", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            RavenRadioButton(selected = true, onClick = {})
            RavenRadioButton(selected = false, onClick = {})
            RavenRadioButton(selected = false, onClick = {}, enabled = false)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            RavenCheckbox(checked = true, onCheckedChange = {})
            RavenCheckbox(checked = false, onCheckedChange = {})
            RavenTriStateCheckbox(state = ToggleableState.Indeterminate, onClick = {})
            RavenCheckbox(checked = false, onCheckedChange = {}, enabled = false)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RavenSwitch(checked = true, onCheckedChange = {})
            RavenSwitch(checked = false, onCheckedChange = {})
            RavenSwitch(checked = false, onCheckedChange = {}, enabled = false)
        }
        Text("RavenSegmentedTabs", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
        RavenSegmentedTabs(
            items = listOf("全部", "视频", "漫画", "音声"),
            selectedItem = "漫画",
            labelProvider = { it },
            onItemSelected = {},
        )
    }
}
