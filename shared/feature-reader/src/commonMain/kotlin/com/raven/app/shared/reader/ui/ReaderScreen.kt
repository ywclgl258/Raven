package com.raven.app.shared.reader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import com.raven.app.shared.browse.image.RavenSiteCoverImage
import com.raven.app.shared.designsystem.component.RavenEmptyState
import com.raven.app.shared.designsystem.component.RavenErrorState
import com.raven.app.shared.designsystem.component.RavenIconButton
import com.raven.app.shared.designsystem.component.RavenLoadingIndicator
import com.raven.app.shared.designsystem.component.RavenOpticalSurface
import com.raven.app.shared.designsystem.component.RavenStatusPill
import com.raven.app.shared.designsystem.component.RavenStatusTone
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenGlassVariant
import com.raven.app.shared.designsystem.theme.RavenShapes
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.tabular
import com.raven.app.shared.reader.model.ReaderFit
import com.raven.app.shared.reader.model.ReaderKeyAction
import com.raven.app.shared.reader.model.ReaderMode
import com.raven.app.shared.reader.model.ReaderPageItem
import com.raven.app.shared.reader.model.ReaderPreferencesState
import com.raven.app.shared.reader.model.ReaderSpreadSlot
import com.raven.app.shared.reader.model.buildReaderColorFilter
import com.raven.app.shared.reader.state.ReaderUiState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Callbacks wired into [ReaderScreen] from the host shell or navigation graph. */
data class ReaderActions(
    val onBack: () -> Unit,
    val onRetry: () -> Unit,
    val onToggleHud: () -> Unit,
    val onKeyAction: (ReaderKeyAction) -> Boolean,
    val onNextSlot: () -> Unit,
    val onPreviousSlot: () -> Unit,
    val onVisiblePageChanged: (Int) -> Unit,
    val onZoomIn: () -> Unit,
    val onZoomOut: () -> Unit,
    val onResetZoom: () -> Unit,
    val onOpenPreferences: () -> Unit,
    val onDismissPreferences: () -> Unit,
    val onUpdatePreferences: ((ReaderPreferencesState) -> ReaderPreferencesState) -> Unit,
    val onOpenChapters: () -> Unit,
    val onDismissChapters: () -> Unit,
    val onSelectChapter: (String) -> Unit,
)

/**
 * HarmonyOS v5.0 comic/gallery reader screen supporting 4 modes (`STRIP`/`LTR`/`RTL`/`SPREAD`),
 * direction-aware keyboard shortcuts, mouse-wheel zoom/paging, and Clear glass floating HUD.
 */
@Composable
fun ReaderScreen(
    state: ReaderUiState,
    imageLoader: ImageLoader,
    actions: ReaderActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val focusRequester = remember { FocusRequester() }
    val colorFilter = remember(state.preferences.colorFilter, state.preferences.colorFilterIntensity) {
        buildReaderColorFilter(state.preferences.colorFilter, state.preferences.colorFilterIntensity)
    }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val keyAction = mapKeyToReaderAction(event.key) ?: return@onPreviewKeyEvent false
                actions.onKeyAction(keyAction)
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type != PointerEventType.Scroll) continue
                        val scrollDelta = event.changes.firstOrNull()?.scrollDelta?.y ?: continue
                        if (scrollDelta == 0f) continue
                        if (event.keyboardModifiers.isCtrlPressed) {
                            if (scrollDelta < 0f) actions.onZoomIn() else actions.onZoomOut()
                        } else if (state.preferences.mode != ReaderMode.STRIP) {
                            if (scrollDelta > 0f) actions.onNextSlot() else actions.onPreviousSlot()
                        }
                    }
                }
            },
    ) {
        ReaderBodyContent(state = state, imageLoader = imageLoader, colorFilter = colorFilter, actions = actions)
        if (state.hudVisible) {
            ReaderTopHud(
                state = state,
                actions = actions,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            ReaderBottomHud(
                state = state,
                actions = actions,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    ReaderSheetHost(state = state, actions = actions)
}

@Composable
private fun ReaderBodyContent(
    state: ReaderUiState,
    imageLoader: ImageLoader,
    colorFilter: ColorFilter?,
    actions: ReaderActions,
) {
    val error = state.errorMessage
    val work = state.work
    when {
        state.isLoading && work == null -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                RavenLoadingIndicator(label = "正在加载页面")
            }
        }
        error != null && work == null -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                RavenErrorState(title = "加载失败", message = error, onRetry = actions.onRetry)
            }
        }
        work == null || work.pages.isEmpty() -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                RavenEmptyState(
                    title = "暂无页面",
                    message = "当前章节不包含可阅读的图片",
                    icon = RavenIcons.Comic,
                    actionLabel = "返回",
                    onAction = actions.onBack,
                )
            }
        }
        state.preferences.mode == ReaderMode.STRIP -> {
            ReaderStripViewport(
                siteId = work.siteId,
                pages = work.pages,
                gapDp = state.preferences.stripPageGapDp,
                zoomScale = state.zoomScale,
                colorFilter = colorFilter,
                imageLoader = imageLoader,
                onVisiblePageChanged = actions.onVisiblePageChanged,
                onTapViewport = actions.onToggleHud,
            )
        }
        else -> {
            val slot = state.activeSlot ?: return
            ReaderPagedViewport(
                siteId = work.siteId,
                slot = slot,
                fit = state.preferences.fit,
                zoomScale = state.zoomScale,
                panX = state.panX,
                panY = state.panY,
                colorFilter = colorFilter,
                imageLoader = imageLoader,
                onTapViewport = actions.onToggleHud,
            )
        }
    }
}

