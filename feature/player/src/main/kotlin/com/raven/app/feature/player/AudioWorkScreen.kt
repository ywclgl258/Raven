package com.raven.app.feature.player

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.model.MediaItem

internal val WIDE_AUDIO_BREAKPOINT = 600.dp

/**
 * 音声（ASMR）作品详情 + 播放页。
 *
 * 页面在主 Activity 导航栈内：首次进入保持待播浏览态（不自动起播），用户浏览元数据与音轨列表后
 * 显式点击播放或点选音轨再起播；离开本页去看漫画/写真/设置不销毁播放会话，由底部迷你控制栏接管；
 * 只有点开视频（PlayerActivity）才会中断播放。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioWorkScreen(
    viewModel: AudioWorkViewModel,
    onBack: () -> Unit,
    onOpenSearch: (String) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onOpenQueueItem: (MediaItem, String) -> Unit,
) {
    val density = LocalDensity.current
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val queue by viewModel.queue.collectAsStateWithLifecycle(initialValue = null)
    AudioQueuePlaybackEffects(viewModel, ui, queue, onOpenQueueItem)
    val activeSheetState = remember { mutableStateOf<AudioWorkSheet?>(null) }
    var activeSheet by activeSheetState
    val snackbarHostState = remember { SnackbarHostState() }
    val compactListState = rememberLazyListState()
    val wideLeftScrollState = rememberScrollState()
    val compactScrollFraction by rememberRavenTopBarScrollFraction(listState = compactListState)
    val scrollThresholdPx = with(density) { 72.dp.toPx() }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val measuredTopBarHeightDpState = remember { mutableStateOf(0.dp) }
    var measuredTopBarHeightDp by measuredTopBarHeightDpState
    val topBarClearance = if (measuredTopBarHeightDp > 0.dp) {
        measuredTopBarHeightDp
    } else {
        statusBarTop + 60.dp
    }

    val effectiveAmbientTint = rememberAudioTint(ui)

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
        }
    }

    AudioWorkViewport(
        viewModel, onBack, onOpenSearch, onOpenMedia, onOpenQueueItem, ui, queue,
        snackbarHostState, compactListState, wideLeftScrollState, compactScrollFraction,
        scrollThresholdPx, topBarClearance, effectiveAmbientTint, density,
        activeSheetState, measuredTopBarHeightDpState,
    )

    AudioWorkSheetHost(
        activeSheet = activeSheet,
        ui = ui,
        viewModel = viewModel,
        onDismiss = { activeSheet = null },
    )
}
