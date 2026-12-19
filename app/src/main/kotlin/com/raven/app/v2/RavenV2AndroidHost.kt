package com.raven.app.v2

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.raven.app.core.model.SiteId
import com.raven.app.shared.designsystem.component.RavenErrorState
import com.raven.app.shared.designsystem.component.RavenLoadingIndicator
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenTheme
import com.raven.app.shared.ui.LocalRavenPluginCatalog
import com.raven.app.shared.ui.LocalRavenVideoSurfaceSlot
import com.raven.app.shared.ui.RavenTopTab
import com.raven.app.shared.ui.RavenV2Shell
import com.raven.app.v2.player.AndroidMedia3PlayerPort
import com.raven.app.v2.player.AndroidMedia3TextureSurface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

/**
 * Android host wrapper rendering the unified CMP [RavenV2Shell] with SAF document pickers
 * and isolated v1 `SiteAuthActivity` handoff.
 */
@Composable
fun RavenV2AndroidHost(
    runtime: AndroidRavenV2Runtime,
    onOpenSiteAuth: (SiteId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val runtimeState by runtime.state.collectAsState()
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableStateOf(RavenTopTab.BROWSE) }
    val fileSystemPort = rememberAndroidFileSystemPort()
    val playerPort = rememberAndroidPlayerPort(runtime)

    LaunchedEffect(runtime) { runtime.initializeIfNeeded() }

    when (val state = runtimeState) {
        is AndroidV2RuntimeState.Ready -> {
            val lazyCatalog = remember(state) { runtime.buildLazyPluginCatalog() }
            val videoSurfaceSlot: @Composable (Modifier) -> Unit = remember(playerPort) {
                { surfaceMod ->
                    AndroidMedia3TextureSurface(playerPort = playerPort, modifier = surfaceMod)
                }
            }
            CompositionLocalProvider(
                LocalRavenPluginCatalog provides lazyCatalog,
                LocalRavenVideoSurfaceSlot provides videoSurfaceSlot,
            ) {
                RavenV2Shell(
                    bridge = state.bridge,
                    fileSystemPort = fileSystemPort,
                    imageLoader = state.imageLoader,
                    activeTab = activeTab,
                    onSelectTab = { activeTab = it },
                    onOpenSiteAuth = { siteId -> onOpenSiteAuth(SiteId(siteId)) },
                    playerPort = playerPort,
                    modifier = modifier,
                )
            }
        }
        is AndroidV2RuntimeState.Unavailable -> RavenTheme {
            Box(
                modifier = modifier.fillMaxSize().background(LocalRavenColors.current.canvas),
                contentAlignment = Alignment.Center,
            ) {
                RavenErrorState(
                    title = "新内核暂不可用",
                    message = state.reason,
                    onRetry = { scope.launch { runtime.initializeIfNeeded() } },
                )
            }
        }
        AndroidV2RuntimeState.Idle -> RavenTheme {
            Box(
                modifier = modifier.fillMaxSize().background(LocalRavenColors.current.canvas),
                contentAlignment = Alignment.Center,
            ) {
                RavenLoadingIndicator(label = "正在初始化 Raven v2 内核")
            }
        }
    }
}

@Composable
private fun rememberAndroidFileSystemPort(): AndroidFileSystemPort {
    val context = LocalContext.current
    val pendingOpen = remember { mutableStateOf<CompletableDeferred<String?>?>(null) }
    val pendingSave = remember { mutableStateOf<CompletableDeferred<String?>?>(null) }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        pendingOpen.value?.complete(uri?.toString())
        pendingOpen.value = null
    }
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        pendingSave.value?.complete(uri?.toString())
        pendingSave.value = null
    }
    return remember(context) {
        AndroidFileSystemPort(
            context = context,
            openPicker = { mimeTypes ->
                CompletableDeferred<String?>().also { deferred ->
                    pendingOpen.value = deferred
                    openLauncher.launch(mimeTypes)
                }.await()
            },
            savePicker = { suggestedName ->
                CompletableDeferred<String?>().also { deferred ->
                    pendingSave.value = deferred
                    saveLauncher.launch(suggestedName)
                }.await()
            },
        )
    }
}

@Composable
private fun rememberAndroidPlayerPort(
    runtime: AndroidRavenV2Runtime,
    onRequestPip: (() -> Unit)? = null,
): AndroidMedia3PlayerPort {
    val playerPort = remember(runtime, onRequestPip) { runtime.createPlayerPort(onRequestPip) }
    DisposableEffect(playerPort) {
        onDispose { playerPort.close() }
    }
    return playerPort
}