@Composable
private fun ReaderStripViewport(
    siteId: String,
    pages: List<ReaderPageItem>,
    gapDp: Int,
    zoomScale: Float,
    colorFilter: ColorFilter?,
    imageLoader: ImageLoader,
    onVisiblePageChanged: (Int) -> Unit,
    onTapViewport: () -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(listState, pages) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .map { idx -> pages.getOrNull(idx)?.index ?: idx }
            .distinctUntilChanged()
            .collect(onVisiblePageChanged)
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = zoomScale
                scaleY = zoomScale
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTapViewport,
            ),
        verticalArrangement = Arrangement.spacedBy(gapDp.dp),
    ) {
        items(items = pages, key = { it.index }) { page ->
            RavenSiteCoverImage(
                request = page.toImageRequest(siteId),
                contentDescription = "第 ${page.index + 1} 页",
                imageLoader = imageLoader,
                contentScale = ContentScale.FillWidth,
                colorFilter = colorFilter,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ReaderPagedViewport(
    siteId: String,
    slot: ReaderSpreadSlot,
    fit: ReaderFit,
    zoomScale: Float,
    panX: Float,
    panY: Float,
    colorFilter: ColorFilter?,
    imageLoader: ImageLoader,
    onTapViewport: () -> Unit,
) {
    val contentScale = when (fit) {
        ReaderFit.WIDTH -> ContentScale.FillWidth
        ReaderFit.HEIGHT -> ContentScale.FillHeight
        ReaderFit.ORIGINAL -> ContentScale.Fit
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTapViewport,
            )
            .graphicsLayer {
                scaleX = zoomScale
                scaleY = zoomScale
                translationX = panX
                translationY = panY
            },
        contentAlignment = Alignment.Center,
    ) {
        when (slot) {
            is ReaderSpreadSlot.Single -> RavenSiteCoverImage(
                request = slot.page.toImageRequest(siteId),
                contentDescription = "第 ${slot.page.index + 1} 页",
                imageLoader = imageLoader,
                contentScale = contentScale,
                colorFilter = colorFilter,
                modifier = Modifier.fillMaxSize(),
            )
            is ReaderSpreadSlot.Double -> Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RavenSiteCoverImage(
                    request = slot.leading.toImageRequest(siteId),
                    contentDescription = "第 ${slot.leading.index + 1} 页",
                    imageLoader = imageLoader,
                    contentScale = ContentScale.Fit,
                    colorFilter = colorFilter,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                RavenSiteCoverImage(
                    request = slot.trailing.toImageRequest(siteId),
                    contentDescription = "第 ${slot.trailing.index + 1} 页",
                    imageLoader = imageLoader,
                    contentScale = ContentScale.Fit,
                    colorFilter = colorFilter,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun ReaderTopHud(
    state: ReaderUiState,
    actions: ReaderActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    RavenOpticalSurface(
        variant = RavenGlassVariant.Clear,
        brightBackdrop = true,
        shape = RavenShapes.ControlShape,
        cornerRadius = RavenShapes.ControlRadius,
        modifier = modifier
            .fillMaxWidth()
            .padding(RavenSpacing.Item),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = RavenSpacing.Inline, vertical = RavenSpacing.Tight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RavenIconButton(icon = RavenIcons.Back, contentDescription = "返回", onClick = actions.onBack)
            Column(modifier = Modifier.weight(1f).padding(horizontal = RavenSpacing.Inline)) {
                Text(
                    text = state.work?.title ?: "阅读器",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.inkPrimary,
                    maxLines = 1,
                )
                state.activeChapter?.let { chapter ->
                    Text(
                        text = chapter.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary,
                        maxLines = 1,
                    )
                }
            }
            RavenStatusPill(text = state.preferences.mode.label, tone = RavenStatusTone.BRAND)
            RavenIconButton(icon = RavenIcons.Menu, contentDescription = "章节目录", onClick = actions.onOpenChapters)
        }
    }
}

@Composable
private fun ReaderBottomHud(
    state: ReaderUiState,
    actions: ReaderActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val pageText = if (state.totalPages > 0) "${state.currentPageIndex + 1} / ${state.totalPages}" else "0 / 0"
    RavenOpticalSurface(
        variant = RavenGlassVariant.Clear,
        brightBackdrop = true,
        shape = RavenShapes.ControlShape,
        cornerRadius = RavenShapes.ControlRadius,
        modifier = modifier
            .fillMaxWidth()
            .padding(RavenSpacing.Item),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = RavenSpacing.Inline, vertical = RavenSpacing.Tight),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RavenIconButton(
                    icon = RavenIcons.ChevronLeft,
                    contentDescription = "上一页",
                    enabled = state.canGoPrevious,
                    onClick = actions.onPreviousSlot,
                )
                Text(
                    text = pageText,
                    style = MaterialTheme.typography.labelLarge.tabular(),
                    color = colors.inkPrimary,
                )
                RavenIconButton(
                    icon = RavenIcons.ChevronRight,
                    contentDescription = "下一页",
                    enabled = state.canGoNext,
                    onClick = actions.onNextSlot,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                RavenIconButton(icon = RavenIcons.ZoomOut, contentDescription = "缩小", onClick = actions.onZoomOut)
                RavenIconButton(icon = RavenIcons.ZoomIn, contentDescription = "放大", onClick = actions.onZoomIn)
                RavenIconButton(icon = RavenIcons.Settings, contentDescription = "阅读设置", onClick = actions.onOpenPreferences)
            }
        }
    }
}

@Composable
private fun ReaderSheetHost(
    state: ReaderUiState,
    actions: ReaderActions,
) {
    if (state.preferencesSheetOpen) {
        ReaderPreferencesSheet(
            prefs = state.preferences,
            onUpdate = actions.onUpdatePreferences,
            onDismiss = actions.onDismissPreferences,
        )
    }
    if (state.chaptersSheetOpen) {
        ReaderChaptersSheet(
            chapters = state.work?.chapters.orEmpty(),
            activeChapterId = state.work?.activeChapterId.orEmpty(),
            onSelectChapter = actions.onSelectChapter,
            onDismiss = actions.onDismissChapters,
        )
    }
}

private val KEY_ACTION_MAP: Map<Key, ReaderKeyAction> = mapOf(
    Key.DirectionLeft to ReaderKeyAction.PREV_OR_LEFT,
    Key.DirectionRight to ReaderKeyAction.NEXT_OR_RIGHT,
    Key.PageUp to ReaderKeyAction.PAGE_UP,
    Key.PageDown to ReaderKeyAction.PAGE_DOWN,
    Key.Spacebar to ReaderKeyAction.SPACE,
    Key.Plus to ReaderKeyAction.ZOOM_IN,
    Key.Equals to ReaderKeyAction.ZOOM_IN,
    Key.Minus to ReaderKeyAction.ZOOM_OUT,
    Key.Zero to ReaderKeyAction.RESET_ZOOM,
    Key.H to ReaderKeyAction.TOGGLE_HUD,
    Key.Escape to ReaderKeyAction.ESCAPE,
)

private fun mapKeyToReaderAction(key: Key): ReaderKeyAction? = KEY_ACTION_MAP[key]
