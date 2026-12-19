@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenSheetDoneAction
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.feature.settings.auth.ChallengeWebSessionGate
import org.koin.compose.koinInject
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun ChallengeSiteRows(
    onLaunchChallenge: (SiteId) -> Unit,
    siteRegistry: SiteRegistry,
    challengeSites: List<SiteDescriptor>,
    activeSiteIds: Set<SiteId>,
    onClear: (Pair<SiteId, String>) -> Unit,
) {
    val colors = LocalRavenColors.current
    val displayIds = remember(challengeSites, activeSiteIds) {
        (challengeSites.map { it.id } + activeSiteIds).distinct()
    }
    if (displayIds.isEmpty()) {
        Text(
            text = "当前暂无需要安全验证通道的在线站点，或尚未保存任何验证会话。",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        )
    } else {
        RavenGroupedSection(title = "支持站点与活跃状态") {
            displayIds.forEachIndexed { index, siteId ->
                if (index > 0) RavenGroupedDivider()
                val descriptor = siteRegistry.get(siteId)?.descriptor
                val label = descriptor?.displayName ?: siteId.value
                val active = siteId in activeSiteIds
                RavenGroupedRow(
                    title = label,
                    subtitle = if (active) "已保存加密验证会话" else (descriptor?.defaultHost ?: "未验证"),
                    trailingContent = {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            RavenStatusPill(
                                text = if (active) "已验证" else "未验证",
                                tone = if (active) RavenStatusTone.SUCCESS else RavenStatusTone.NEUTRAL,
                            )
                            if (descriptor != null && SiteCapability.CHALLENGE_VERIFICATION in descriptor.capabilities) {
                                RavenTextButton(
                                    text = if (active) "重验" else "验证",
                                    onClick = {
                                        onLaunchChallenge(siteId)
                                    },
                                )
                            }
                            if (active) {
                                RavenTextButton(
                                    text = "清除",
                                    onClick = { onClear(siteId to label) },
                                )
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
internal fun ChallengeSessionsSheet(
    onLaunchChallenge: (SiteId) -> Unit,
    siteRegistry: SiteRegistry,
    challengeSites: List<SiteDescriptor>,
    activeSiteIds: Set<SiteId>,
    onClear: (Pair<SiteId, String>) -> Unit,
    onClose: () -> Unit,
) {
    RavenBottomSheet(
        onDismissRequest = onClose,
        title = "站点安全验证会话",
        subtitle = "仅存储非身份 cf_clearance 凭证与对应 UA，绝不纳入备份或泄露至第三方",
        trailingAction = { RavenSheetDoneAction(text = "完成", onClick = onClose) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ChallengeSiteRows(onLaunchChallenge, siteRegistry, challengeSites, activeSiteIds, onClear)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChallengeSessionSettingsRow(
    onLaunchChallenge: (SiteId) -> Unit,
    snackbarHostState: SnackbarHostState,
    siteRegistry: SiteRegistry = koinInject(),
    sessionStore: SiteSessionStore = koinInject(),
) {
    val scope = rememberCoroutineScope()
    var sheetOpen by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var pendingClearSite by remember { mutableStateOf<Pair<SiteId, String>?>(null) }

    val challengeSites = remember(siteRegistry, revision) {
        siteRegistry.allDescriptors().filter { SiteCapability.CHALLENGE_VERIFICATION in it.capabilities }
    }
    val activeSiteIds = remember(sessionStore, revision) {
        sessionStore.listChallengeSiteIds()
    }

    RavenGroupedRow(
        title = "站点安全验证会话",
        subtitle = "管理 Cloudflare 等人工安全验证产生的加密临时会话（与账号完全隔离）",
        value = if (activeSiteIds.isEmpty()) "无活跃会话" else "${activeSiteIds.size} 个活跃",
        icon = RavenIcons.Outlined.VerifiedUser,
        showChevron = true,
        onClick = {
            revision += 1
            sheetOpen = true
        },
        modifier = Modifier.testTag("settings_challenge_sessions_row"),
    )

    if (sheetOpen && pendingClearSite == null) {
        ChallengeSessionsSheet(
            onLaunchChallenge = { siteId ->
                    sheetOpen = false
                    onLaunchChallenge(siteId)
                },
            siteRegistry = siteRegistry,
            challengeSites = challengeSites,
            activeSiteIds = activeSiteIds,
            onClear = { pendingClearSite = it },
            onClose = { sheetOpen = false },
        )
    }

    pendingClearSite?.let { (siteId, label) ->
        RavenConfirmDialog(
            title = "清除安全验证会话？",
            message = "将删除 $label 的本地加密验证状态（不影响任何站点登录账号），下次遇到验证时需重新手动完成。",
            confirmLabel = "确认清除",
            destructive = true,
            onConfirm = {
                sessionStore.clearChallengeSession(siteId)
                ChallengeWebSessionGate.requestProfilePurge()
                pendingClearSite = null
                revision += 1
                scope.launch {
                    snackbarHostState.showSnackbar(
                        "已清除 $label 的安全验证会话",
                        duration = SnackbarDuration.Short,
                    )
                }
            },
            onDismissRequest = { pendingClearSite = null },
        )
    }
}
