package com.raven.app.core.designsystem.component

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenHeightClass
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.rememberRavenHeightClass
import com.raven.app.core.designsystem.theme.rememberRavenInterpolatedTextStyle
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize
import com.raven.app.core.designsystem.theme.resolveRavenHeightClass
import com.raven.app.core.designsystem.theme.tabular
import kotlinx.coroutines.yield
import kotlin.math.abs
import kotlin.math.roundToInt

private const val LARGE_TITLE_FADE_OUT_END = 0.72f
private const val COLLAPSED_TITLE_FADE_IN_START = 0.45f
private const val COLLAPSED_TITLE_FADE_IN_SPAN = 0.50f
private const val LARGE_TITLE_SEMANTICS_HANDOFF_FRACTION = 0.5f

/**
 * Pure helper computing a `0f..1f` large-title collapse fraction from scroll state.
 *
 * - Returns `0f` at the top of item `0`.
 * - Linearly ramps across `0..[rangePx]` as item `0` scrolls off.
 * - Saturates at `1f` once scrolled past [rangePx] or past item `0`.
 */
fun computeLargeTitleCollapseFraction(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    rangePx: Float,
): Float {
    if (firstVisibleItemIndex < 0) return 0f
    if (!rangePx.isFinite() || rangePx <= 0f) {
        return if (firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 0) 1f else 0f
    }
    if (firstVisibleItemIndex > 0) return 1f
    if (firstVisibleItemScrollOffset <= 0) return 0f
    return (firstVisibleItemScrollOffset.toFloat() / rangePx).coerceIn(0f, 1f)
}

/**
 * Computes the opacity (`1f -> 0f`) of [RavenLargeTitleHeader] as [collapseFraction] advances.
 * Fades out before the collapsed top-bar title reaches full opacity to avoid mid-scroll double text.
 */
fun computeLargeTitleHeaderAlpha(collapseFraction: Float): Float {
    val clamped = if (collapseFraction.isFinite()) collapseFraction.coerceIn(0f, 1f) else 0f
    return (1f - clamped / LARGE_TITLE_FADE_OUT_END).coerceIn(0f, 1f)
}

/**
 * Computes the opacity (`0f -> 1f`) of the inline collapsed title inside [RavenTopBar] when paired
 * with [RavenLargeTitleHeader].
 */
fun computeCollapsedTopBarTitleAlpha(collapseFraction: Float): Float {
    val clamped = if (collapseFraction.isFinite()) collapseFraction.coerceIn(0f, 1f) else 0f
    return ((clamped - COLLAPSED_TITLE_FADE_IN_START) / COLLAPSED_TITLE_FADE_IN_SPAN).coerceIn(0f, 1f)
}

/**
 * Determines whether the collapsed top-bar title owns heading semantics (`true` when
 * `collapseFraction >= 0.5f`) vs. [RavenLargeTitleHeader] (`false` when `< 0.5f`).
 *
 * Sharing one exact handoff threshold guarantees zero semantic gap and zero duplicate title
 * nodes across the entire `0f..1f` scroll range.
 */
fun shouldCollapsedTopBarOwnTitleSemantics(collapseFraction: Float): Boolean {
    val clamped = if (collapseFraction.isFinite()) collapseFraction.coerceIn(0f, 1f) else 0f
    return clamped >= LARGE_TITLE_SEMANTICS_HANDOFF_FRACTION
}

/**
 * Computes the current pixel width of the right-anchored expanding search pill for [progress]
 * (`0f..1f`) between [collapsedWidthPx] (search button size) and [expandedWidthPx] (full slot).
 */
fun computeExpandingSearchWidthPx(
    progress: Float,
    collapsedWidthPx: Int,
    expandedWidthPx: Int,
): Int {
    val minWidth = collapsedWidthPx.coerceAtLeast(0)
    val maxWidth = expandedWidthPx.coerceAtLeast(minWidth)
    val clamped = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
    return (minWidth + ((maxWidth - minWidth) * clamped).roundToInt()).coerceIn(minWidth, maxWidth)
}

