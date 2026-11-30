package com.raven.app.feature.browse

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

private fun SiteDescriptor.matchesSwitcherFilter(normalizedQuery: String): Boolean =
    shortName.contains(normalizedQuery, ignoreCase = true) ||
        displayName.contains(normalizedQuery, ignoreCase = true) ||
        defaultHost.contains(normalizedQuery, ignoreCase = true)

/**
 * Modal bottom sheet presenting all live sites from [SiteRegistry] grouped by
 * `VIDEO / COMIC / PHOTO` plus a collapsible **常用站点 (Pinned)** section with edit/pin toggle.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteSwitcherSheet(
    sites: List<SiteDescriptor>,
    activeSiteId: SiteId,
    pinnedSiteIds: List<SiteId>,
    onSelectSite: (SiteId) -> Unit,
    onTogglePinSite: (SiteId) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    siteOpenCounts: Map<SiteId, Int> = emptyMap(),
    startupDefaultSiteId: SiteId? = null,
    onSelectStartupDefaultSite: (SiteId?) -> Unit = {},
    dynamicSiteSorting: Boolean = true,
    onDynamicSiteSortingChange: (Boolean) -> Unit = {},
    onReorderPinnedSites: (List<SiteId>) -> Unit = {},
    authenticatedSiteIds: Set<SiteId> = emptySet(),
    unhealthySiteIds: Set<SiteId> = emptySet(),
    safeCoverMode: Boolean = false,
    onToggleSafeCoverMode: (() -> Unit)? = null,
) {
    var editPinsMode by rememberSaveable { mutableStateOf(false) }
    var startupSiteMode by rememberSaveable { mutableStateOf(false) }

    RavenBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier.testTag("site_switcher_sheet"),
        title = "切换站点",
        subtitle = if (startupSiteMode) {
            "点击下方任意站点设为 APP 启动时打开的第一个站点"
        } else {
            "共 ${sites.size} 个可用站点 · 长按或编辑可置顶常用站点"
        },
        trailingAction = {
            RavenTextButton(
                text = if (startupSiteMode || editPinsMode) "完成" else "编辑常用",
                onClick = {
                    if (startupSiteMode) {
                        startupSiteMode = false
                    } else {
                        editPinsMode = !editPinsMode
                    }
                },
                modifier = Modifier.testTag("site_switcher_edit_pins_button"),
                tone = if (startupSiteMode || editPinsMode) RavenTextButtonTone.Accent else RavenTextButtonTone.Primary,
                maxLines = 2,
            )
        },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) {
        SiteSwitcherDrawerContent(
            sites = sites,
            activeSiteId = activeSiteId,
            pinnedSiteIds = pinnedSiteIds,
            siteOpenCounts = siteOpenCounts,
            startupDefaultSiteId = startupDefaultSiteId,
            editPinsMode = editPinsMode,
            startupSiteMode = startupSiteMode,
            dynamicSiteSorting = dynamicSiteSorting,
            onDynamicSiteSortingChange = onDynamicSiteSortingChange,
            onReorderPinnedSites = onReorderPinnedSites,
            onToggleStartupSiteMode = {
                val next = !startupSiteMode
                startupSiteMode = next
                if (next) editPinsMode = false
            },
            onSelectStartupDefaultSite = { siteId ->
                onSelectStartupDefaultSite(siteId)
                startupSiteMode = false
            },
            onSelectSite = { siteId ->
                onSelectSite(siteId)
                onDismissRequest()
            },
            onTogglePinSite = onTogglePinSite,
            authenticatedSiteIds = authenticatedSiteIds,
            unhealthySiteIds = unhealthySiteIds,
            safeCoverMode = safeCoverMode,
            onToggleSafeCoverMode = onToggleSafeCoverMode,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState()),
        )
    }
}

private data class SiteSwitcherGroupSpec(
    val kind: MediaKind,
    val title: String,
    val icon: ImageVector,
    val sites: List<SiteDescriptor>,
)

/**
 * Reusable compact adaptive site switcher content grouped by `VIDEO / COMIC / SERIAL_COMIC / PHOTO`
 * with a collapsible **常用站点 (Pinned)** section.
 *
 * When [dynamicSiteSorting] is `true` both the pinned section and the category groups are ordered
 * descending by local visit frequency. When it is `false` the pinned section preserves the stored
 * [pinnedSiteIds] manual order, the groups preserve registry order, and pinned tiles become
 * long-press draggable.
 */
