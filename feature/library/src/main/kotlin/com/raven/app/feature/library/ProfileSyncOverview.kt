package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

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
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .padding(14.dp)
            .testTag("profile_account_sync_card"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ProfileSyncStatus(uiState, syncTone, syncLabel)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RavenSecondaryButton(
                text = if (uiState.activeSiteSupportsAccount) "站点账号" else "账号与设置",
                onClick = {
                    if (uiState.activeSiteSupportsAccount && uiState.activeSite != null) {
                        navigator.openSiteAccount(uiState.activeSite.id)
                    } else {
                        navigator.openSiteAccounts()
                    }
                },
                size = RavenButtonSize.Small,
                variant = RavenSecondaryButtonVariant.Surface2,
                leadingIcon = RavenIcons.Outlined.ManageAccounts,
                modifier = Modifier.weight(1f),
            )
            RavenSecondaryButton(
                text = if (uiState.webDavHasConflict) "处理同步冲突" else "备份与同步",
                onClick = navigator::openBackupRestore,
                size = RavenButtonSize.Small,
                variant = if (uiState.webDavHasConflict) {
                    RavenSecondaryButtonVariant.CrimsonTint
                } else {
                    RavenSecondaryButtonVariant.Surface2
                },
                leadingIcon = if (uiState.webDavHasConflict) RavenIcons.Outlined.SyncProblem else RavenIcons.Outlined.CloudDone,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