@Composable
private fun rememberEffectiveCollapseRangePx(collapseRangeDp: Dp): Float {
    val effective = if (rememberRavenHeightClass() == RavenHeightClass.SHORT) {
        minOf(collapseRangeDp, RAVEN_TOP_BAR_MIN_HEIGHT_SHORT)
    } else collapseRangeDp
    return with(LocalDensity.current) { effective.toPx() }
}

/** Remembers a [derivedStateOf] large-title collapse fraction (`0f..1f`) for a [LazyListState]. */
@Composable
fun rememberRavenLargeTitleCollapseFraction(
    listState: LazyListState,
    collapseRangeDp: Dp = 64.dp,
): State<Float> {
    val rangePx = rememberEffectiveCollapseRangePx(collapseRangeDp)
    return remember(listState, rangePx) {
        derivedStateOf {
            computeLargeTitleCollapseFraction(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset, rangePx)
        }
    }
}

/** Remembers a [derivedStateOf] large-title collapse fraction (`0f..1f`) for a [LazyStaggeredGridState]. */
@Composable
fun rememberRavenLargeTitleCollapseFraction(
    gridState: LazyStaggeredGridState,
    collapseRangeDp: Dp = 64.dp,
): State<Float> {
    val rangePx = rememberEffectiveCollapseRangePx(collapseRangeDp)
    return remember(gridState, rangePx) {
        derivedStateOf {
            computeLargeTitleCollapseFraction(gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset, rangePx)
        }
    }
}

/**
 * Apple HIG large-title landmark placed as the first item of a `LazyColumn` beneath a floating
 * [RavenTopBar] / [RavenCollapsingLargeTitleTopBar].
 *
 * Smoothly fades out and applies subtle start-anchored scale/lift inside `graphicsLayer` (zero
 * recomposition during scroll; spatial motion disabled when [LocalMotionReduced] is true). Clears
 * semantics once `collapseFraction >= 0.5f` so the collapsed top-bar heading is never duplicated.
 */
@Composable
fun RavenLargeTitleHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    collapseFraction: Float = 0f,
    topSpacerHeight: Dp = 56.dp,
    applyStatusBarsPadding: Boolean = true,
    collapseFractionProvider: (() -> Float)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val layoutDirection = LocalLayoutDirection.current
    val readCollapse: () -> Float = {
        val raw = collapseFractionProvider?.invoke() ?: collapseFraction
        if (raw.isFinite()) raw.coerceIn(0f, 1f) else 0f
    }
    val collapsedOwnsSemantics by remember(collapseFractionProvider, collapseFraction) {
        derivedStateOf { shouldCollapsedTopBarOwnTitleSemantics(readCollapse()) }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier)
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = topSpacerHeight + 4.dp,
                bottom = 8.dp,
            )
            .graphicsLayer {
                val clampedCollapse = readCollapse()
                alpha = computeLargeTitleHeaderAlpha(clampedCollapse)
                if (!motionReduced) {
                    val pivotX = if (layoutDirection == LayoutDirection.Rtl) 1f else 0f
                    transformOrigin = TransformOrigin(pivotX, 0.5f)
                    val scale = 1f - 0.06f * clampedCollapse
                    scaleX = scale
                    scaleY = scale
                    translationY = -clampedCollapse * 10.dp.toPx()
                }
            }
            .then(
                if (collapsedOwnsSemantics) {
                    Modifier.clearAndSetSemantics {}
                } else {
                    Modifier
                },
            ),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineLarge,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = colors.inkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailingContent != null) {
            trailingContent()
        }
    }
}

/**
 * Convenience floating top bar pre-wired for [RavenLargeTitleHeader] pairing:
 * fades its frosted backdrop, `0.5dp` hairline, optical variable-font title morph, and title
 * opacity in tandem with [collapseFraction] (`0f..1f`).
 */
