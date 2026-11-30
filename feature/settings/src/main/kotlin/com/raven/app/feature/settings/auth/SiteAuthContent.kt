package com.raven.app.feature.settings.auth

import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.feature.settings.SettingsPrimaryButton
import com.raven.app.feature.settings.SettingsSecondaryButton

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SiteAuthContent(
    siteDisplayName: String,
    verificationMode: VerificationMode,
    phase: SiteAuthPhase,
    phaseLabel: String,
    statusMessage: String,
    statusIsError: Boolean,
    pageProgress: Int,
    webSessionNonce: Int,
    onClose: () -> Unit,
    onPrimaryAction: () -> Unit,
    onRestart: () -> Unit,
    onOpenExternalBrowser: () -> Unit,
    createWebView: () -> WebView?,
    onReleaseWebView: (WebView) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .safeDrawingPadding()
            .imePadding()
            .testTag("site_auth_activity_root"),
    ) {
        RavenTopBar(
            title = if (verificationMode == VerificationMode.CHALLENGE) {
                "$siteDisplayName 安全验证"
            } else {
                "$siteDisplayName 官方登录"
            },
            subtitle = "安全隔离会话 · 已启用防截屏保护",
            navigationIcon = {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("site_auth_close_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = if (verificationMode == VerificationMode.CHALLENGE) "取消验证" else "取消登录",
                        tint = colors.inkPrimary,
                    )
                }
            },
            actions = {
                RavenStatusPill(
                    text = phaseLabel,
                    tone = when (phase) {
                        SiteAuthPhase.TARGET_FAILED -> RavenStatusTone.ERROR
                        SiteAuthPhase.TARGET_READY, SiteAuthPhase.VERIFYING -> RavenStatusTone.SUCCESS
                        else -> RavenStatusTone.NEUTRAL
                    },
                    icon = Icons.Outlined.Lock,
                )
            },
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface1)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = if (verificationMode == VerificationMode.CHALLENGE) {
                    "请在下方页面手动完成 $siteDisplayName 的安全验证，通过后点击「保存验证状态」。仅保存非身份 cf_clearance 凭证，退出即清空临时 WebView 数据。"
                } else {
                    "在官方登录页完成后，应用将验证 $siteDisplayName 的访问权限，并在退出时自动清空所有临时 WebView 数据。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
            )
            Text(
                text = statusMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = if (statusIsError || phase == SiteAuthPhase.TARGET_FAILED) colors.error else colors.inkPrimary,
                modifier = Modifier
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("site_auth_status_text"),
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SettingsPrimaryButton(
                    text = when {
                        verificationMode == VerificationMode.CHALLENGE -> "保存验证状态"
                        phase == SiteAuthPhase.TARGET_FAILED -> "重试校验"
                        else -> "验证登录"
                    },
                    icon = Icons.Rounded.Check,
                    enabled = phase.canVerify,
                    loading = phase == SiteAuthPhase.VERIFYING || phase == SiteAuthPhase.COPYING_IDENTITY,
                    onClick = onPrimaryAction,
                    modifier = Modifier.testTag("site_auth_verify_button"),
                )
                SettingsSecondaryButton(
                    text = if (verificationMode == VerificationMode.CHALLENGE) "重新加载" else "重新登录",
                    icon = Icons.Rounded.Refresh,
                    enabled = phase.canRestart,
                    onClick = onRestart,
                    modifier = Modifier.testTag("site_auth_restart_button"),
                )
                SettingsSecondaryButton(
                    text = "用浏览器打开",
                    icon = Icons.Outlined.OpenInBrowser,
                    onClick = onOpenExternalBrowser,
                    modifier = Modifier.testTag("site_auth_external_browser_button"),
                )
            }
        }

        if (pageProgress in 1..99) {
            LinearProgressIndicator(
                progress = { pageProgress / 100f },
                color = colors.crimson,
                trackColor = colors.surface3,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .testTag("site_auth_progress_bar"),
            )
        } else {
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
        }

        key(webSessionNonce) {
            AndroidView(
                factory = { ctx ->
                    FrameLayout(ctx).apply {
                        createWebView()?.let { web ->
                            addView(
                                web,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                ),
                            )
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                onRelease = { container ->
                    (container.getChildAt(0) as? WebView)?.let(onReleaseWebView)
                },
            )
        }
    }
}
