package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenDarkTheme
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenEasedGradient
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenHeightClass
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenFrostedBackdropLayer
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize
import com.raven.app.core.designsystem.theme.resolveRavenHeightClass
import kotlinx.coroutines.launch

/**
 * Presentation container mode for [RavenBottomSheet].
 */
enum class RavenSheetPresentation {
    Bottom,
    Center,
    Auto,
}

/**
 * Height detent strategy for [RavenBottomSheet].
 */
sealed interface RavenSheetDetent {
    data object Auto : RavenSheetDetent
    data object Medium : RavenSheetDetent
    data object Large : RavenSheetDetent
    data class Fixed(val height: Dp) : RavenSheetDetent
}

/** Modal sheet with adaptive detents, optional centered presentation, and system bar/IME insets. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RavenBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState? = null,
    presentation: RavenSheetPresentation = RavenSheetPresentation.Bottom,
    detent: RavenSheetDetent = RavenSheetDetent.Auto,
    title: String? = null,
    subtitle: String? = null,
    leadingAction: (@Composable () -> Unit)? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    style: RavenBottomSheetStyle = RavenBottomSheetStyle(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val windowSize = rememberRavenWindowSize()
    val widthDp = windowSize.widthDp
    val heightDp = windowSize.heightDp
    val sheetContent: @Composable (Modifier, Boolean) -> Unit = { surfaceModifier, systemBarPadding ->
        RavenSheetSurface(
            modifier = surfaceModifier,
            title = title,
            subtitle = subtitle,
            leadingAction = leadingAction,
            trailingAction = trailingAction,
            contentPadding = contentPadding,
            applySystemBarPadding = systemBarPadding,
            content = content,
        )
    }
    if (presentation != RavenSheetPresentation.Bottom && RavenLayout.supportsCenteredSheet(widthDp, heightDp)) {
        RavenCenteredSheet(
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            viewportHeightDp = heightDp,
            detent = detent,
            dismissOnScrimClick = style.dismissOnScrimClick,
            dismissOnBackPress = style.dismissOnBackPress,
            secure = style.secure,
        ) { sheetContent(Modifier, false) }
    } else {
        val landscapePhone = widthDp > heightDp && heightDp < RavenLayout.SHEET_CENTER_MIN_VIEWPORT_HEIGHT_DP
        RavenAnchoredSheet(
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            sheetState = sheetState,
            detent = detent,
            maxWidth = if (landscapePhone) RavenLayout.SheetLandscapeMaxWidth else RavenLayout.SheetCenterMaxWidth,
            dismissOnScrimClick = style.dismissOnScrimClick,
            confirmValueChange = style.confirmValueChange,
            dismissOnBackPress = style.dismissOnBackPress,
            secure = style.secure,
            tier = style.tier,
            opaque = style.opaque,
            enableWindowBlur = style.enableWindowBlur,
            scrimAlpha = style.scrimAlpha,
        ) { sheetContent(it, true) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RavenAnchoredSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    sheetState: SheetState?,
    detent: RavenSheetDetent,
    maxWidth: Dp,
    dismissOnScrimClick: Boolean,
    confirmValueChange: (SheetValue) -> Boolean,
    dismissOnBackPress: Boolean,
    secure: Boolean,
    tier: RavenMaterialTier,
    opaque: Boolean,
    enableWindowBlur: Boolean,
    scrimAlpha: Float?,
    content: @Composable (Modifier) -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val focusRequester = remember { FocusRequester() }
    val windowBlurActive = if (enableWindowBlur) rememberCrossWindowBlurAvailable() else false
    val latestDismissOnScrimClick by rememberUpdatedState(dismissOnScrimClick)
    val latestConfirmValueChange by rememberUpdatedState(confirmValueChange)
    val supportsPartialExpand = detent != RavenSheetDetent.Large && detent != RavenSheetDetent.Auto
    val enabledSheetValues = if (supportsPartialExpand) {
        setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded)
    } else {
        setOf(SheetValue.Hidden, SheetValue.Expanded)
    }
    val resolvedSheetState = sheetState ?: rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = enabledSheetValues,
        confirmValueChange = { (latestDismissOnScrimClick || it != SheetValue.Hidden) && latestConfirmValueChange(it) },
    )
    val frosted = !LocalReduceTransparency.current && !opaque
    val scope = rememberCoroutineScope()
    val latestOnDismiss by rememberUpdatedState(onDismissRequest)
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier
            .statusBarsPadding()
            .padding(top = RavenLayout.SheetLargeTopClearance)
            .ravenPanelFocus(focusRequester, dismissOnBackPress) {
                if (resolvedSheetState.targetValue != SheetValue.Hidden) {
                    scope.launch {
                        resolvedSheetState.hide()
                        if (!resolvedSheetState.isVisible) latestOnDismiss()
                    }
                }
            }
            .testTag("raven_bottom_sheet"),
        sheetState = resolvedSheetState,
        sheetMaxWidth = maxWidth,
        shape = RavenShapes.SheetShape,
        containerColor = if (frosted) Color.Transparent else colors.surface2,
        contentColor = colors.inkPrimary,
        tonalElevation = 0.dp,
        scrimColor = colors.canvas.copy(alpha = scrimAlpha?.coerceIn(0f, 1f) ?: resolveSheetScrimAlpha(windowBlurActive)),
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = dismissOnBackPress, shouldDismissOnClickOutside = dismissOnScrimClick),
        dragHandle = null,
    ) {
        RavenSecureWindowEffect(secure = secure)
        if (enableWindowBlur) RavenWindowBlurEffect(config = RavenWindowBlurConfig.BottomSheet)
        LaunchedEffect(Unit) {
            feedback.perform(RavenFeedbackEffect.SHEET_OPEN)
            runCatching { focusRequester.requestFocus() }
        }
        RavenAnchoredSheetBody(
            detent = detent,
            resolvedSheetState = resolvedSheetState,
            supportsPartialExpand = supportsPartialExpand,
            frosted = frosted,
            windowBlurActive = windowBlurActive,
            tier = tier,
            content = content,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RavenAnchoredSheetBody(
    detent: RavenSheetDetent,
    resolvedSheetState: SheetState,
    supportsPartialExpand: Boolean,
    frosted: Boolean,
    windowBlurActive: Boolean,
    tier: RavenMaterialTier,
    content: @Composable (Modifier) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val shortMaxHeight = resolveAnchoredSheetMaxHeight(rememberRavenWindowSize().heightDp)
    val detentModifier = Modifier.anchoredSheetDetent(detent, shortMaxHeight)
    val isPartiallyExpanded = detent == RavenSheetDetent.Medium &&
        resolvedSheetState.targetValue == SheetValue.PartiallyExpanded
    val expanded = !isPartiallyExpanded
    val sheetTier = resolveSheetSurfaceTier(tier, expanded)
    val backdropModifier = sheetBackdropModifier(frosted, isPartiallyExpanded, windowBlurActive, sheetTier)
    val heightCapModifier = if (shortMaxHeight != null) Modifier.heightIn(max = shortMaxHeight) else Modifier
    val toggleDetent: (() -> Unit)? = if (supportsPartialExpand && resolvedSheetState.hasPartiallyExpandedState) {
        { scope.launch { if (resolvedSheetState.currentValue == SheetValue.Expanded) resolvedSheetState.partialExpand() else resolvedSheetState.expand() } }
    } else {
        null
    }
    Column(modifier = Modifier.fillMaxWidth().then(heightCapModifier).then(backdropModifier)) {
        RavenSheetDragHandle(onClick = toggleDetent)
        content(detentModifier)
    }
}

/** Caps anchored bottom-sheet height to `90%` of viewport height under [RavenHeightClass.SHORT]. */
internal fun resolveAnchoredSheetMaxHeight(viewportHeightDp: Int): Dp? {
    if (viewportHeightDp <= 0 || resolveRavenHeightClass(viewportHeightDp) != RavenHeightClass.SHORT) return null
    return (viewportHeightDp * RavenLayout.SHEET_CENTER_MAX_HEIGHT_FRACTION).dp.coerceAtLeast(160.dp)
}

