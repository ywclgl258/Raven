package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
internal fun ProfileSyncStatus(
    uiState: ProfileUiState,
    syncTone: RavenStatusTone,
    syncLabel: String,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = uiState.activeSite?.displayName ?: "当前站点",
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (uiState.isIncognito) {
                    "无痕浏览已开启 · 不记录历史"
                } else if (uiState.activeSiteSupportsAccount) {
                    "支持站点登录态与会员功能"
                } else {
                    "当前站点无需登录即可浏览"
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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
}

@Composable
internal fun ProfileAccountSyncOverviewCard(
    uiState: ProfileUiState,
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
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
            .padding(14.dp)
            .testTag("profile_account_sync_card"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ProfileSyncStatus(uiState, syncTone, syncLabel)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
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