@Composable
fun RavenCollapsingLargeTitleTopBar(
    title: String,
    modifier: Modifier = Modifier,
    collapseFraction: Float = 0f,
    subtitle: String? = null,
    applyStatusBarsPadding: Boolean = true,
    ambientTint: Color? = null,
    ambientGlowAlpha: Float = 0.12f,
    collapseFractionProvider: (() -> Float)? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val readCollapse: () -> Float = {
        val raw = collapseFractionProvider?.invoke() ?: collapseFraction
        if (raw.isFinite()) raw.coerceIn(0f, 1f) else 0f
    }
    val showHairline by remember(collapseFractionProvider, collapseFraction) {
        derivedStateOf { readCollapse() > 0.05f }
    }
    val exposeTitleSemantics by remember(collapseFractionProvider, collapseFraction) {
        derivedStateOf { shouldCollapsedTopBarOwnTitleSemantics(readCollapse()) }
    }
    RavenTopBar(
        modifier = modifier,
        title = title,
        subtitle = subtitle,
        collapseFraction = if (collapseFractionProvider != null) 1f else readCollapse(),
        frostedFraction = if (collapseFractionProvider != null) null else readCollapse(),
        frostedFractionProvider = if (collapseFractionProvider != null) readCollapse else null,
        showBottomHairline = showHairline,
        applyStatusBarsPadding = applyStatusBarsPadding,
        ambientTint = ambientTint,
        ambientGlowAlpha = ambientGlowAlpha,
        titleAlpha = if (collapseFractionProvider != null) 1f else computeCollapsedTopBarTitleAlpha(readCollapse()),
        titleAlphaProvider = if (collapseFractionProvider != null) {
            { computeCollapsedTopBarTitleAlpha(readCollapse()) }
        } else {
            null
        },
        exposeTitleSemantics = exposeTitleSemantics,
        navigationIcon = navigationIcon,
        actions = actions,
    )
}

/**
 * Top app bar with right-anchored, spring-expanding inline search built on [RavenTopBar] chrome
 * and [RavenSearchField] tokens.
 *
 * - At rest (`searchExpanded == false`), displays a restrained `>= 48dp` search icon button at the
 *   trailing edge (tagged with [searchButtonTestTag]).
 * - When `searchExpanded == true`, anchors the pill's trailing edge and expands its leading edge
 *   with [RavenMotion.responsiveSpringSpec] (`snap()` under [LocalMotionReduced]), fades out the
 *   resting chrome, reveals a `>= 48dp` 「取消」 action, requests focus automatically, and supports
 *   system back ([BackHandler]) and Escape key dismissal.
 * - Preserves `testTag("raven_search_field")` and `testTag("raven_search_clear")` via
 *   [RavenSearchField] and votes LTPO high refresh rate strictly during the expand/collapse spring.
 */
