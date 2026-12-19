package com.raven.app.desktop.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import com.raven.app.shared.designsystem.component.RavenIcon
import com.raven.app.shared.designsystem.component.RavenIconButton
import com.raven.app.shared.designsystem.component.RavenStatusPill
import com.raven.app.shared.designsystem.component.RavenStatusTone
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.RavenTheme
import com.raven.app.shared.player.state.PlayerUiState
import com.raven.app.shared.player.ui.PlayerActions
import com.raven.app.shared.player.ui.PlayerScreen

/**
 * Detached Windows mini-player window supporting always-on-top pinning and re-docking.
 */
@Composable
fun WindowsDetachedPlayerWindow(
    state: PlayerUiState,
    actions: PlayerActions,
    nativeMpvLoaded: Boolean,
    onDockBack: () -> Unit,
    onClose: () -> Unit,
) {
    val windowState = rememberWindowState(width = 640.dp, height = 400.dp)
    Window(
        onCloseRequest = onClose,
        title = state.title.ifBlank { "Raven Player" },
        undecorated = true,
        alwaysOnTop = state.playback.alwaysOnTop,
        state = windowState,
    ) {
        RavenTheme {
            val colors = LocalRavenColors.current
            Column(modifier = Modifier.fillMaxSize().background(colors.canvas)) {
                WindowDraggableArea {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                            .background(colors.surface1)
                            .padding(horizontal = RavenSpacing.Inline),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Tight),
                    ) {
                        RavenIcon(RavenIcons.Video, contentDescription = null, tint = colors.brandText, size = 16.dp)
                        Text(
                            text = state.title.ifBlank { "独立播放窗" },
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.inkPrimary,
                        )
                        RavenStatusPill(
                            text = if (nativeMpvLoaded) "libmpv" else "预览态",
                            tone = if (nativeMpvLoaded) RavenStatusTone.SUCCESS else RavenStatusTone.WARNING,
                        )
                        Spacer(Modifier.weight(1f))
                        RavenIconButton(
                            icon = if (state.playback.alwaysOnTop) RavenIcons.Bookmark else RavenIcons.BookmarkBorder,
                            contentDescription = "置顶切换",
                            onClick = actions.onToggleAlwaysOnTop,
                        )
                        RavenIconButton(
                            icon = RavenIcons.FullscreenExit,
                            contentDescription = "停靠回主窗口",
                            onClick = onDockBack,
                        )
                        RavenIconButton(
                            icon = RavenIcons.Close,
                            contentDescription = "关闭独立播放窗",
                            onClick = onClose,
                        )
                    }
                }
                PlayerScreen(
                    state = state,
                    actions = actions,
                    videoSurface = { surfaceMod ->
                        Box(modifier = surfaceMod.background(colors.canvas), contentAlignment = Alignment.Center) {
                            Text(
                                text = if (nativeMpvLoaded) "libmpv D3D11VA 输出就绪" else "未检测到 mpv-2.dll（无头预览模式）",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkSecondary,
                            )
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
