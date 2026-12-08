package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenHeightClass
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize
import com.raven.app.core.designsystem.theme.ravenFrostedBackdropLayer
import com.raven.app.core.designsystem.theme.resolveRavenHeightClass
import kotlinx.coroutines.launch

/**
 * Presentation container mode for [RavenBottomSheet].
 * - [Bottom]: Anchored to the bottom edge, capped at `480dp` in phone landscape.
 * - [Center]: Centered panel on wide viewports, with a bottom-anchored fallback on compact screens.
 * - [Auto]: Selects the presentation based on the available viewport.
 */
enum class RavenSheetPresentation {
    Bottom,
    Center,
    Auto,
}

/**
 * Height detent strategy for [RavenBottomSheet].
 * - [Auto]: Sizes to content and skips partial expansion.
 * - [Medium]: Allows partial expansion with drag-to-expand support.
 * - [Large]: Fills the available height under the status bar clearance.
 * - [Fixed]: Uses an explicit height.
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
    trailingAction: (@Composable () -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    dismissOnScrimClick: Boolean = true,
    confirmValueChange: (SheetValue) -> Boolean = { true },
    dismissOnBackPress: Boolean = dismissOnScrimClick,
    secure: Boolean = false,
    tier: RavenMaterialTier = RavenMaterialTier.REGULAR,
    opaque: Boolean = false,
    /** Opt-in API 31+ cross-window backdrop blur; off by default (costly on draggable sheets). */
    enableWindowBlur: Boolean = false,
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
            dismissOnScrimClick = dismissOnScrimClick,
            dismissOnBackPress = dismissOnBackPress,
            secure = secure,
        ) { sheetContent(Modifier, false) }
    } else {
        val landscapePhone = widthDp > heightDp && heightDp < RavenLayout.SHEET_CENTER_MIN_VIEWPORT_HEIGHT_DP
        RavenAnchoredSheet(
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            sheetState = sheetState,
            detent = detent,
            maxWidth = if (landscapePhone) RavenLayout.SheetLandscapeMaxWidth else RavenLayout.SheetCenterMaxWidth,
            dismissOnScrimClick = dismissOnScrimClick,
            confirmValueChange = confirmValueChange,
            dismissOnBackPress = dismissOnBackPress,
            secure = secure,
            tier = tier, opaque = opaque,
            enableWindowBlur = enableWindowBlur,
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
    tier: RavenMaterialTier, opaque: Boolean, enableWindowBlur: Boolean,
    content: @Composable (Modifier) -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val focusRequester = remember { FocusRequester() }
    val windowBlurActive = if (enableWindowBlur) rememberCrossWindowBlurAvailable() else false
    val latestDismissOnScrimClick by rememberUpdatedState(dismissOnScrimClick)
    val latestConfirmValueChange by rememberUpdatedState(confirmValueChange)
    val enabledSheetValues = if (detent == RavenSheetDetent.Large || detent == RavenSheetDetent.Auto) {
        setOf(SheetValue.Hidden, SheetValue.Expanded)
    } else setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded)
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
        // Default sheets skip FLAG_BLUR_BEHIND (jank); the opt-in sheet pairs blur with a lighter scrim.
        scrimColor = colors.canvas.copy(alpha = resolveSheetScrimAlpha(blurActive = windowBlurActive)),
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = dismissOnBackPress,
            shouldDismissOnClickOutside = dismissOnScrimClick,
        ),
        dragHandle = null,
    ) {
        RavenSecureWindowEffect(secure = secure)
        if (enableWindowBlur) RavenWindowBlurEffect(config = RavenWindowBlurConfig.BottomSheet)
        LaunchedEffect(Unit) {
            feedback.perform(RavenFeedbackEffect.SHEET_OPEN)
            runCatching { focusRequester.requestFocus() }
        }
        val shortMaxHeight = resolveAnchoredSheetMaxHeight(rememberRavenWindowSize().heightDp)
        val detentModifier = resolveAnchoredSheetDetentModifier(detent, shortMaxHeight)
        val sheetBackdropModifier = if (frosted) {
            Modifier.ravenFrostedBackdropLayer(shape = RavenShapes.SheetShape, tier = tier)
        } else {
            Modifier
        }
        val heightCapModifier = if (shortMaxHeight != null) Modifier.heightIn(max = shortMaxHeight) else Modifier
        Column(modifier = Modifier.fillMaxWidth().then(heightCapModifier).then(sheetBackdropModifier)) {
            RavenSheetDragHandle()
            content(detentModifier)
        }
    }
}

/** Caps anchored bottom-sheet height to `90%` of viewport height under [RavenHeightClass.SHORT]. */
internal fun resolveAnchoredSheetMaxHeight(viewportHeightDp: Int): Dp? {
    if (viewportHeightDp <= 0 || resolveRavenHeightClass(viewportHeightDp) != RavenHeightClass.SHORT) return null
    return (viewportHeightDp * RavenLayout.SHEET_CENTER_MAX_HEIGHT_FRACTION).dp.coerceAtLeast(160.dp)
}

private fun resolveAnchoredSheetDetentModifier(detent: RavenSheetDetent, shortMaxHeight: Dp?): Modifier =
    when (detent) {
        is RavenSheetDetent.Fixed -> Modifier.height(
            if (shortMaxHeight != null) detent.height.coerceAtMost(shortMaxHeight) else detent.height,
        )
        RavenSheetDetent.Large -> if (shortMaxHeight != null) Modifier.heightIn(max = shortMaxHeight) else Modifier.fillMaxHeight()
        else -> if (shortMaxHeight != null) Modifier.heightIn(max = shortMaxHeight) else Modifier
    }

@Composable
private fun RavenSheetDragHandle() {
    val colors = LocalRavenColors.current
    Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.width(44.dp).height(4.5.dp).clip(CircleShape).background(colors.inkQuaternary))
    }
}
