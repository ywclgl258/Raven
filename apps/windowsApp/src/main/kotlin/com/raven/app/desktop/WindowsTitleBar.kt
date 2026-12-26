package com.raven.app.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowScope
import com.raven.app.shared.bridge.port.AuthBrowserPhase
import com.raven.app.shared.designsystem.component.RavenIcon
import com.raven.app.shared.designsystem.component.RavenIconButton
import com.raven.app.shared.designsystem.component.RavenModalDialog
import com.raven.app.shared.designsystem.component.RavenStatusPill
import com.raven.app.shared.designsystem.component.RavenStatusTone
import com.raven.app.shared.designsystem.component.RavenTextButton
import com.raven.app.shared.designsystem.component.RavenTextField
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenSpacing

/**
 * Frameless HarmonyOS v5.0 desktop title bar with draggable area, plugin badge,
 * quick Boss Key hide button, site auth shortcut, and window controls.
 */
@Composable
fun WindowScope.WindowsTitleBar(
    loadedPluginCount: Int,
    proxyPort: Int?,
    isMaximized: Boolean,
    bossKeyLocked: Boolean,
    onToggleBossKey: () -> Unit,
    onOpenAuth: () -> Unit,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = LocalRavenColors.current
    WindowDraggableArea {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .background(colors.surface1)
                .padding(horizontal = RavenSpacing.Item),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
        ) {
            RavenIcon(RavenIcons.Video, contentDescription = null, tint = colors.brandText, size = 18.dp)
            Text(text = "Raven", style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
            RavenStatusPill(text = "$loadedPluginCount 插件", tone = RavenStatusTone.BRAND)
            if (proxyPort != null) {
                RavenStatusPill(text = "代理:$proxyPort", tone = RavenStatusTone.SUCCESS)
            }
            Spacer(Modifier.weight(1f))
            RavenIconButton(
                icon = RavenIcons.Lock,
                contentDescription = "站点隔离登录",
                onClick = onOpenAuth,
            )
            RavenIconButton(
                icon = if (bossKeyLocked) RavenIcons.Eye else RavenIcons.EyeOff,
                contentDescription = if (bossKeyLocked) "恢复显示" else "老板键隐藏",
                onClick = onToggleBossKey,
            )
            Spacer(Modifier.width(RavenSpacing.Tight))
            RavenTextButton(text = "—", onClick = onMinimize)
            RavenIconButton(
                icon = if (isMaximized) RavenIcons.FullscreenExit else RavenIcons.Fullscreen,
                contentDescription = if (isMaximized) "还原窗口" else "最大化窗口",
                onClick = onToggleMaximize,
            )
            RavenIconButton(icon = RavenIcons.Close, contentDescription = "关闭窗口", onClick = onClose)
        }
    }
}

/**
 * Isolated WebView2 authentication modal driven by [WindowsSiteAuthFsm].
 * Clears pasted cookies immediately upon confirmation; zero plaintext retained after submit.
 */
@Composable
fun WindowsSiteAuthDialog(
    siteId: String,
    phase: AuthBrowserPhase,
    statusMessage: String?,
    onLaunchEdge: () -> Unit,
    onSubmitCookies: (rawCookies: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    var cookieDraft by remember(siteId) { mutableStateOf("") }

    RavenModalDialog(
        title = "隔离登录 · $siteId",
        onDismissRequest = onDismiss,
        confirmLabel = "校验并加密保存",
        onConfirm = {
            val payload = cookieDraft
            cookieDraft = ""
            onSubmitCookies(payload)
        },
        dismissLabel = "取消",
        onDismiss = onDismiss,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RavenStatusPill(text = "状态: ${phase.name}", tone = RavenStatusTone.BRAND)
            RavenTextButton(text = "启动隔离浏览器", onClick = onLaunchEdge)
        }
        Text(
            text = "隔离窗口使用独立临时 UserDataFolder，退出即递归清空缓存与 Cookie；校验通过后经 DPAPI 加密写入 Vault。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
        )
        RavenTextField(
            value = cookieDraft,
            onValueChange = { cookieDraft = it },
            label = "Cookie 头（可选）",
            placeholder = "粘贴已导出的 Cookie 头（提交后立即清空）",
            singleLine = false,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!statusMessage.isNullOrBlank()) {
            Text(text = statusMessage, style = MaterialTheme.typography.bodySmall, color = colors.brandText)
        }
    }
}
