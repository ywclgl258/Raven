@file:OptIn(ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeNestedScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.common.TagSuggestion
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenExpandableSearchTopBar
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.RavenRoute
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun BlockedTermsScreen(
    route: RavenRoute.BlockedTerms,
    navigator: SettingsNavigator,
    modifier: Modifier = Modifier,
    viewModel: BlockedTermsViewModel = koinViewModel(
        key = "blocked_terms_${route.siteId}",
        parameters = { parametersOf(route) },
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    BlockedTermsScreenContent(
        uiState = uiState,
        navigator = navigator,
        onSelectScope = viewModel::selectScope,
        onToggleBlockedTermsEnabled = viewModel::setBlockedTermsEnabled,
        onToggleBlockTagsGlobally = viewModel::setBlockTagsGlobally,
        onQueryChange = viewModel::updateQuery,
        onAddCurrentInput = viewModel::addCurrentInput,
        onSelectSuggestion = viewModel::addSuggestion,
        onRemoveTerm = viewModel::removeTerm,
        onClearAll = viewModel::clearAll,
        onDismissFeedback = viewModel::clearFeedback,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlockedTermsScreenContent(
    uiState: BlockedTermsUiState,
    navigator: SettingsNavigator,
    onSelectScope: (BlockedTermsScope) -> Unit,
    onToggleBlockTagsGlobally: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onAddCurrentInput: () -> Unit,
    onSelectSuggestion: (TagSuggestion) -> Unit,
    onRemoveTerm: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismissFeedback: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleBlockedTermsEnabled: (Boolean) -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val scrollFrostedFraction by rememberRavenTopBarScrollFraction(listState = listState)
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var measuredTopBarHeightDp by remember { mutableStateOf(0.dp) }
    val topBarClearance = if (measuredTopBarHeightDp > 0.dp) {
        measuredTopBarHeightDp
    } else {
        statusBarTop + 60.dp
    }
    var showClearConfirmSheet by rememberSaveable { mutableStateOf(false) }
    var filterQuery by rememberSaveable(uiState.selectedScope) { mutableStateOf("") }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(filterQuery) {
        if (filterQuery.isNotEmpty()) {
            searchExpanded = true
        }
    }

    val isGlobalScope = uiState.selectedScope == BlockedTermsScope.GLOBAL
    val siteShortName = uiState.site?.shortName ?: uiState.siteId.value
    val siteDisplayName = uiState.site?.displayName ?: uiState.siteId.value
    val scopeTargetLabel = if (isGlobalScope) "全部站点" else siteDisplayName
    val filteredTerms = remember(uiState.terms, filterQuery) {
        val needle = filterQuery.trim().lowercase()
        if (needle.isEmpty()) {
            uiState.terms
        } else {
            uiState.terms.filter { item ->
                item.term.lowercase().contains(needle) ||
                    item.localizedHint?.lowercase()?.contains(needle) == true
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .navigationBarsPadding()
            .imePadding()
            .testTag("blocked_terms_screen"),
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = topBarClearance + 14.dp,
                bottom = 14.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                .imeNestedScroll(),
        ) {
            if (!uiState.siteId.isGlobal) {
                item(key = "blocked_terms_scope_toggle") {
                    BlockedTermsScopeSegmentedControl(
                        selected = uiState.selectedScope,
                        globalCount = uiState.globalTermsCount,
                        siteLabel = siteShortName,
                        siteCount = uiState.siteTermsCount,
                        onSelect = onSelectScope,
                    )
                }
            }

            item(key = "blocked_terms_global_sync_section") {
                RavenGroupedSection(
                    footer = "“启用屏蔽词过滤”控制全局与单站屏蔽规则是否即时生效；“长按屏蔽默认作用于全局”仅决定在播放器或图集详情页长按屏蔽标签时的默认写入范围。",
                ) {
                    RavenGroupedSwitchRow(
                        title = "启用屏蔽词过滤",
                        subtitle = "关闭后可临时查看全部条目，保留规则列表不丢失",
                        icon = RavenIcons.Outlined.VisibilityOff,
                        checked = uiState.blockedTermsEnabled,
                        onCheckedChange = onToggleBlockedTermsEnabled,
                        modifier = Modifier.testTag("blocked_terms_enabled_switch"),
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedSwitchRow(
                        title = "长按屏蔽默认作用于全局",
                        subtitle = "开启后长按作品标签屏蔽会默认加入全局规则，否则仅对当前站点生效",
                        icon = RavenIcons.Outlined.Public,
                        checked = uiState.blockTagsGlobally,
                        onCheckedChange = onToggleBlockTagsGlobally,
                        modifier = Modifier.testTag("blocked_terms_global_sync_switch"),
                    )
                }
            }

            item(key = "blocked_terms_input") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RavenSearchField(
                        query = uiState.inputQuery,
                        onQueryChange = onQueryChange,
                        placeholder = "输入标签或关键词（支持中英文联想）",
                        onSearch = { onAddCurrentInput() },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("blocked_terms_input_field"),
                    )
                    SettingsPrimaryButton(
                        text = "添加",
                        icon = RavenIcons.Outlined.Add,
                        enabled = uiState.inputQuery.isNotBlank(),
                        onClick = onAddCurrentInput,
                        modifier = Modifier.testTag("blocked_terms_add_button"),
                    )
                }
            }

            val feedback = uiState.feedbackMessage
            if (!feedback.isNullOrBlank()) {
                item(key = "blocked_terms_feedback") {
                    SettingsNoticeBanner(
                        message = feedback,
                        tone = RavenStatusTone.ACCENT,
                        action = {
                            RavenTextButton(
                                text = "知道了",
                                onClick = onDismissFeedback,
                                size = RavenButtonSize.Small,
                                tone = RavenTextButtonTone.Primary,
                            )
                        },
                    )
                }
            }

            if (uiState.suggestions.isNotEmpty()) {
                item(key = "blocked_terms_suggestions") {
                    RavenGroupedSection(
                        title = "词典联想建议",
                        footer = if (isGlobalScope) {
                            "点击条目即可直接加入全局屏蔽列表，搜索与推荐将同步中英文过滤。"
                        } else {
                            "点击条目即可直接加入 $siteShortName 屏蔽列表。"
                        },
                    ) {
                        uiState.suggestions.forEachIndexed { idx, suggestion ->
                            if (idx > 0) RavenGroupedDivider(insetWithIcon = true)
                            val slugSubtitle = if (suggestion.namespace.isNotBlank()) {
                                "${suggestion.namespace}:${suggestion.slug}"
                            } else {
                                suggestion.slug
                            }
                            RavenGroupedRow(
                                title = suggestion.localizedName,
                                subtitle = slugSubtitle,
                                icon = RavenIcons.Outlined.Tag,
                                iconTint = colors.crimson,
                                trailingContent = {
                                    Icon(
                                        imageVector = RavenIcons.Outlined.Add,
                                        contentDescription = "添加屏蔽词 ${suggestion.slug}",
                                        tint = colors.inkSecondary,
                                    )
                                },
                                onClick = { onSelectSuggestion(suggestion) },
                                modifier = Modifier.testTag("blocked_terms_suggestion_${suggestion.slug}"),
                            )
                        }
                    }
                }
            }

            if (uiState.terms.isEmpty()) {
                item(key = "blocked_terms_empty") {
                    RavenEmptyState(
                        title = if (isGlobalScope) "暂无全局屏蔽词" else "暂无本站屏蔽词",
                        message = "添加标签或关键词后，$scopeTargetLabel 的首页、发现、相关推荐与搜索结果将实时隐藏匹配作品（自动支持中英文等价与服务端排除）。",
                        icon = RavenIcons.Outlined.Block,
                    )
                }
            } else if (filteredTerms.isEmpty()) {
                item(key = "blocked_terms_filter_empty") {
                    RavenEmptyState(
                        title = "未找到匹配的屏蔽词",
                        message = "没有包含「${filterQuery.trim()}」的屏蔽规则。",
                        icon = RavenIcons.Outlined.Search,
                    )
                }
            } else {
                item(key = "blocked_terms_list") {
                    val countLabel = if (filterQuery.isBlank()) {
                        "${uiState.terms.size}"
                    } else {
                        "${filteredTerms.size} / ${uiState.terms.size}"
                    }
                    RavenGroupedSection(
                        title = if (isGlobalScope) {
                            "全局屏蔽规则（$countLabel）"
                        } else {
                            "$siteShortName 屏蔽规则（$countLabel）"
                        },
                        footer = if (isGlobalScope) {
                            "全局屏蔽规则会与各站点规则自动合并，并在支持排除语法的站点搜索时注入服务端过滤。"
                        } else {
                            "单站规则仅影响 $siteDisplayName，并与全局屏蔽规则叠加生效，可随加密备份迁移。"
                        },
                    ) {
                        filteredTerms.forEachIndexed { idx, item ->
                            if (idx > 0) RavenGroupedDivider(insetWithIcon = true)
                            RavenGroupedRow(
                                title = item.term,
                                subtitle = item.localizedHint?.let { "中文含义：$it" },
                                icon = RavenIcons.Outlined.Block,
                                trailingContent = {
                                    IconButton(
                                        onClick = { onRemoveTerm(item.term) },
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("blocked_terms_remove_${item.term}"),
                                    ) {
                                        Icon(
                                            imageVector = RavenIcons.Outlined.DeleteOutline,
                                            contentDescription = "移除 ${item.term}",
                                            tint = colors.error,
                                        )
                                    }
                                },
                                modifier = Modifier.testTag("blocked_terms_item_${item.term}"),
                            )
                        }
                    }
                }
            }
        }

        RavenExpandableSearchTopBar(
            title = "屏蔽词管理",
            subtitle = if (isGlobalScope) "全局屏蔽 · 全站生效" else "$siteDisplayName · 单站规则",
            searchQuery = filterQuery,
            onSearchQueryChange = { filterQuery = it },
            searchExpanded = searchExpanded,
            onSearchExpandedChange = { searchExpanded = it },
            searchPlaceholder = "筛选已添加屏蔽词…",
            frostedFraction = if (searchExpanded) 1f else scrollFrostedFraction,
            navigationIcon = {
                IconButton(
                    onClick = navigator::navigateBack,
                    modifier = Modifier.testTag("blocked_terms_back_button"),
                ) {
                    Icon(
                        imageVector = RavenIcons.AutoMirrored.ArrowBack,
                        contentDescription = "返回",
                        tint = colors.inkPrimary,
                    )
                }
            },
            actions = {
                if (uiState.terms.isNotEmpty()) {
                    IconButton(
                        onClick = { showClearConfirmSheet = true },
                        modifier = Modifier.testTag("blocked_terms_clear_all_button"),
                    ) {
                        Icon(
                            imageVector = RavenIcons.Outlined.DeleteSweep,
                            contentDescription = "清空全部屏蔽词",
                            tint = colors.error,
                        )
                    }
                }
            },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onSizeChanged { size ->
                    if (size.height > 0) {
                        measuredTopBarHeightDp = with(density) { size.height.toDp() }
                    }
                },
        )
    }

    if (showClearConfirmSheet) {
        com.raven.app.core.designsystem.component.RavenConfirmDialog(
            onDismissRequest = { showClearConfirmSheet = false },
            title = if (isGlobalScope) "清空全部全局屏蔽词？" else "清空本站全部屏蔽词？",
            message = if (isGlobalScope) {
                "将移除全部 ${uiState.terms.size} 条全局屏蔽规则，各站点独立屏蔽词不受影响。"
            } else {
                "将移除 $siteDisplayName 的全部 ${uiState.terms.size} 条屏蔽规则，全局屏蔽词与其他站点不受影响。"
            },
            confirmLabel = "确认清空",
            destructive = true,
            onConfirm = {
                showClearConfirmSheet = false
                onClearAll()
            },
            modifier = Modifier.testTag("blocked_terms_clear_sheet"),
        )
    }
}

@Composable
private fun BlockedTermsScopeSegmentedControl(
    selected: BlockedTermsScope,
    globalCount: Int,
    siteLabel: String,
    siteCount: Int,
    onSelect: (BlockedTermsScope) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .selectableGroup()
            .clip(RavenShapes.ControlShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ScopeSegmentButton(
            label = "全局屏蔽 ($globalCount)",
            selected = selected == BlockedTermsScope.GLOBAL,
            onClick = { onSelect(BlockedTermsScope.GLOBAL) },
            modifier = Modifier
                .weight(1f)
                .testTag("blocked_terms_scope_global"),
        )
        ScopeSegmentButton(
            label = "当前站点 · $siteLabel ($siteCount)",
            selected = selected == BlockedTermsScope.CURRENT_SITE,
            onClick = { onSelect(BlockedTermsScope.CURRENT_SITE) },
            modifier = Modifier
                .weight(1f)
                .testTag("blocked_terms_scope_site"),
        )
    }
}

@Composable
private fun ScopeSegmentButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val feedback = LocalRavenFeedback.current
    val colorSpec = if (motionReduced) {
        snap<androidx.compose.ui.graphics.Color>()
    } else {
        tween(durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
    }
    val bg by animateColorAsState(
        targetValue = if (selected) colors.surface3 else colors.surface1,
        animationSpec = colorSpec,
        label = "blockedScopeBg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) colors.outlineSubtle else colors.surface1,
        animationSpec = colorSpec,
        label = "blockedScopeBorder",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) colors.inkPrimary else colors.inkSecondary,
        animationSpec = colorSpec,
        label = "blockedScopeText",
    )

    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RavenShapes.ControlShape)
            .background(bg)
            .border(0.5.dp, borderColor, RavenShapes.ControlShape)
            .ravenSpringPress()
            .clickable(role = Role.Tab) {
                if (!selected) {
                    feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                }
                onClick()
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