@Composable
fun RavenExpandableSearchTopBar(
    title: String?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    searchPlaceholder: String = "搜索...",
    frosted: Boolean = false,
    frostedFraction: Float? = null,
    showBottomHairline: Boolean = true,
    applyStatusBarsPadding: Boolean = true,
    collapseFraction: Float = 0f,
    ambientTint: Color? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    titleContent: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    searchButtonTestTag: String = "topbar_search_button",
    onSearch: ((String) -> Unit)? = null,
    titleAlpha: Float = 1f,
    ambientGlowAlpha: Float = 0.12f,
) {
    val motionReduced = LocalMotionReduced.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }
    var wasExpanded by remember { mutableStateOf(searchExpanded) }

    val targetProgress = if (searchExpanded) 1f else 0f
    val expandProgressState = animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            RavenMotion.responsiveSpringSpec()
        },
        label = "ravenExpandableSearchProgress",
    )
    val isAnimating by remember(motionReduced, targetProgress) {
        derivedStateOf { !motionReduced && abs(expandProgressState.value - targetProgress) > 0.001f }
    }
    val showRestingRow by remember(searchExpanded) {
        derivedStateOf { !searchExpanded || expandProgressState.value < 0.99f }
    }
    val showActiveRow by remember(searchExpanded) {
        derivedStateOf { searchExpanded || expandProgressState.value > 0.01f }
    }
    val readExpandProgress: () -> Float = { expandProgressState.value }

    val collapseSearch = {
        focusManager.clearFocus()
        keyboardController?.hide()
        if (searchQuery.isNotEmpty()) {
            onSearchQueryChange("")
        }
        onSearchExpandedChange(false)
    }

    BackHandler(enabled = searchExpanded) {
        collapseSearch()
    }

    LaunchedEffect(searchExpanded) {
        if (searchExpanded) {
            wasExpanded = true
            yield()
            runCatching { searchFocusRequester.requestFocus() }
            keyboardController?.show()
        } else if (wasExpanded) {
            wasExpanded = false
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    val clampedCollapse = if (collapseFraction.isFinite()) collapseFraction.coerceIn(0f, 1f) else 0f
    val clampedTitleAlpha = if (titleAlpha.isFinite()) titleAlpha.coerceIn(0f, 1f) else 1f
    val windowSize = rememberRavenWindowSize()
    val barMinHeight = resolveTopBarMinHeight(
        resolveRavenHeightClass(windowSize.heightDp),
        expanded = clampedCollapse < 0.5f && windowSize.widthDp >= RavenLayout.BREAKPOINT_LG_DP,
    )
    val resolvedTitleStyle = rememberRavenInterpolatedTextStyle(
        restStyle = MaterialTheme.typography.titleLarge,
        emphasizedStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        fraction = clampedCollapse,
        restWidth = 100f,
        emphasizedWidth = 98f,
    )
    RavenTopBarContainer(
        modifier = modifier, frosted = frosted, frostedFraction = frostedFraction,
        showBottomHairline = showBottomHairline, applyStatusBarsPadding = applyStatusBarsPadding,
        ambientTint = ambientTint, ambientGlowAlpha = ambientGlowAlpha,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier)
                .heightIn(min = barMinHeight)
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .ravenMotionFrameRate(active = isAnimating),
            contentAlignment = Alignment.Center,
        ) {
            if (showRestingRow) {
                ExpandableSearchRestingRow(
                    expandProgress = readExpandProgress,
                    searchExpanded = searchExpanded,
                    searchQuery = searchQuery,
                    onSearchExpandedChange = onSearchExpandedChange,
                    searchButtonTestTag = searchButtonTestTag,
                    navigationIcon = navigationIcon,
                    actions = actions,
                    titleSlot = {
                        ExpandableSearchTitleSlot(
                            title = title,
                            subtitle = subtitle,
                            titleContent = titleContent,
                            clampedTitleAlpha = clampedTitleAlpha,
                            resolvedTitleStyle = resolvedTitleStyle,
                        )
                    },
                )
            }

            if (showActiveRow) {
                ExpandableSearchActiveRow(
                    expandProgress = readExpandProgress,
                    searchExpanded = searchExpanded,
                    searchQuery = searchQuery,
                    onSearchQueryChange = onSearchQueryChange,
                    searchPlaceholder = searchPlaceholder,
                    onSearch = onSearch,
                    searchFocusRequester = searchFocusRequester,
                    collapseSearch = collapseSearch,
                )
            }
        }
    }
}

/** Resting chrome of [RavenExpandableSearchTopBar]: navigation icon, title slot, actions and search trigger. */
@Composable
private fun ExpandableSearchRestingRow(
    expandProgress: () -> Float,
    searchExpanded: Boolean,
    searchQuery: String,
    onSearchExpandedChange: (Boolean) -> Unit,
    searchButtonTestTag: String,
    navigationIcon: (@Composable () -> Unit)?,
    actions: @Composable RowScope.() -> Unit,
    titleSlot: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val layoutDirection = LocalLayoutDirection.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val p = expandProgress()
                alpha = (1f - p * 2.2f).coerceIn(0f, 1f)
                if (!motionReduced) {
                    val sign = if (layoutDirection == LayoutDirection.Rtl) 1f else -1f
                    translationX = sign * p * 12.dp.toPx()
                }
            }
            .then(if (searchExpanded) Modifier.clearAndSetSemantics {} else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (navigationIcon != null) {
            navigationIcon()
            Spacer(modifier = Modifier.width(4.dp))
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            titleSlot()
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            actions()
            RavenIconButton(
                onClick = { onSearchExpandedChange(true) },
                enabled = !searchExpanded,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(searchButtonTestTag),
                contentDescription = "搜索",
            ) {
                Box(contentAlignment = Alignment.Center) {
                    RavenMorphIcon(
                        glyph = RavenMorphIcons.SearchOutline,
                        tint = if (searchQuery.isNotBlank()) colors.crimson else colors.inkPrimary,
                        size = 21.dp,
                        strokeWidth = 1.9.dp,
                        springPreset = MorphSpringPreset.SNAPPY,
                        contentDescription = null,
                    )
                    if (searchQuery.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.crimson),
                        )
                    }
                }
            }
        }
    }
}

