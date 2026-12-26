package com.raven.app.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.raven.app.desktop.player.WindowsDetachedPlayerWindow
import com.raven.app.shared.bridge.ProxyStreamRequest
import com.raven.app.shared.bridge.port.AuthBrowserPhase
import com.raven.app.shared.bridge.port.AuthBrowserResult
import com.raven.app.shared.player.state.PlayerStateHolder
import com.raven.app.shared.player.state.ProxyStreamRegistrar
import com.raven.app.shared.ui.LocalRavenPluginCatalog
import com.raven.app.shared.ui.RavenTopTab
import com.raven.app.shared.ui.RavenV2Shell
import com.raven.app.shared.ui.buildPlayerActions
import kotlinx.coroutines.launch

fun main() = application {
    val runtime = remember { DesktopRuntime.open() }
    val windowState = rememberWindowState(width = 1280.dp, height = 800.dp)
    val scope = rememberCoroutineScope()

    var activeTab by remember { mutableStateOf(RavenTopTab.BROWSE) }
    var bossKeyLocked by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var pluginCount by remember { mutableStateOf(0) }
    var proxyPort by remember { mutableStateOf<Int?>(null) }
    var authSiteId by remember { mutableStateOf<String?>(null) }
    var authPhase by remember { mutableStateOf(AuthBrowserPhase.RESETTING) }
    var authMessage by remember { mutableStateOf<String?>(null) }
    val bossKey = remember { BossKeyController { hidden -> windowState.isMinimized = hidden } }
    val fileSystemPort = remember { WindowsFileSystemPort() }
    val playerHolder = remember(runtime, scope) {
        val registrar = object : ProxyStreamRegistrar {
            override suspend fun register(request: ProxyStreamRequest): String =
                runtime.bridge.registerProxyStream(request)

            override suspend fun unregister(streamId: String) =
                runtime.bridge.unregisterProxyStream(streamId)
        }
        PlayerStateHolder(port = runtime.playerPort, scope = scope, proxyRegistrar = registrar)
    }
    val playerState by playerHolder.state.collectAsState()

    LaunchedEffect(runtime) {
        runtime.startServicesLazy()
        pluginCount = runtime.discoveredPluginCount()
        proxyPort = runtime.proxyPort
    }

    Window(
        onCloseRequest = {
            runtime.close()
            exitApplication()
        },
        title = "Raven",
        undecorated = true,
        state = windowState,
        onPreviewKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown) return@Window false
            val action = resolveDesktopShortcut(
                ctrl = event.isCtrlPressed,
                shift = event.isShiftPressed,
                alt = event.isAltPressed,
                keyCode = event.key.nativeKeyCode,
            ) ?: return@Window false
            when (action) {
                DesktopShortcutAction.TAB_BROWSE -> activeTab = RavenTopTab.BROWSE
                DesktopShortcutAction.TAB_LIBRARY -> activeTab = RavenTopTab.LIBRARY
                DesktopShortcutAction.TAB_DOWNLOADS -> activeTab = RavenTopTab.DOWNLOADS
                DesktopShortcutAction.TAB_SETTINGS -> activeTab = RavenTopTab.SETTINGS
                DesktopShortcutAction.TOGGLE_BOSS_KEY -> bossKeyLocked = bossKey.toggle()
                DesktopShortcutAction.TOGGLE_FULLSCREEN -> {
                    windowState.placement = if (windowState.placement == WindowPlacement.Fullscreen) {
                        WindowPlacement.Floating
                    } else {
                        WindowPlacement.Fullscreen
                    }
                }
            }
            true
        },
    ) {
        LaunchedEffect(window) {
            installWindowDropTarget(window) { droppedFiles ->
                val candidates = classifyDroppedFiles(droppedFiles)
                if (candidates.isEmpty()) {
                    statusBanner = "未检测到支持的 CBZ / 视频文件"
                    return@installWindowDropTarget
                }
                scope.launch {
                    val summary = importDroppedFiles(candidates, runtime.bridge)
                    statusBanner = "已导入 ${summary.importedCount} 项，跳过 ${summary.skippedCount} 项"
                    activeTab = RavenTopTab.LIBRARY
                }
            }
        }

        CompositionLocalProvider(LocalRavenPluginCatalog provides runtime.buildLazyPluginCatalog()) {
            RavenV2Shell(
                bridge = runtime.bridge,
                fileSystemPort = fileSystemPort,
                imageLoader = runtime.imageLoader,
                activeTab = activeTab,
                onSelectTab = { activeTab = it },
                bossKeyLocked = bossKeyLocked,
                onUnlockBossKey = {
                    bossKey.unlock()
                    bossKeyLocked = false
                },
                statusBanner = statusBanner,
                onDismissBanner = { statusBanner = null },
                onOpenSiteAuth = { siteId ->
                    authSiteId = siteId
                    authPhase = AuthBrowserPhase.FORUM
                    authMessage = null
                },
                playerPort = runtime.playerPort,
                playerHolderOverride = playerHolder,
                desktopTitleBar = {
                    WindowsTitleBar(
                        loadedPluginCount = pluginCount,
                        proxyPort = proxyPort,
                        isMaximized = windowState.placement == WindowPlacement.Maximized,
                        bossKeyLocked = bossKeyLocked,
                        onToggleBossKey = { bossKeyLocked = bossKey.toggle() },
                        onOpenAuth = {
                            authSiteId = "ehentai"
                            authPhase = AuthBrowserPhase.FORUM
                            authMessage = null
                        },
                        onMinimize = { windowState.isMinimized = true },
                        onToggleMaximize = {
                            windowState.placement = if (windowState.placement == WindowPlacement.Maximized) {
                                WindowPlacement.Floating
                            } else {
                                WindowPlacement.Maximized
                            }
                        },
                        onClose = {
                            runtime.close()
                            exitApplication()
                        },
                    )
                },
            )
        }

        authSiteId?.let { siteId ->
            WindowsSiteAuthDialog(
                siteId = siteId,
                phase = authPhase,
                statusMessage = authMessage,
                onLaunchEdge = {
                    scope.launch {
                        val port = WindowsWebView2AuthPort(runtime.bridge, resolveTempAuthRoot())
                        val res = port.authenticate(DesktopRuntime.defaultAuthRequest(siteId))
                        authMessage = when (res) {
                            is AuthBrowserResult.Succeeded -> "登录成功并已加密保存"
                            AuthBrowserResult.Cancelled -> "隔离会话已退出并清理临时目录"
                            is AuthBrowserResult.Failed -> "失败(${res.phase}): ${res.reason}"
                        }
                    }
                },
                onSubmitCookies = { raw ->
                    scope.launch {
                        val req = DesktopRuntime.defaultAuthRequest(siteId)
                        val port = WindowsWebView2AuthPort(runtime.bridge, resolveTempAuthRoot()) { _, fsm, r ->
                            val parsed = fsm.policy.extractAllowedCookies(listOf(raw))
                            if (!fsm.advanceToCopyIdentity(parsed)) {
                                authPhase = AuthBrowserPhase.TARGET_FAILED
                                return@WindowsWebView2AuthPort AuthBrowserResult.Failed(
                                    fsm.phase,
                                    fsm.policy.missingOrInvalidRequiredCookies(parsed).joinToString("；"),
                                )
                            }
                            fsm.beginTargetLoad()
                            fsm.markTargetReady(r.targetUrl)
                            fsm.beginVerification()
                            authPhase = fsm.phase
                            AuthBrowserResult.Succeeded(parsed, r.targetUrl)
                        }
                        val res = port.authenticate(req)
                        authMessage = when (res) {
                            is AuthBrowserResult.Succeeded -> "已校验并经 DPAPI 加密保存"
                            AuthBrowserResult.Cancelled -> "已取消"
                            is AuthBrowserResult.Failed -> "校验失败: ${res.reason}"
                        }
                    }
                },
                onDismiss = { authSiteId = null },
            )
        }
    }

    if (playerState.playback.detachedWindow) {
        val detachedActions = remember(playerHolder) {
            buildPlayerActions(playerHolder) { playerHolder.setDetachedWindow(false) }
        }
        WindowsDetachedPlayerWindow(
            state = playerState,
            actions = detachedActions,
            nativeMpvLoaded = runtime.playerPort.isNativeMpvLoaded,
            onDockBack = { playerHolder.setDetachedWindow(false) },
            onClose = {
                playerHolder.stop()
                playerHolder.setDetachedWindow(false)
            },
        )
    }
}
