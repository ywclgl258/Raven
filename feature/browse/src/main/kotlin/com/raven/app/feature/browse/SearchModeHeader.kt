package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenSiteSwitcherPill
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopBarStyle
import com.raven.app.core.designsystem.component.ravenSquashPress
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun SearchModeHeader(
    mode: SearchMode,
    onSelectMode: (SearchMode) -> Unit,
    activeSite: SiteDescriptor?,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    onOpenSites: () -> Unit,
    onOpenLink: () -> Unit,
    onNavigateBack: (() -> Unit)?,
    onEditControls: (() -> Unit)?,
    selectedCrossSiteCount: Int,
    searchableCrossSiteCount: Int,
    onOpenSources: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(Modifier.fillMaxWidth()) {
        // Top edge belongs to the bar (or the large title), so the mode pill sits below it —
        // same order as 鸦巢/我的（标题 → 分栏）and every detail screen（顶栏 → 内容）.
        RavenTopBar(
            navigationIcon = onNavigateBack?.let { { SearchBackButton(it) } },
            titleContent = {
                if (mode == SearchMode.CROSS_SITE) {
                    CrossSiteSourcesButton(selectedCrossSiteCount, searchableCrossSiteCount, onOpenSources)
                } else if (activeSite != null) {
                    RavenSiteSwitcherPill(
                        site = activeSite, onClick = onOpenSites,
                        modifier = Modifier.testTag("site_switcher_pill"),
                    )
                }
            },
            actions = {
                if (onEditControls != null) {
                    RavenIconButton(
                        icon = RavenIcons.Outlined.Search, contentDescription = "编辑搜索条件",
                        onClick = onEditControls,
                    )
                }
                if (onToggleSafeCoverMode != null) BossKeyTopBarButton(safeCoverMode, onToggleSafeCoverMode)
                RavenIconButton(
                    icon = RavenIcons.Outlined.Link, contentDescription = "从链接打开",
                    onClick = onOpenLink,
                    modifier = Modifier.testTag("search_open_link_button"), tint = colors.inkPrimary,
                )
            },
            style = RavenTopBarStyle(
                applyStatusBarsPadding = false,
                showBottomHairline = false,
            ),
        )
        SearchModeTabs(
            mode = mode,
            onSelectMode = onSelectMode,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        )
    }
}

@Composable
internal fun SearchBackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    RavenIconButton(icon = RavenIcons.AutoMirrored.ArrowBack, contentDescription = "返回", onClick = onClick, modifier = modifier)
}

@Composable
internal fun SearchAdvancedFilterButton(
    uiState: SearchUiState,
    overlays: SearchOverlays,
) {
    val feedback = LocalRavenFeedback.current
    val colors = LocalRavenColors.current
    if (uiState.mode == SearchMode.SINGLE_SITE && uiState.hasAdvancedFilterSupport) {
        val filterCount = uiState.activeAdvancedFilterCount
        val filterInteractionSource = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(if (filterCount > 0) colors.primaryCtaContainer else colors.surface2)
                .border(0.5.dp, colors.hairline, CircleShape)
                .ravenSquashPress(interactionSource = filterInteractionSource)
                .clickable(
                    interactionSource = filterInteractionSource,
                    indication = null,
                    role = Role.Button,
                ) {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    overlays.open(SearchOverlay.Advanced)
                }
                .testTag("search_advanced_filter_button"),
            contentAlignment = Alignment.Center,
        ) {
            RavenMorphIcon(
                glyph = if (filterCount > 0) RavenMorphIcons.FilterActive else RavenMorphIcons.FilterOutline,
                tint = if (filterCount > 0) colors.primaryCtaInk else colors.inkPrimary,
                size = 20.dp,
                springPreset = MorphSpringPreset.SNAPPY,
                contentDescription = "高级筛选",
            )
            if (filterCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(colors.crimson),
                )
            }
        }
    }
}

@Composable
internal fun SearchQueryField(
    queryActions: SearchQueryActions,
    uiState: SearchUiState,
    overlays: SearchOverlays,
    activeSite: SiteDescriptor?,
    controlsVisible: MutableState<Boolean>,
    compactFilters: Boolean,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RavenSearchField(
            query = uiState.query,
            onQueryChange = {
                controlsVisible.value = true
                queryActions.onQueryChange(it)
            },
            onSearch = { queryActions.onSubmitSearch() },
            onClear = {
                controlsVisible.value = true
                queryActions.onClearQuery()
            },
            placeholder = if (compactFilters) {
                stringResource(R.string.browse_search_query_hint)
            } else if (uiState.mode == SearchMode.CROSS_SITE) {
                "跨站搜索 ${uiState.selectedCrossSiteIds.size} 个站点…"
            } else {
                "在 ${activeSite?.shortName ?: "当前站点"} 中搜索作品、标签、作者…"
            },
            trailingContent = {
                if (uiState.canSaveCurrentSearch) {
                    RavenIconButton(
                        onClick = { overlays.open(SearchOverlay.SaveSearch) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("search_save_button"),
                        contentDescription = "保存当前搜索",
                    ) {
                        Icon(
                            imageVector = RavenIcons.Outlined.BookmarkBorder,
                            contentDescription = null,
                            tint = colors.inkPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            },
            modifier = Modifier.weight(1f),
        )

        if (compactFilters) {
            CompactSearchFiltersButton(uiState, onClick = { overlays.open(SearchOverlay.Filters) })
        } else {
            SearchAdvancedFilterButton(uiState, overlays)
        }
    }
}
