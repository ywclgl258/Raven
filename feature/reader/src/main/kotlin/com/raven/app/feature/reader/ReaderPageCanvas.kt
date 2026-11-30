package com.raven.app.feature.reader

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.media.reader.NormalizedCropRect
import com.raven.app.core.media.reader.PanOffset
import com.raven.app.core.media.reader.ReaderEdgeColorSampler
import com.raven.app.core.media.reader.ReaderGeometry
import com.raven.app.core.media.reader.toSourceBounds
import com.raven.app.core.model.ReaderFit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private const val STRIP_MIN_ASPECT_RATIO = 0.20f
private const val STRIP_MAX_ASPECT_RATIO = 3.0f
private const val DEFAULT_PAGE_ASPECT_RATIO = 0.72f

/**
 * Interactive single-page viewport supporting:
 * - Single tap -> toggle chrome & immersive system bars
 * - Double tap -> `1x / 2x` zoom toggle via [ReaderGeometry.toggleDoubleTapZoom]
 * - Pinch zoom (`1f..5f`) + strictly clamped pan via [ReaderGeometry.computePanLimit] / [ReaderGeometry.clampPan]
 * - Manual crop (`0..20%`) and [ReaderFit] (`WIDTH`, `HEIGHT`, `ORIGINAL`)
 * - Automatic zoom/pan reset when [pageKey] changes
 * - Clean gesture coexistence with parent `HorizontalPager` when `zoom == 1f`.
 */