@Composable
fun SiteSwitcherDrawerContent(
    sites: List<SiteDescriptor>,
    activeSiteId: SiteId,
    pinnedSiteIds: List<SiteId>,
    onSelectSite: (SiteId) -> Unit,
    onTogglePinSite: (SiteId) -> Unit,
    modifier: Modifier = Modifier,
    editPinsMode: Boolean = false,
    siteOpenCounts: Map<SiteId, Int> = emptyMap(),
    startupDefaultSiteId: SiteId? = null,
    startupSiteMode: Boolean = false,
    dynamicSiteSorting: Boolean = true,
    onDynamicSiteSortingChange: (Boolean) -> Unit = {},
    onReorderPinnedSites: (List<SiteId>) -> Unit = {},
    onToggleStartupSiteMode: () -> Unit = {},
    onSelectStartupDefaultSite: (SiteId?) -> Unit = {},
    authenticatedSiteIds: Set<SiteId> = emptySet(),
    unhealthySiteIds: Set<SiteId> = emptySet(),
    safeCoverMode: Boolean = false,
    onToggleSafeCoverMode: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    var pinnedExpanded by rememberSaveable { mutableStateOf(true) }
    var siteFilterQuery by rememberSaveable { mutableStateOf("") }

    val pinnedSet = remember(pinnedSiteIds) { pinnedSiteIds.toSet() }
    val sitesById = remember(sites) { sites.associateBy { it.id } }
    val startupDefaultSiteName = remember(startupDefaultSiteId, sitesById) {
        startupDefaultSiteId?.let { id -> sitesById[id]?.shortName ?: id.value }
    }
    val normalizedFilter = siteFilterQuery.trim()
    val visibleSites = remember(sites, normalizedFilter) {
        if (normalizedFilter.isEmpty()) {
            sites
        } else {
            sites.filter { it.matchesSwitcherFilter(normalizedFilter) }
        }
    }
    // Usage-sorted projection of the pinned ids (stable base order when usage ranking is disabled).
    val pinnedSites = remember(pinnedSiteIds, sitesById, siteOpenCounts, normalizedFilter, dynamicSiteSorting) {
        val resolved = pinnedSiteIds.mapNotNull { sitesById[it] }
            .filter { normalizedFilter.isEmpty() || it.matchesSwitcherFilter(normalizedFilter) }
        if (!dynamicSiteSorting || siteOpenCounts.isEmpty()) {
            resolved
        } else {
            resolved.sortedByDescending { siteOpenCounts[it.id] ?: 0 }
        }
    }
    // Live drag order; only used while a reorder gesture is in flight.
    var dragOrder by remember(pinnedSiteIds) { mutableStateOf<List<SiteId>?>(null) }
    val displayedPinnedSites = remember(pinnedSites, dragOrder, sitesById) {
        val order = dragOrder
        if (order == null) pinnedSites
        else order.mapNotNull { sitesById[it] }
            .filter { normalizedFilter.isEmpty() || it.matchesSwitcherFilter(normalizedFilter) }
    }
    val orderedGroups = remember(visibleSites, siteOpenCounts, dynamicSiteSorting) {
        val baseGroups = listOf(
            SiteSwitcherGroupSpec(MediaKind.VIDEO, "视频", Icons.Outlined.Movie, visibleSites.filter { it.primaryKind == MediaKind.VIDEO }),
            SiteSwitcherGroupSpec(MediaKind.COMIC, "漫画", Icons.AutoMirrored.Outlined.MenuBook, visibleSites.filter { it.primaryKind == MediaKind.COMIC }),
            SiteSwitcherGroupSpec(MediaKind.SERIAL_COMIC, "连载漫画", Icons.Outlined.AutoStories, visibleSites.filter { it.primaryKind == MediaKind.SERIAL_COMIC }),
            SiteSwitcherGroupSpec(MediaKind.PHOTO, "写真", Icons.Outlined.PhotoLibrary, visibleSites.filter { it.primaryKind == MediaKind.PHOTO }),
            SiteSwitcherGroupSpec(MediaKind.AUDIO, "音声", Icons.Outlined.Headphones, visibleSites.filter { it.primaryKind == MediaKind.AUDIO }),
        ).mapNotNull { spec ->
            if (spec.sites.isEmpty()) null
            else {
                val sortedSites = if (!dynamicSiteSorting || siteOpenCounts.isEmpty()) spec.sites
                else spec.sites.sortedByDescending { siteOpenCounts[it.id] ?: 0 }
                spec.copy(sites = sortedSites)
            }
        }
        if (!dynamicSiteSorting || siteOpenCounts.isEmpty()) {
            baseGroups
        } else {
            baseGroups.sortedByDescending { spec ->
                spec.sites.sumOf { (siteOpenCounts[it.id] ?: 0).toLong() }
            }
        }
    }
    val showPinnedSection = if (normalizedFilter.isEmpty()) {
        displayedPinnedSites.isNotEmpty() || editPinsMode
    } else {
        displayedPinnedSites.isNotEmpty()
    }
    val reorderEnabled = !dynamicSiteSorting && normalizedFilter.isEmpty() && !startupSiteMode

    BoxWithConstraints(
        modifier = modifier.testTag("site_switcher_content"),
    ) {
        val columns = computeSiteSwitcherColumns(maxWidth.value.toInt())

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (sites.size > 12) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("site_switcher_filter"),
                ) {
                    RavenSearchField(
                        query = siteFilterQuery,
                        onQueryChange = { siteFilterQuery = it },
                        placeholder = "搜索站点名称或域名",
                        onClear = { siteFilterQuery = "" },
                    )
                }
            }

            StartupDefaultSiteActionBar(
                startupDefaultSiteName = startupDefaultSiteName,
                hasCustomStartupSite = startupDefaultSiteId != null,
                startupSiteMode = startupSiteMode,
                onToggleMode = onToggleStartupSiteMode,
                onResetDefault = { onSelectStartupDefaultSite(null) },
            )

            SiteOrderingModeRow(
                dynamicSiteSorting = dynamicSiteSorting,
                pinnedCount = pinnedSiteIds.size,
                onDynamicSiteSortingChange = onDynamicSiteSortingChange,
            )

            if (onToggleSafeCoverMode != null) {
                SafeCoverModeSwitcherRow(
                    safeCoverMode = safeCoverMode,
                    onToggleSafeCoverMode = onToggleSafeCoverMode,
                )
            }

            if (showPinnedSection) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RavenShapes.ControlShape)
                            .clickable(role = Role.Button) { pinnedExpanded = !pinnedExpanded }
                            .padding(vertical = 4.dp)
                            .testTag("site_switcher_pinned_header"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = null,
                                tint = colors.crimson,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = "常用站点",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary,
                                modifier = Modifier.semantics { heading() },
                            )
                            RavenStatusPill(
                                text = displayedPinnedSites.size.toString(),
                                tone = if (displayedPinnedSites.isNotEmpty()) RavenStatusTone.ACCENT else RavenStatusTone.NEUTRAL,
                            )
                            if (reorderEnabled && displayedPinnedSites.size > 1) {
                                Text(
                                    text = "长按拖动排序",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.inkTertiary,
                                    maxLines = 1,
                                    modifier = Modifier.testTag("site_switcher_reorder_hint"),
                                )
                            }
                        }

                        val motionReduced = LocalMotionReduced.current
                        val chevronRotation = animateFloatAsState(
                            targetValue = if (pinnedExpanded) 180f else 0f,
                            animationSpec = if (motionReduced) {
                                snap()
                            } else {
                                tween(durationMillis = 180, easing = RavenMotion.HarmonyDecelerationEasing)
                            },
                            label = "siteSwitcherPinnedChevron",
                        )
                        Icon(
                            imageVector = Icons.Rounded.ExpandMore,
                            contentDescription = if (pinnedExpanded) "收起常用站点" else "展开常用站点",
                            tint = colors.inkSecondary,
                            modifier = Modifier
                                .size(20.dp)
                                .graphicsLayer { rotationZ = chevronRotation.value },
                        )
                    }

                    val motionReduced = LocalMotionReduced.current
                    AnimatedVisibility(
                        visible = pinnedExpanded,
                        enter = if (motionReduced) {
                            EnterTransition.None
                        } else {
                            expandVertically(tween(200, easing = RavenMotion.HarmonyDecelerationEasing)) +
                                fadeIn(tween(160, easing = RavenMotion.HarmonyDecelerationEasing))
                        },
                        exit = if (motionReduced) {
                            ExitTransition.None
                        } else {
                            shrinkVertically(tween(170, easing = RavenMotion.HarmonyDecelerationEasing)) +
                                fadeOut(tween(120, easing = RavenMotion.HarmonyDecelerationEasing))
                        },
                    ) {
                        if (displayedPinnedSites.isEmpty()) {
                            Text(
                                text = "点击下方任意站点即可加入常用置顶",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkTertiary,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        } else {
                            SiteSwitcherReorderablePinnedGrid(
                                sites = displayedPinnedSites,
                                columns = columns,
                                activeSiteId = activeSiteId,
                                startupDefaultSiteId = startupDefaultSiteId,
                                pinnedSet = pinnedSet,
                                editPinsMode = editPinsMode,
                                startupSiteMode = startupSiteMode,
                                reorderEnabled = reorderEnabled && displayedPinnedSites.size > 1,
                                authenticatedSiteIds = authenticatedSiteIds,
                                unhealthySiteIds = unhealthySiteIds,
                                onSelectSite = onSelectSite,
                                onSelectStartupDefaultSite = { siteId -> onSelectStartupDefaultSite(siteId) },
                                onTogglePinSite = onTogglePinSite,
                                onReorder = { nextOrder ->
                                    val reorderedIds = nextOrder.map { it.id }
                                    val nextIds = SiteOrdering.applyVisibleReorder(
                                        storedIds = SiteOrdering.ensureAllPinned(pinnedSiteIds, reorderedIds),
                                        visibleIds = displayedPinnedSites.map { it.id },
                                        reorderedVisibleIds = reorderedIds,
                                    )
                                    if (nextIds != pinnedSiteIds) onReorderPinnedSites(nextIds)
                                },
                                onDragOrderChanged = { order -> dragOrder = order },
                            )
                        }
                    }
                }
            }

            if (normalizedFilter.isNotEmpty() && visibleSites.isEmpty()) {
                Text(
                    text = "没有匹配「$normalizedFilter」的站点",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkTertiary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 8.dp)
                        .testTag("site_switcher_no_results"),
                )
            }

            orderedGroups.forEach { group ->
                SiteSwitcherGroupSection(
                    title = group.title,
                    count = group.sites.size,
                    icon = group.icon,
                    sites = group.sites,
                    columns = columns,
                    activeSiteId = activeSiteId,
                    startupDefaultSiteId = startupDefaultSiteId,
                    pinnedSet = pinnedSet,
                    editPinsMode = editPinsMode,
                    startupSiteMode = startupSiteMode,
                    authenticatedSiteIds = authenticatedSiteIds,
                    unhealthySiteIds = unhealthySiteIds,
                    onSelectSite = onSelectSite,
                    onSelectStartupDefaultSite = { siteId -> onSelectStartupDefaultSite(siteId) },
                    onTogglePinSite = onTogglePinSite,
                )
            }
        }
    }
}