private fun Modifier.anchoredSheetDetent(detent: RavenSheetDetent, shortMaxHeight: Dp?): Modifier =
    when (detent) {
        is RavenSheetDetent.Fixed -> height(
            if (shortMaxHeight != null) detent.height.coerceAtMost(shortMaxHeight) else detent.height,
        )
        RavenSheetDetent.Large -> if (shortMaxHeight != null) heightIn(max = shortMaxHeight) else fillMaxHeight()
        else -> if (shortMaxHeight != null) heightIn(max = shortMaxHeight) else this
    }

@Composable
private fun RavenSheetDragHandle(onClick: (() -> Unit)? = null) {
    val colors = LocalRavenColors.current
    val handleModifier = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "切换半屏与全屏" }
    } else {
        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp)
    }
    Box(handleModifier, contentAlignment = Alignment.Center) {
        Box(Modifier.width(44.dp).height(4.5.dp).clip(CircleShape).background(colors.inkQuaternary))
    }
}

internal fun resolveSheetSurfaceTier(base: RavenMaterialTier, expanded: Boolean): RavenMaterialTier =
    if (expanded) RavenMaterialTier.ULTRA_THICK else base

@Composable
private fun sheetBackdropModifier(
    frosted: Boolean,
    partiallyExpanded: Boolean,
    windowBlurActive: Boolean,
    tier: RavenMaterialTier,
): Modifier {
    val colors = LocalRavenColors.current
    val darkTheme = LocalRavenDarkTheme.current
    val inset = if (partiallyExpanded && frosted) 8.dp else 0.dp
    val base = if (inset > 0.dp) Modifier.padding(horizontal = inset) else Modifier
    if (!frosted) return base
    val surfaceBackdrop = if (darkTheme) {
        val topAlpha = if (windowBlurActive) 0.91f else 0.97f
        val midAlpha = if (windowBlurActive) 0.94f else 0.98f
        val bottomAlpha = if (windowBlurActive) 0.97f else 0.99f
        val darkSheetBrush = remember(colors.surface2, colors.surface1, colors.canvas, windowBlurActive) {
            RavenEasedGradient.vertical(
                listOf(
                    colors.surface2.copy(alpha = topAlpha),
                    colors.surface1.copy(alpha = midAlpha),
                    colors.surface1.copy(alpha = bottomAlpha),
                    colors.canvas.copy(alpha = bottomAlpha),
                    colors.canvas.copy(alpha = bottomAlpha),
                ),
            )
        }
        base.clip(RavenShapes.SheetShape).background(darkSheetBrush, RavenShapes.SheetShape)
    } else {
        base.ravenFrostedBackdropLayer(shape = RavenShapes.SheetShape, tier = tier)
    }
    return surfaceBackdrop
        .drawWithCache {
            val radius = RavenShapes.SheetRadius.toPx().coerceAtMost(size.minDimension * 0.5f)
            val strokePx = 0.75.dp.toPx()
            val rimBrush = Brush.linearGradient(
                0f to Color.White.copy(alpha = if (darkTheme) 0.34f else 0.65f),
                0.28f to Color.White.copy(alpha = if (darkTheme) 0.10f else 0.25f),
                1f to Color.Transparent,
                start = Offset.Zero,
                end = Offset(size.width * 0.6f, size.height * 0.30f),
            )
            onDrawWithContent {
                drawContent()
                drawRoundRect(
                    brush = rimBrush,
                    topLeft = Offset(strokePx * 0.5f, strokePx * 0.5f),
                    size = Size(size.width - strokePx, size.height - strokePx),
                    cornerRadius = CornerRadius(radius, radius),
                    style = Stroke(strokePx),
                )
            }
        }
}
