@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteIncognitoSheet(
    sites: List<SiteDescriptor>,
    incognitoSiteIds: Set<String>,
    globalIncognitoEnabled: Boolean,
    onToggleSiteIncognito: (SiteId, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        detent = com.raven.app.core.designsystem.component.RavenSheetDetent.Large,
        title = "按站点自动无痕",
        subtitle = "开启后在该站点浏览、观看与阅读不写入历史记录与首页续看",
        modifier = Modifier.testTag("settings_site_incognito_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (globalIncognitoEnabled) {
                SettingsNoticeBanner(
                    title = "当前已开启全局无痕模式",
                    message = "全部站点当前均处于无痕状态；关闭全局无痕后，下方按站规则将继续独立生效。",
                    tone = RavenStatusTone.ACCENT,
                )
            }
            RavenGroupedSection(
                title = "站点无痕名单（已启用 ${incognitoSiteIds.size} 个）",
            ) {
                sites.forEachIndexed { idx, site ->
                    if (idx > 0) RavenGroupedDivider(insetWithIcon = true)
                    val checked = site.id.value in incognitoSiteIds
                    RavenGroupedSwitchRow(
                        title = site.displayName,
                        subtitle = site.defaultHost,
                        icon = RavenIcons.Outlined.VisibilityOff,
                        checked = checked,
                        onCheckedChange = { enabled -> onToggleSiteIncognito(site.id, enabled) },
                        modifier = Modifier.testTag("settings_site_incognito_${site.id.value}"),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LicensesAndDisclaimerSheet(
    appInfo: RavenAppInfo,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val libraries = listOf(
        "Kotlin & Coroutines & Serialization" to "Apache-2.0",
        "AndroidX Jetpack Compose / Material 3 / Navigation / Room / DataStore / WorkManager" to "Apache-2.0",
        "AndroidX Media3 (ExoPlayer / HLS / DASH)" to "Apache-2.0",
        "OkHttp 4" to "Apache-2.0",
        "Coil 3" to "Apache-2.0",
        "Jsoup" to "MIT",
        "Koin DI" to "Apache-2.0",
        "ZXing Core (Offline QR Codec)" to "Apache-2.0",
    )

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        presentation = com.raven.app.core.designsystem.component.RavenSheetPresentation.Center,
        title = "开源许可与免责说明",
        subtitle = "渡鸦 Raven v${appInfo.versionName}",
        modifier = Modifier.testTag("settings_licenses_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SettingsNoticeBanner(
                title = "免责与隐私声明",
                message = "渡鸦 (Raven) 是纯本地开源媒体浏览器客户端，不托管、不索引、不分发任何第三方内容，亦不与任何外部站点存在隶属关系。所有历史记录、收藏、片单与站点会话均仅保存在本机，敏感凭据通过 AndroidKeyStore 硬件级密钥加密存储，绝不上传至任何服务器。",
                tone = RavenStatusTone.NEUTRAL,
            )

            RavenGroupedSection(title = "核心开源组件") {
                libraries.forEachIndexed { idx, (name, license) ->
                    if (idx > 0) RavenGroupedDivider()
                    RavenGroupedRow(
                        title = name,
                        value = license,
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            SettingsPrimaryButton(
                text = "关闭",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