/**
 * Pinned tile grid that supports long-press drag reordering while keeping the current
 * `verticalScroll` sheet layout. Tiles live inside fixed rows of [columns]; a drag is translated
 * into a source/target slot index and committed on release. Screen-reader users get
 * "move up / move down" actions on each tile so reordering stays reachable without a drag.
 */
@Composable
private fun SiteSwitcherReorderablePinnedGrid(
    sites: List<SiteDescriptor>,
    columns: Int,
    activeSiteId: SiteId,
    startupDefaultSiteId: SiteId?,
    pinnedSet: Set<SiteId>,
    editPinsMode: Boolean,
    startupSiteMode: Boolean,
    reorderEnabled: Boolean,
    authenticatedSiteIds: Set<SiteId>,
    unhealthySiteIds: Set<SiteId>,
    onSelectSite: (SiteId) -> Unit,
    onSelectStartupDefaultSite: (SiteId) -> Unit,
    onTogglePinSite: (SiteId) -> Unit,
    onReorder: (List<SiteDescriptor>) -> Unit,
    onDragOrderChanged: (List<SiteId>?) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val gapPx = remember(density) { with(density) { 8.dp.toPx() } }
    var measuredRowHeightPx by remember(density) { mutableStateOf(with(density) { 56.dp.toPx() }) }
    val rowStridePx = (measuredRowHeightPx + gapPx).coerceAtLeast(1f)

    var draggingIndex by remember { mutableStateOf<Int?>(null) }
    var hoverTargetIndex by remember { mutableStateOf<Int?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }

    val safeColumns = columns.coerceAtLeast(1)
    val rows = remember(sites, safeColumns) { sites.chunked(safeColumns) }

    // Accessibility fallback: expose move up/down per tile without breaking pin toggles.
    fun moveBySlots(site: SiteDescriptor, delta: Int) {
        val from = sites.indexOfFirst { it.id == site.id }
        if (from < 0) return
        val to = (from + delta).coerceIn(0, sites.lastIndex)
        if (to != from) onReorder(SiteOrdering.moveGeneric(sites, from, to))
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val columnStridePx = remember(maxWidth, safeColumns, density) {
            with(density) {
                (((maxWidth - 8.dp * (safeColumns - 1)) / safeColumns).coerceAtLeast(64.dp) + 8.dp).toPx()
            }.coerceAtLeast(1f)
        }

        fun computeTargetIndex(from: Int, offset: Offset): Int {
            val safeFrom = from.coerceIn(0, sites.lastIndex)
            val targetRow = (safeFrom / safeColumns + (offset.y / rowStridePx).roundToInt())
                .coerceIn(0, rows.lastIndex)
            val targetCol = (safeFrom % safeColumns + (offset.x / columnStridePx).roundToInt())
                .coerceIn(0, safeColumns - 1)
            return (targetRow * safeColumns + targetCol).coerceIn(0, sites.lastIndex)
        }

        fun commit() {
            val from = draggingIndex
            if (from != null) {
                val safeFrom = from.coerceIn(0, sites.lastIndex)
                val target = computeTargetIndex(safeFrom, dragOffset)
                if (target != safeFrom) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onReorder(SiteOrdering.moveGeneric(sites, safeFrom, target))
                }
            }
            draggingIndex = null
            hoverTargetIndex = null
            dragOffset = Offset.Zero
            onDragOrderChanged(null)
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEachIndexed { rowIndex, rowSites ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .then(
                            if (rowIndex == 0) {
                                Modifier.onSizeChanged { size ->
                                    if (size.height > 0) measuredRowHeightPx = size.height.toFloat()
                                }
                            } else {
                                Modifier
                            },
                        ),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowSites.forEachIndexed { colIndex, site ->
                        val flatIndex = rowIndex * safeColumns + colIndex
                        val isDragging = draggingIndex == flatIndex
                        val isDropTarget = hoverTargetIndex == flatIndex && draggingIndex != null && !isDragging
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .zIndex(if (isDragging) 1f else 0f)
                                .graphicsLayer {
                                    if (isDragging) {
                                        translationX = dragOffset.x
                                        translationY = dragOffset.y
                                        scaleX = 1.04f
                                        scaleY = 1.04f
                                        shadowElevation = with(density) { 8.dp.toPx() }
                                    }
                                }
                                .then(
                                    if (reorderEnabled) {
                                        Modifier.pointerInput(sites, safeColumns, rowStridePx, columnStridePx) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = {
                                                    draggingIndex = flatIndex
                                                    hoverTargetIndex = flatIndex
                                                    dragOffset = Offset.Zero
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    onDragOrderChanged(sites.map { it.id })
                                                },
                                                onDrag = { change, dragAmount ->
                                                    change.consume()
                                                    dragOffset += dragAmount
                                                    val nextTarget = computeTargetIndex(flatIndex, dragOffset)
                                                    if (nextTarget != hoverTargetIndex) {
                                                        hoverTargetIndex = nextTarget
                                                    }
                                                },
                                                onDragEnd = { commit() },
                                                onDragCancel = {
                                                    draggingIndex = null
                                                    hoverTargetIndex = null
                                                    dragOffset = Offset.Zero
                                                    onDragOrderChanged(null)
                                                },
                                            )
                                        }
                                    } else {
                                        Modifier
                                    },
                                ),
                        ) {
                            SiteSwitcherTile(
                                site = site,
                                isSelected = site.id == activeSiteId,
                                isStartupDefault = site.id == startupDefaultSiteId,
                                isPinned = site.id in pinnedSet,
                                editPinsMode = editPinsMode,
                                startupSiteMode = startupSiteMode,
                                isAuthenticated = site.id in authenticatedSiteIds,
                                isUnhealthy = site.id in unhealthySiteIds,
                                isDropTarget = isDropTarget,
                                onClick = {
                                    when {
                                        startupSiteMode -> onSelectStartupDefaultSite(site.id)
                                        editPinsMode -> onTogglePinSite(site.id)
                                        else -> onSelectSite(site.id)
                                    }
                                },
                                onLongClick = {
                                    // Reorder mode owns long-press for drag; otherwise it toggles the pin.
                                    if (!startupSiteMode && !reorderEnabled) onTogglePinSite(site.id)
                                },
                                accessibilityReorderActions = if (reorderEnabled) {
                                    buildList {
                                        val index = sites.indexOfFirst { it.id == site.id }
                                        if (index > 0) {
                                            add(
                                                CustomAccessibilityAction("上移 ${site.shortName}") {
                                                    moveBySlots(site, -1)
                                                    true
                                                },
                                            )
                                        }
                                        if (index in 0 until sites.lastIndex) {
                                            add(
                                                CustomAccessibilityAction("下移 ${site.shortName}") {
                                                    moveBySlots(site, 1)
                                                    true
                                                },
                                            )
                                        }
                                    }
                                } else {
                                    emptyList()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    repeat(safeColumns - rowSites.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun SiteSwitcherGroupSection(
    title: String,
    count: Int,
    icon: ImageVector,
    sites: List<SiteDescriptor>,
    columns: Int,
    activeSiteId: SiteId,
    startupDefaultSiteId: SiteId?,
    pinnedSet: Set<SiteId>,
    editPinsMode: Boolean,
    startupSiteMode: Boolean,
    authenticatedSiteIds: Set<SiteId>,
    unhealthySiteIds: Set<SiteId>,
    onSelectSite: (SiteId) -> Unit,
    onSelectStartupDefaultSite: (SiteId) -> Unit,
    onTogglePinSite: (SiteId) -> Unit,
) {
    val colors = LocalRavenColors.current

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 2.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkSecondary,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = colors.inkTertiary,
            )
        }

        SiteSwitcherCompactGrid(
            sites = sites,
            columns = columns,
            activeSiteId = activeSiteId,
            startupDefaultSiteId = startupDefaultSiteId,
            pinnedSet = pinnedSet,
            editPinsMode = editPinsMode,
            startupSiteMode = startupSiteMode,
            authenticatedSiteIds = authenticatedSiteIds,
            unhealthySiteIds = unhealthySiteIds,
            onSelectSite = onSelectSite,
            onSelectStartupDefaultSite = onSelectStartupDefaultSite,
            onTogglePinSite = onTogglePinSite,
        )
    }
}

@Composable
private fun SiteSwitcherCompactGrid(
    sites: List<SiteDescriptor>,
    columns: Int,
    activeSiteId: SiteId,
    startupDefaultSiteId: SiteId?,
    pinnedSet: Set<SiteId>,
    editPinsMode: Boolean,
    startupSiteMode: Boolean,
    authenticatedSiteIds: Set<SiteId>,
    unhealthySiteIds: Set<SiteId>,
    onSelectSite: (SiteId) -> Unit,
    onSelectStartupDefaultSite: (SiteId) -> Unit,
    onTogglePinSite: (SiteId) -> Unit,
) {
    val rows = remember(sites, columns) { sites.chunked(columns.coerceAtLeast(1)) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { rowSites ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowSites.forEach { site ->
                    val isSelected = site.id == activeSiteId
                    val isStartupDefault = site.id == startupDefaultSiteId
                    val isPinned = site.id in pinnedSet
                    SiteSwitcherTile(
                        site = site,
                        isSelected = isSelected,
                        isStartupDefault = isStartupDefault,
                        isPinned = isPinned,
                        editPinsMode = editPinsMode,
                        startupSiteMode = startupSiteMode,
                        isAuthenticated = site.id in authenticatedSiteIds,
                        isUnhealthy = site.id in unhealthySiteIds,
                        onClick = {
                            when {
                                startupSiteMode -> onSelectStartupDefaultSite(site.id)
                                editPinsMode -> onTogglePinSite(site.id)
                                else -> onSelectSite(site.id)
                            }
                        },
                        onLongClick = {
                            if (!startupSiteMode) onTogglePinSite(site.id)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(columns - rowSites.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SiteSwitcherTile(
    site: SiteDescriptor,
    isSelected: Boolean,
    isStartupDefault: Boolean,
    isPinned: Boolean,
    editPinsMode: Boolean,
    startupSiteMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    isAuthenticated: Boolean = false,
    isUnhealthy: Boolean = false,
    isDropTarget: Boolean = false,
    accessibilityReorderActions: List<CustomAccessibilityAction> = emptyList(),
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val interactionSource = remember { MutableInteractionSource() }
    val accessNote = site.accessNote
    val requiresAuth = site.networkProfile.requiresAuthGate || site.hasCapability(SiteCapability.AUTH)
    val colorSpec = if (motionReduced) {
        snap<androidx.compose.ui.graphics.Color>()
    } else {
        tween(durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
    }

    val containerColor by animateColorAsState(
        targetValue = when {
            isDropTarget -> colors.surface3
            startupSiteMode && isStartupDefault -> colors.surface3
            isSelected -> colors.surface3
            else -> colors.surface1
        },
        animationSpec = colorSpec,
        label = "siteTileContainer",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            isDropTarget -> colors.crimson
            isSelected -> colors.crimson.copy(alpha = 0.72f)
            startupSiteMode && isStartupDefault -> colors.crimson.copy(alpha = 0.72f)
            isStartupDefault -> colors.rimHighlight
            editPinsMode && isPinned -> colors.rimHighlight
            else -> colors.hairline
        },
        animationSpec = colorSpec,
        label = "siteTileBorder",
    )

    Column(
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(RavenShapes.ControlShape)
            .background(containerColor)
            .border(
                width = if (isSelected || isDropTarget) 1.dp else 0.5.dp,
                color = borderColor,
                shape = RavenShapes.ControlShape,
            )
            .semantics {
                if (accessibilityReorderActions.isNotEmpty()) {
                    customActions = accessibilityReorderActions
                }
            }
            .ravenSpringPress(interactionSource = interactionSource)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("site_tile_${site.id.value}"),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(colors.crimson),
                )
            } else if (isUnhealthy) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(colors.warning),
                )
            }
            Text(
                text = site.shortName,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                ),
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (editPinsMode || isPinned) {
                RavenMorphIcon(
                    glyph = if (isPinned) RavenMorphIcons.PinFilled else RavenMorphIcons.PinOutline,
                    contentDescription = if (isPinned) "已置顶" else "置顶",
                    tint = if (isPinned) colors.crimson else colors.inkTertiary,
                    size = 14.dp,
                    springPreset = MorphSpringPreset.SNAPPY,
                )
            } else if (requiresAuth && site.networkProfile.requiresAuthGate) {
                Icon(
                    imageVector = if (isAuthenticated) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
                    contentDescription = if (isAuthenticated) "已登录" else "需要登录",
                    tint = if (isAuthenticated) colors.success else colors.warning,
                    modifier = Modifier.size(13.dp),
                )
            }
        }

        val secondaryLine = when {
            isUnhealthy -> "连接异常 · ${site.defaultHost}"
            !accessNote.isNullOrBlank() -> accessNote
            else -> site.defaultHost
        }
        if (secondaryLine.isNotBlank() || isStartupDefault) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (secondaryLine.isNotBlank()) {
                    Text(
                        text = secondaryLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            isUnhealthy -> colors.warning
                            !accessNote.isNullOrBlank() -> colors.inkSecondary
                            else -> colors.inkTertiary
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                if (isStartupDefault) {
                    RavenStatusPill(
                        text = "启动页",
                        tone = RavenStatusTone.ACCENT,
                    )
                }
            }
        }
    }
}