@Composable
internal fun PagedReaderCanvas(
    pageKey: Any,
    pageNumber: Int,
    loadedPage: LoadedReaderPage?,
    errorMessage: String?,
    fit: ReaderFit,
    cropPercent: Int,
    colorFilter: ColorFilter?,
    autoTrim: NormalizedCropRect,
    onSingleTap: () -> Unit,
    onRetry: () -> Unit,
    onZoomedChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    tapZoneConfig: TapZoneConfig = TapZoneConfig(),
    isRtl: Boolean = false,
    widePageHalf: WidePageHalf = WidePageHalf.FULL,
    smartEdgeBackground: Boolean = false,
    onPreviousPage: () -> Unit = {},
    onNextPage: () -> Unit = {},
    keyboardZoomSteps: SharedFlow<Float>? = null,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val scope = rememberCoroutineScope()
    var zoom by remember(pageKey) { mutableFloatStateOf(ReaderGeometry.MIN_ZOOM) }
    var pan by remember(pageKey) { mutableStateOf(PanOffset.ZERO) }
    var doubleTapAnimJob by remember(pageKey) { mutableStateOf<Job?>(null) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    val fallbackBgArgb = colors.canvas.toArgb()
    var sampledBgColor by remember(pageKey, smartEdgeBackground) { mutableStateOf(colors.canvas) }
    LaunchedEffect(loadedPage?.bitmap, smartEdgeBackground, fallbackBgArgb) {
        val bmp = loadedPage?.bitmap
        sampledBgColor = if (!smartEdgeBackground || bmp == null || bmp.isRecycled) {
            colors.canvas
        } else {
            val argb = withContext(Dispatchers.Default) {
                ReaderEdgeColorSampler.sampleBitmap(bitmap = bmp, fallbackArgb = fallbackBgArgb)
            }
            Color(argb)
        }
    }
    val canvasBgColor by animateColorAsState(
        targetValue = sampledBgColor,
        animationSpec = if (motionReduced) snap() else tween(durationMillis = 220),
        label = "pagedCanvasEdgeBg",
    )

    val currentFit by rememberUpdatedState(fit)
    val currentCrop by rememberUpdatedState(cropPercent)
    val currentOnSingleTap by rememberUpdatedState(onSingleTap)
    val currentOnZoomedChanged by rememberUpdatedState(onZoomedChanged)
    val currentTapZoneConfig by rememberUpdatedState(tapZoneConfig)
    val currentIsRtl by rememberUpdatedState(isRtl)
    val currentOnPreviousPage by rememberUpdatedState(onPreviousPage)
    val currentOnNextPage by rememberUpdatedState(onNextPage)

    val isWideSplit = widePageHalf != WidePageHalf.FULL &&
        loadedPage != null &&
        loadedPage.pixelWidth > loadedPage.pixelHeight * WIDE_PAGE_ASPECT_RATIO
    val source = remember(loadedPage, autoTrim, isWideSplit, isRtl, widePageHalf) {
        loadedPage?.let { loaded ->
            val bounds = autoTrim.toSourceBounds(loaded.pixelWidth, loaded.pixelHeight)
            if (!isWideSplit) {
                bounds
            } else {
                val halfWidth = (loaded.pixelWidth / 2).coerceAtLeast(1)
                val isFirstHalf = widePageHalf == WidePageHalf.FIRST_HALF
                val rightHalf = (isRtl && isFirstHalf) || (!isRtl && !isFirstHalf)
                if (rightHalf) {
                    val startX = loaded.pixelWidth - halfWidth
                    val trimmedStart = maxOf(bounds.offsetX, startX)
                    val trimmedEnd = minOf(bounds.offsetX + bounds.width, loaded.pixelWidth)
                    val trimmedWidth = trimmedEnd - trimmedStart
                    if (trimmedWidth > 0) {
                        bounds.copy(offsetX = trimmedStart, width = trimmedWidth)
                    } else {
                        bounds.copy(offsetX = startX, width = halfWidth)
                    }
                } else {
                    val trimmedStart = bounds.offsetX
                    val trimmedEnd = minOf(bounds.offsetX + bounds.width, halfWidth)
                    val trimmedWidth = trimmedEnd - trimmedStart
                    if (trimmedWidth > 0) {
                        bounds.copy(offsetX = trimmedStart, width = trimmedWidth)
                    } else {
                        bounds.copy(offsetX = 0, width = halfWidth)
                    }
                }
            }
        }
    }
    val currentSource by rememberUpdatedState(source)
    val isZoomed by remember(pageKey) { derivedStateOf { zoom > ReaderGeometry.MIN_ZOOM + 0.01f } }

    // Always notify parent when leaving a page or resetting zoom.
    LaunchedEffect(pageKey) {
        doubleTapAnimJob?.cancel()
        zoom = ReaderGeometry.MIN_ZOOM
        pan = PanOffset.ZERO
        currentOnZoomedChanged(false)
    }

    LaunchedEffect(isZoomed) {
        currentOnZoomedChanged(isZoomed)
    }

    LaunchedEffect(keyboardZoomSteps) {
        keyboardZoomSteps?.collect { step ->
            val currentBounds = currentSource ?: return@collect
            if (viewportSize.width <= 0 || viewportSize.height <= 0) return@collect
            doubleTapAnimJob?.cancel()
            zoom = ReaderGeometry.clampZoom(zoom + step)
            val limit = ReaderGeometry.computePanLimit(
                bitmapWidth = currentBounds.width,
                bitmapHeight = currentBounds.height,
                containerWidth = viewportSize.width,
                containerHeight = viewportSize.height,
                fit = currentFit,
                cropPercent = currentCrop,
                zoom = zoom,
            )
            pan = ReaderGeometry.clampPan(pan, limit)
        }
    }

    // Re-clamp pan if fit, crop, or viewport dimensions change while zoomed.
    LaunchedEffect(fit, cropPercent, viewportSize, source) {
        if (source != null && viewportSize.width > 0 && viewportSize.height > 0) {
            doubleTapAnimJob?.cancel()
            val limit = ReaderGeometry.computePanLimit(
                bitmapWidth = source.width,
                bitmapHeight = source.height,
                containerWidth = viewportSize.width,
                containerHeight = viewportSize.height,
                fit = fit,
                cropPercent = cropPercent,
                zoom = zoom,
            )
            pan = ReaderGeometry.clampPan(pan, limit)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(canvasBgColor)
            .clipToBounds()
            .onSizeChanged { viewportSize = it }
            .pointerInput(pageKey) {
                detectTapGestures(
                    onTap = { tapOffset ->
                        val vw = viewportSize.width
                        val vh = viewportSize.height
                        if (vw <= 0 || vh <= 0) {
                            currentOnSingleTap()
                            return@detectTapGestures
                        }
                        when (
                            resolveTapZoneAction(
                                xFraction = tapOffset.x / vw.toFloat(),
                                yFraction = tapOffset.y / vh.toFloat(),
                                config = currentTapZoneConfig,
                                isRtl = currentIsRtl,
                            )
                        ) {
                            TapZoneAction.PREVIOUS -> currentOnPreviousPage()
                            TapZoneAction.NEXT -> currentOnNextPage()
                            TapZoneAction.TOGGLE_CHROME -> currentOnSingleTap()
                        }
                    },
                    onDoubleTap = { tapOffset ->
                        doubleTapAnimJob?.cancel()
                        val startZoom = zoom
                        val startPan = pan
                        val nextZoom = ReaderGeometry.toggleDoubleTapZoom(startZoom)
                        val targetPan = if (nextZoom <= ReaderGeometry.MIN_ZOOM) {
                            PanOffset.ZERO
                        } else {
                            val currentBounds = currentSource
                            val vw = viewportSize.width.toFloat()
                            val vh = viewportSize.height.toFloat()
                            if (currentBounds != null && vw > 0f && vh > 0f) {
                                val scaleRatio = nextZoom / startZoom.coerceAtLeast(ReaderGeometry.MIN_ZOOM)
                                val anchorPanX = startPan.x * scaleRatio + (vw / 2f - tapOffset.x) * (scaleRatio - 1f)
                                val anchorPanY = startPan.y * scaleRatio + (vh / 2f - tapOffset.y) * (scaleRatio - 1f)
                                val limit = ReaderGeometry.computePanLimit(
                                    bitmapWidth = currentBounds.width,
                                    bitmapHeight = currentBounds.height,
                                    containerWidth = viewportSize.width,
                                    containerHeight = viewportSize.height,
                                    fit = currentFit,
                                    cropPercent = currentCrop,
                                    zoom = nextZoom,
                                )
                                ReaderGeometry.clampPan(PanOffset(anchorPanX, anchorPanY), limit)
                            } else {
                                startPan
                            }
                        }
                        if (motionReduced) {
                            zoom = nextZoom
                            pan = targetPan
                        } else {
                            doubleTapAnimJob = scope.launch {
                                val anim = Animatable(0f)
                                anim.animateTo(
                                    targetValue = 1f,
                                    animationSpec = RavenMotion.interactiveSpringSpec(),
                                ) {
                                    val t = value
                                    zoom = startZoom + (nextZoom - startZoom) * t
                                    pan = PanOffset(
                                        x = startPan.x + (targetPan.x - startPan.x) * t,
                                        y = startPan.y + (targetPan.y - startPan.y) * t,
                                    )
                                }
                            }
                        }
                    },
                )
            }
            .pointerInput(pageKey) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    doubleTapAnimJob?.cancel()
                    var gestureZooming = false
                    val touchSlop = viewConfiguration.touchSlop
                    var accumZoom = 1f
                    var accumPanX = 0f
                    var accumPanY = 0f

                    do {
                        val event = awaitPointerEvent()
                        val canceled = event.changes.any { it.isConsumed }
                        if (!canceled) {
                            val activePointers = event.changes.count { it.pressed }
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val currentBounds = currentSource
                            val currentLimit = if (currentBounds != null && viewportSize.width > 0 && viewportSize.height > 0) {
                                ReaderGeometry.computePanLimit(
                                    bitmapWidth = currentBounds.width,
                                    bitmapHeight = currentBounds.height,
                                    containerWidth = viewportSize.width,
                                    containerHeight = viewportSize.height,
                                    fit = currentFit,
                                    cropPercent = currentCrop,
                                    zoom = zoom,
                                )
                            } else {
                                com.raven.app.core.media.reader.PanLimit.ZERO
                            }

                            if (!gestureZooming) {
                                accumZoom *= zoomChange
                                accumPanX += panChange.x
                                accumPanY += panChange.y
                                val centroidSize = event.calculateCentroidSize(useCurrent = false)
                                val zoomMotion = abs(1f - accumZoom) * centroidSize
                                val panMotion = kotlin.math.hypot(accumPanX, accumPanY)
                                val canVerticalOverflowPan = currentLimit.maxY > 4f && abs(accumPanY) > abs(accumPanX) * 1.15f && panMotion > touchSlop
                                val canHorizontalOverflowPan = currentLimit.maxX > 4f && (
                                    (pan.x < currentLimit.maxX - 1f && accumPanX > 0f) ||
                                        (pan.x > -currentLimit.maxX + 1f && accumPanX < 0f)
                                    ) && abs(accumPanX) > abs(accumPanY) && panMotion > touchSlop
                                if (activePointers >= 2 && (zoomMotion > touchSlop || abs(1f - accumZoom) > 0.03f)) {
                                    gestureZooming = true
                                } else if (zoom > ReaderGeometry.MIN_ZOOM + 0.01f && panMotion > touchSlop) {
                                    gestureZooming = true
                                } else if (canVerticalOverflowPan || canHorizontalOverflowPan) {
                                    gestureZooming = true
                                }
                            }

                            if (gestureZooming) {
                                val nextZoom = ReaderGeometry.clampZoom(zoom * zoomChange)
                                val nextPan = if (currentBounds != null && viewportSize.width > 0 && viewportSize.height > 0) {
                                    val limit = ReaderGeometry.computePanLimit(
                                        bitmapWidth = currentBounds.width,
                                        bitmapHeight = currentBounds.height,
                                        containerWidth = viewportSize.width,
                                        containerHeight = viewportSize.height,
                                        fit = currentFit,
                                        cropPercent = currentCrop,
                                        zoom = nextZoom,
                                    )
                                    if (nextZoom <= ReaderGeometry.MIN_ZOOM + 0.005f && limit.maxX <= 1f && limit.maxY <= 1f) {
                                        PanOffset.ZERO
                                    } else {
                                        ReaderGeometry.clampPan(
                                            PanOffset(pan.x + panChange.x, pan.y + panChange.y),
                                            limit,
                                        )
                                    }
                                } else {
                                    PanOffset.ZERO
                                }
                                zoom = nextZoom
                                pan = nextPan
                                event.changes.forEach { change ->
                                    if (change.positionChanged()) change.consume()
                                }
                            }
                        }
                    } while (!canceled && event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            loadedPage?.bitmap != null && source != null -> {
                val bitmap = loadedPage.bitmap
                val image = remember(bitmap) { bitmap.asImageBitmap() }
                val cropFactor = 1f + ReaderGeometry.clampCropPercent(cropPercent) / 100f
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics { contentDescription = "第 $pageNumber 页" }
                        .graphicsLayer {
                            val totalScale = zoom * cropFactor
                            scaleX = totalScale
                            scaleY = totalScale
                            translationX = pan.x
                            translationY = pan.y
                        },
                ) {
                    val fitScale = ReaderGeometry.baseFitScale(
                        bitmapWidth = source.width,
                        bitmapHeight = source.height,
                        containerWidth = size.width.roundToInt(),
                        containerHeight = size.height.roundToInt(),
                        fit = fit,
                    )
                    if (fitScale > 0f) {
                        val width = (source.width * fitScale).roundToInt().coerceAtLeast(1)
                        val height = (source.height * fitScale).roundToInt().coerceAtLeast(1)
                        drawImage(
                            image = image,
                            srcOffset = IntOffset(source.offsetX, source.offsetY),
                            srcSize = IntSize(source.width, source.height),
                            dstOffset = IntOffset(
                                ((size.width - width) / 2).roundToInt(),
                                ((size.height - height) / 2).roundToInt(),
                            ),
                            dstSize = IntSize(width, height),
                            colorFilter = colorFilter,
                        )
                    }
                }
            }
            errorMessage != null -> {
                ReaderPageErrorCard(
                    pageNumber = pageNumber,
                    message = errorMessage,
                    onRetry = onRetry,
                )
            }
            else -> {
                ReaderPageLoadingIndicator(pageNumber = pageNumber)
            }
        }
    }
}

/**
 * Landscape dual-page spread sheet rendering 1 or 2 pages side-by-side inside a unified
 * zoomable/pannable surface.
 */
@Composable
internal fun SpreadSheetCanvas(
    sheetKey: Any,
    sheetPages: List<Int>,
    pagesMap: Map<Int, LoadedReaderPage>,
    errorsMap: Map<Int, String>,
    cropPercent: Int,
    colorFilter: ColorFilter?,
    autoTrimForPage: (Int) -> NormalizedCropRect,
    onSingleTap: () -> Unit,
    onRetryPage: (Int) -> Unit,
    onZoomedChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    tapZoneConfig: TapZoneConfig = TapZoneConfig(),
    smartEdgeBackground: Boolean = false,
    bookPostureSplit: BookPostureSplit? = null,
    onPreviousPage: () -> Unit = {},
    onNextPage: () -> Unit = {},
    keyboardZoomSteps: SharedFlow<Float>? = null,
) {
    if (sheetPages.size == 1) {
        val pageNum = sheetPages.first()
        PagedReaderCanvas(
            pageKey = sheetKey,
            pageNumber = pageNum,
            loadedPage = pagesMap[pageNum],
            errorMessage = errorsMap[pageNum],
            fit = ReaderFit.HEIGHT,
            cropPercent = cropPercent,
            colorFilter = colorFilter,
            autoTrim = autoTrimForPage(pageNum),
            onSingleTap = onSingleTap,
            onRetry = { onRetryPage(pageNum) },
            onZoomedChanged = onZoomedChanged,
            tapZoneConfig = tapZoneConfig,
            smartEdgeBackground = smartEdgeBackground,
            onPreviousPage = onPreviousPage,
            onNextPage = onNextPage,
            modifier = modifier,
            keyboardZoomSteps = keyboardZoomSteps,
        )
        return
    }

    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val scope = rememberCoroutineScope()
    var zoom by remember(sheetKey) { mutableFloatStateOf(ReaderGeometry.MIN_ZOOM) }
    var pan by remember(sheetKey) { mutableStateOf(PanOffset.ZERO) }
    var doubleTapAnimJob by remember(sheetKey) { mutableStateOf<Job?>(null) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    val fallbackBgArgb = colors.canvas.toArgb()
    val sampleBitmap = sheetPages.firstNotNullOfOrNull { pagesMap[it]?.bitmap }
    var sampledBgColor by remember(sheetKey, smartEdgeBackground) { mutableStateOf(colors.canvas) }
    LaunchedEffect(sampleBitmap, smartEdgeBackground, fallbackBgArgb) {
        sampledBgColor = if (!smartEdgeBackground || sampleBitmap == null || sampleBitmap.isRecycled) {
            colors.canvas
        } else {
            val argb = withContext(Dispatchers.Default) {
                ReaderEdgeColorSampler.sampleBitmap(bitmap = sampleBitmap, fallbackArgb = fallbackBgArgb)
            }
            Color(argb)
        }
    }
    val spreadBgColor by animateColorAsState(
        targetValue = sampledBgColor,
        animationSpec = if (motionReduced) snap() else tween(durationMillis = 220),
        label = "spreadCanvasEdgeBg",
    )

    val currentCrop by rememberUpdatedState(cropPercent)
    val currentOnSingleTap by rememberUpdatedState(onSingleTap)
    val currentOnZoomedChanged by rememberUpdatedState(onZoomedChanged)
    val currentTapZoneConfig by rememberUpdatedState(tapZoneConfig)
    val currentOnPreviousPage by rememberUpdatedState(onPreviousPage)
    val currentOnNextPage by rememberUpdatedState(onNextPage)
    val isZoomed by remember(sheetKey) { derivedStateOf { zoom > ReaderGeometry.MIN_ZOOM + 0.01f } }

    LaunchedEffect(sheetKey) {
        doubleTapAnimJob?.cancel()
        zoom = ReaderGeometry.MIN_ZOOM
        pan = PanOffset.ZERO
        currentOnZoomedChanged(false)
    }

    LaunchedEffect(isZoomed) {
        currentOnZoomedChanged(isZoomed)
    }

    LaunchedEffect(keyboardZoomSteps) {
        keyboardZoomSteps?.collect { step ->
            doubleTapAnimJob?.cancel()
            zoom = ReaderGeometry.clampZoom(zoom + step)
            pan = clampReaderViewportPan(pan, viewportSize, ReaderFit.HEIGHT, zoom, currentCrop)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(spreadBgColor)
            .clipToBounds()
            .onSizeChanged { viewportSize = it }
            .pointerInput(sheetKey) {
                detectTapGestures(
                    onTap = { tapOffset ->
                        val vw = viewportSize.width
                        val vh = viewportSize.height
                        if (vw <= 0 || vh <= 0) {
                            currentOnSingleTap()
                            return@detectTapGestures
                        }
                        when (
                            resolveTapZoneAction(
                                xFraction = tapOffset.x / vw.toFloat(),
                                yFraction = tapOffset.y / vh.toFloat(),
                                config = currentTapZoneConfig,
                                isRtl = false,
                            )
                        ) {
                            TapZoneAction.PREVIOUS -> currentOnPreviousPage()
                            TapZoneAction.NEXT -> currentOnNextPage()
                            TapZoneAction.TOGGLE_CHROME -> currentOnSingleTap()
                        }
                    },
                    onDoubleTap = { tapOffset ->
                        doubleTapAnimJob?.cancel()
                        val startZoom = zoom
                        val startPan = pan
                        val nextZoom = ReaderGeometry.toggleDoubleTapZoom(startZoom)
                        val targetPan = if (nextZoom <= ReaderGeometry.MIN_ZOOM) {
                            PanOffset.ZERO
                        } else {
                            val vw = viewportSize.width.toFloat()
                            val vh = viewportSize.height.toFloat()
                            if (vw > 0f && vh > 0f) {
                                val scaleRatio = nextZoom / startZoom.coerceAtLeast(ReaderGeometry.MIN_ZOOM)
                                val anchorX = startPan.x * scaleRatio + (vw / 2f - tapOffset.x) * (scaleRatio - 1f)
                                val anchorY = startPan.y * scaleRatio + (vh / 2f - tapOffset.y) * (scaleRatio - 1f)
                                val limit = ReaderGeometry.computePanLimit(
                                    bitmapWidth = viewportSize.width,
                                    bitmapHeight = viewportSize.height,
                                    containerWidth = viewportSize.width,
                                    containerHeight = viewportSize.height,
                                    fit = ReaderFit.HEIGHT,
                                    cropPercent = currentCrop,
                                    zoom = nextZoom,
                                )
                                ReaderGeometry.clampPan(PanOffset(anchorX, anchorY), limit)
                            } else {
                                startPan
                            }
                        }
                        if (motionReduced) {
                            zoom = nextZoom
                            pan = targetPan
                        } else {
                            doubleTapAnimJob = scope.launch {
                                val anim = Animatable(0f)
                                anim.animateTo(
                                    targetValue = 1f,
                                    animationSpec = RavenMotion.interactiveSpringSpec(),
                                ) {
                                    val t = value
                                    zoom = startZoom + (nextZoom - startZoom) * t
                                    pan = PanOffset(
                                        x = startPan.x + (targetPan.x - startPan.x) * t,
                                        y = startPan.y + (targetPan.y - startPan.y) * t,
                                    )
                                }
                            }
                        }
                    },
                )
            }
            .pointerInput(sheetKey) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    doubleTapAnimJob?.cancel()
                    var gestureActive = false
                    val touchSlop = viewConfiguration.touchSlop
                    var accumZoom = 1f
                    var accumPanX = 0f
                    var accumPanY = 0f

                    do {
                        val event = awaitPointerEvent()
                        val canceled = event.changes.any { it.isConsumed }
                        if (!canceled) {
                            val pointers = event.changes.count { it.pressed }
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            if (!gestureActive) {
                                accumZoom *= zoomChange
                                accumPanX += panChange.x
                                accumPanY += panChange.y
                                val centroidSize = event.calculateCentroidSize(useCurrent = false)
                                val zoomMotion = abs(1f - accumZoom) * centroidSize
                                val panMotion = kotlin.math.hypot(accumPanX, accumPanY)
                                if (pointers >= 2 && (zoomMotion > touchSlop || abs(1f - accumZoom) > 0.03f)) {
                                    gestureActive = true
                                } else if (zoom > ReaderGeometry.MIN_ZOOM + 0.01f && panMotion > touchSlop) {
                                    gestureActive = true
                                }
                            }
                            if (gestureActive) {
                                val nextZoom = ReaderGeometry.clampZoom(zoom * zoomChange)
                                val nextPan = if (nextZoom <= ReaderGeometry.MIN_ZOOM + 0.005f) {
                                    PanOffset.ZERO
                                } else if (viewportSize.width > 0 && viewportSize.height > 0) {
                                    val limit = ReaderGeometry.computePanLimit(
                                        bitmapWidth = viewportSize.width,
                                        bitmapHeight = viewportSize.height,
                                        containerWidth = viewportSize.width,
                                        containerHeight = viewportSize.height,
                                        fit = ReaderFit.HEIGHT,
                                        cropPercent = currentCrop,
                                        zoom = nextZoom,
                                    )
                                    ReaderGeometry.clampPan(PanOffset(pan.x + panChange.x, pan.y + panChange.y), limit)
                                } else {
                                    PanOffset.ZERO
                                }
                                zoom = nextZoom
                                pan = nextPan
                                event.changes.forEach { change ->
                                    if (change.positionChanged()) change.consume()
                                }
                            }
                        }
                    } while (!canceled && event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val cropFactor = 1f + ReaderGeometry.clampCropPercent(cropPercent) / 100f
        val hingeSplit = bookPostureSplit?.takeIf { sheetPages.size == 2 }
        Row(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val totalScale = zoom * cropFactor
                    scaleX = totalScale
                    scaleY = totalScale
                    translationX = pan.x
                    translationY = pan.y
                },
            horizontalArrangement = if (hingeSplit != null) {
                Arrangement.Start
            } else {
                Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally)
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            sheetPages.forEachIndexed { slotIndex, pageNum ->
                if (hingeSplit != null && slotIndex == 1) {
                    Spacer(modifier = Modifier.width(hingeSplit.hingeWidthDp))
                }
                val loaded = pagesMap[pageNum]
                val err = errorsMap[pageNum]
                val paneModifier = if (hingeSplit != null) {
                    val paneWidth = if (slotIndex == 0) hingeSplit.leftPaneWidthDp else hingeSplit.rightPaneWidthDp
                    Modifier
                        .width(paneWidth)
                        .fillMaxHeight()
                } else {
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                }
                Box(
                    modifier = paneModifier,
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        loaded?.bitmap != null -> {
                            val trim = autoTrimForPage(pageNum)
                            val source = remember(loaded, trim) {
                                trim.toSourceBounds(loaded.pixelWidth, loaded.pixelHeight)
                            }
                            ReaderPageImage(
                                page = loaded,
                                pageNumber = pageNum,
                                source = source,
                                contentScale = ContentScale.Fit,
                                colorFilter = colorFilter,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        err != null -> {
                            ReaderPageErrorCard(
                                pageNumber = pageNum,
                                message = err,
                                onRetry = { onRetryPage(pageNum) },
                            )
                        }
                        else -> {
                            ReaderPageLoadingIndicator(pageNumber = pageNum)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Vertical continuous strip page item preserving per-page aspect ratios from [ReaderViewModel]
 * so scrolling across already-measured pages never causes placeholder height jumping, with inline
 * per-page retry button on decode/network error.
 */
@Composable
internal fun StripReaderPageItem(
    pageNumber: Int,
    loadedPage: LoadedReaderPage?,
    errorMessage: String?,
    preservedAspectRatio: Float?,
    cropPercent: Int,
    colorFilter: ColorFilter?,
    autoTrim: NormalizedCropRect,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val fullRatio = loadedPage?.aspectRatio ?: preservedAspectRatio
    val resolvedRatio = RavenFormatters.clampAspectRatio(
        aspectRatio = fullRatio?.let { it * autoTrim.contentWidthFraction / autoTrim.contentHeightFraction },
        defaultRatio = DEFAULT_PAGE_ASPECT_RATIO,
        minRatio = STRIP_MIN_ASPECT_RATIO,
        maxRatio = STRIP_MAX_ASPECT_RATIO,
    )
    val cropFactor = 1f + ReaderGeometry.clampCropPercent(cropPercent) / 100f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(resolvedRatio)
            .background(colors.canvas)
            .clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        when {
            loadedPage?.bitmap != null -> {
                val source = remember(loadedPage, autoTrim) {
                    autoTrim.toSourceBounds(loadedPage.pixelWidth, loadedPage.pixelHeight)
                }
                ReaderPageImage(
                    page = loadedPage,
                    pageNumber = pageNumber,
                    source = source,
                    contentScale = ContentScale.FillWidth,
                    colorFilter = colorFilter,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = cropFactor
                            scaleY = cropFactor
                        },
                )
            }
            errorMessage != null -> {
                ReaderPageErrorCard(
                    pageNumber = pageNumber,
                    message = errorMessage,
                    onRetry = onRetry,
                )
            }
            else -> {
                ReaderPageLoadingIndicator(pageNumber = pageNumber)
            }
        }
    }
}

