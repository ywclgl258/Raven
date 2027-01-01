@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings.auth

import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.raven.app.core.designsystem.component.RavenBackAction
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun AuthToolbar(
    colors: RavenExtendedColors,
    siteDisplayName: String,
    verificationMode: VerificationMode,
    phase: SiteAuthPhase,
    phaseLabel: String,
    onClose: () -> Unit,
) {
    RavenTopBar(
        title = if (verificationMode == VerificationMode.CHALLENGE) {
            "$siteDisplayName 安全验证"
        } else {
            "$siteDisplayName 官方登录"
        },
        subtitle = "安全隔离会话 · 已启用防截屏保护",
        navigationIcon = {
            RavenBackAction(
                onClick = onClose,
                modifier = Modifier.testTag("site_auth_close_button"),
                contentDescription = if (verificationMode == VerificationMode.CHALLENGE) "取消验证" else "取消登录",
            )
        },
        actions = {
            RavenStatusPill(
                text = phaseLabel,
                tone = when (phase) {
                    SiteAuthPhase.TARGET_FAILED -> RavenStatusTone.ERROR
                    SiteAuthPhase.TARGET_READY, SiteAuthPhase.VERIFYING -> RavenStatusTone.SUCCESS
                    else -> RavenStatusTone.NEUTRAL
                },
                icon = RavenIcons.Outlined.Lock,
            )
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SiteAuthContent(
    state: SiteAuthContentState,
    actions: SiteAuthContentActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .imePadding()
            .testTag("site_auth_activity_root"),
    ) {
        AuthToolbar(colors, state.siteDisplayName, state.verificationMode, state.phase, state.phaseLabel, actions.onClose)

        AuthStatus(
            colors, state.siteDisplayName, state.verificationMode, state.phase, state.statusMessage, state.statusIsError,
            state.browserAvailable, actions.onPrimaryAction, actions.onRestart, actions.onOpenExternalBrowser,
            actions.onOpenManualImport, state.availableChallengeHosts, state.selectedChallengeHost,
            state.webViewVersionInfo, actions.onSelectChallengeHost,
        )

        if (state.pageProgress in 1..99) {
            RavenLinearProgress(
                progress = { state.pageProgress / 100f },
                color = colors.crimson,
                trackColor = colors.surface3,
                height = 2.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("site_auth_progress_bar"),
            )
        } else {
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
        }

        key(state.webSessionNonce) {
            AndroidView(
                factory = { ctx ->
                    FrameLayout(ctx).apply {
                        actions.createWebView()?.let { web ->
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
                    (container.getChildAt(0) as? WebView)?.let(actions.onReleaseWebView)
                },
            )
        }
    }

    if (state.verificationMode == VerificationMode.CHALLENGE && state.manualImportOpen) {
        ChallengeManualImportSheet(
            siteDisplayName = state.siteDisplayName,
            onExtractFile = actions.onExtractManualImportFile,
            onSubmit = actions.onSubmitManualImport,
            onDismiss = actions.onDismissManualImport,
        )
    }
}