/** Title slot of [RavenExpandableSearchTopBar]: custom `titleContent` or the morphing title/subtitle column. */
@Composable
private fun ExpandableSearchTitleSlot(
    title: String?,
    subtitle: String?,
    titleContent: (@Composable () -> Unit)?,
    clampedTitleAlpha: Float,
    resolvedTitleStyle: TextStyle,
) {
    val colors = LocalRavenColors.current
    when {
        titleContent != null -> titleContent()
        !title.isNullOrBlank() -> {
            Column(
                verticalArrangement = Arrangement.spacedBy(1.dp),
                modifier = Modifier
                    .graphicsLayer { alpha = clampedTitleAlpha }
                    .then(
                        if (clampedTitleAlpha < 0.5f) {
                            Modifier.clearAndSetSemantics {}
                        } else {
                            Modifier
                        },
                    ),
            ) {
                Text(
                    text = title,
                    style = resolvedTitleStyle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Expanded chrome of [RavenExpandableSearchTopBar]: right-anchored search pill plus the 「取消」 action. */
@Composable
private fun ExpandableSearchActiveRow(
    expandProgress: () -> Float,
    searchExpanded: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    searchPlaceholder: String,
    onSearch: ((String) -> Unit)?,
    searchFocusRequester: FocusRequester,
    collapseSearch: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val layoutDirection = LocalLayoutDirection.current
    val feedback = LocalRavenFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (!searchExpanded) Modifier.clearAndSetSemantics {} else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .layout { measurable, constraints ->
                    val collapsedPx = 48.dp.roundToPx().coerceAtMost(constraints.maxWidth)
                    val widthPx = computeExpandingSearchWidthPx(
                        progress = expandProgress(),
                        collapsedWidthPx = collapsedPx,
                        expandedWidthPx = constraints.maxWidth,
                    )
                    val placeable = measurable.measure(
                        constraints.copy(minWidth = widthPx, maxWidth = widthPx),
                    )
                    layout(constraints.maxWidth, placeable.height) {
                        placeable.placeRelative(
                            x = constraints.maxWidth - widthPx,
                            y = 0,
                        )
                    }
                },
        ) {
            RavenSearchField(
                query = searchQuery,
                onQueryChange = onSearchQueryChange,
                placeholder = searchPlaceholder,
                onSearch = { submitted ->
                    keyboardController?.hide()
                    onSearch?.invoke(submitted)
                },
                focusRequester = searchFocusRequester,
                modifier = Modifier
                    .fillMaxWidth()
                    .onPreviewKeyEvent { keyEvent ->
                        if (
                            keyEvent.type == KeyEventType.KeyUp &&
                            keyEvent.key == Key.Escape &&
                            searchQuery.isEmpty()
                        ) {
                            collapseSearch()
                            true
                        } else {
                            false
                        }
                    },
            )
        }

        val cancelInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .graphicsLayer {
                    val cancelFraction = ((expandProgress() - 0.15f) / 0.85f).coerceIn(0f, 1f)
                    alpha = cancelFraction
                    if (!motionReduced) {
                        val sign = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
                        translationX = sign * (1f - cancelFraction) * 8.dp.toPx()
                    }
                }
                .clip(RavenShapes.PillShape)
                .ravenSpringPress(interactionSource = cancelInteraction)
                .clickable(
                    enabled = searchExpanded,
                    interactionSource = cancelInteraction,
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        feedback.perform(RavenFeedbackEffect.TAP)
                        collapseSearch()
                    },
                )
                .semantics { contentDescription = "取消搜索" }
                .padding(horizontal = 8.dp)
                .testTag("topbar_search_cancel"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "取消",
                style = MaterialTheme.typography.labelLarge,
                color = colors.crimson,
                maxLines = 1,
            )
        }
    }
}
