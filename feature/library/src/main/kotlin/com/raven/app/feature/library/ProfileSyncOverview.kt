package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButton
import com.raven.app.core.designsystem.component.RavenButtonConfig
import com.raven.app.core.designsystem.component.RavenButtonEmphasis
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenButtonTone
import com.raven.app.core.designsystem.component.RavenGlassButtonStyle
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.ravenCardSurface

@Composable
private fun ProfileSiteInfo(uiState: ProfileUiState, modifier: Modifier) {
    val colors = LocalRavenColors.current
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = uiState.activeSite?.displayName ?: "当前站点",
            style = MaterialTheme.typography.titleMedium,
            color = colors.inkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = if (uiState.isIncognito) {
                "无痕浏览已开启 · 不记录历史"
            } else if (uiState.activeSiteSupportsAccount) {
                "可登录站点账号"
            } else {
                "无需登录即可浏览"
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun ProfileAccountSyncOverviewCard(
    uiState: ProfileUiState,
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
) {
    val syncTone = when {
        uiState.webDavHasConflict -> RavenStatusTone.WARNING
        uiState.webDavLastSyncAt > 0L -> RavenStatusTone.SUCCESS
        else -> RavenStatusTone.NEUTRAL
    }
    val syncLabel = when {
        uiState.webDavHasConflict -> "同步存在冲突"
        uiState.webDavLastSyncAt > 0L -> "已同步 · ${formatRelativeTime(uiState.webDavLastSyncAt)}"
        else -> "未配置云同步"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .ravenCardSurface()
            .padding(16.dp)
            .testTag("profile_account_sync_card"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ProfileAccountRow {
            ProfileSiteInfo(uiState, Modifier.weight(1f))
            RavenStatusPill(
                text = syncLabel,
                tone = syncTone,
                icon = when {
                    uiState.webDavHasConflict -> RavenIcons.Outlined.SyncProblem
                    uiState.webDavLastSyncAt > 0L -> RavenIcons.Filled.CloudDone
                    else -> RavenIcons.Outlined.CloudOff
                },
            )
        }

        ProfileAccountRow {
            RavenButton(
                text = if (uiState.activeSiteSupportsAccount) "站点账号" else "账号与设置",
                onClick = {
                    if (uiState.activeSiteSupportsAccount && uiState.activeSite != null) {
                        navigator.openSiteAccount(uiState.activeSite.id)
                    } else {
                        navigator.openSiteAccounts()
                    }
                },
                emphasis = RavenButtonEmphasis.Medium,
                tone = RavenButtonTone.Neutral,
                size = RavenButtonSize.Small,
                config = RavenButtonConfig(
                    leadingIcon = RavenIcons.Outlined.ManageAccounts,
                    glassStyle = RavenGlassButtonStyle.Glass,
                ),
                modifier = Modifier.weight(1f),
            )
            RavenButton(
                text = if (uiState.webDavHasConflict) "处理同步冲突" else "备份与同步",
                onClick = navigator::openBackupRestore,
                emphasis = if (uiState.webDavHasConflict) RavenButtonEmphasis.High else RavenButtonEmphasis.Medium,
                tone = if (uiState.webDavHasConflict) RavenButtonTone.Brand else RavenButtonTone.Neutral,
                size = RavenButtonSize.Small,
                config = RavenButtonConfig(
                    leadingIcon = if (uiState.webDavHasConflict) RavenIcons.Outlined.SyncProblem else RavenIcons.Outlined.CloudDone,
                    glassStyle = if (uiState.webDavHasConflict) {
                        RavenGlassButtonStyle.GlassProminent
                    } else {
                        RavenGlassButtonStyle.Glass
                    },
                ),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ProfileAccountRow(content: @Composable FlowRowScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            maxItemsInEachRow = if (maxWidth < 288.dp * LocalDensity.current.fontScale) 1 else 2,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}
