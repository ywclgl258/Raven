package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenCompactMediaRow
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenFeatureTutorialDialog
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTutorialStep
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Subscription Settings + Subscription Activity (`SubscriptionsScreen`).
 */
@Composable
internal fun SubscriptionsScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    initialSiteId: SiteId? = null,
    workbench: SeriesFollowWorkbenchViewModel = koinViewModel(),
    viewModel: SubscriptionsViewModel = koinViewModel(
        key = "subscriptions_${initialSiteId?.value ?: "all"}",
        parameters = { parametersOf(SubscriptionsParams(initialSiteId)) },
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val follows by workbench.rows.collectAsStateWithLifecycle()
    val followMessage by workbench.message.collectAsStateWithLifecycle()
    val colors = LocalRavenColors.current

    var editorOpen by remember { mutableStateOf(false) }
    var editingGroup by remember { mutableStateOf<SubscriptionGroup?>(null) }
    var deleteTarget by remember { mutableStateOf<SubscriptionGroup?>(null) }
    var deleteSavedSearchTarget by remember { mutableStateOf<SavedSearch?>(null) }
    // The sheet closes only after the write actually succeeded; failures stay editable.
    LaunchedEffect(uiState.groupSaveToken) {
        if (uiState.groupSaveToken > 0) {
            editorOpen = false
            editingGroup = null
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("subscriptions_screen"),
    ) {
        SubscriptionsToolbar(uiState, viewModel, onAdd = { editingGroup = null; editorOpen = true })

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 10.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            subscriptionManagementItems(
                uiState = uiState,
                viewModel = viewModel,
                onAdd = { editingGroup = null; editorOpen = true },
                onEdit = { editingGroup = it; editorOpen = true },
                onDelete = { deleteTarget = it },
            )
            val filteredFollows = uiState.selectedSiteId?.let { siteId ->
                follows.filter { it.follow.siteId == siteId }
            } ?: follows
            seriesFollowWorkbench(filteredFollows, followMessage, navigator, workbench)

            val filteredSavedSearches = uiState.selectedSiteId?.let { siteId ->
                uiState.savedSearches.filter { siteId in it.siteIds }
            } ?: uiState.savedSearches
            savedSearchesManagementSection(
                savedSearches = filteredSavedSearches,
                siteLabels = uiState.siteLabels,
                navigator = navigator,
                onDelete = { deleteSavedSearchTarget = it },
            )
        }
    }

    if (editorOpen) {
        SubscriptionEditorSheet(
            initialGroup = editingGroup,
            eligibleSites = uiState.onlineTagSearchSites,
            siteLabels = uiState.siteLabels,
            isSaving = uiState.isSavingGroup,
            errorMessage = uiState.groupSaveError,
            onDismiss = {
                if (!uiState.isSavingGroup) {
                    editorOpen = false
                    editingGroup = null
                    viewModel.clearGroupEditorError()
                }
            },
            onSave = { slug, label, coverage, siteIds ->
                val group = editingGroup
                if (group == null) {
                    viewModel.createSubscriptionGroup(
                        slug = slug,
                        label = label,
                        coverage = coverage,
                        selectedSiteIds = siteIds,
                    )
                } else {
                    viewModel.updateSubscriptionGroup(
                        group = group,
                        label = label,
                        coverage = coverage,
                        selectedSiteIds = siteIds,
                    )
                }
            },
        )
    }

    deleteTarget?.let { group ->
        RavenConfirmDialog(
            onDismissRequest = { deleteTarget = null },
            title = "删除订阅「${group.label}」？",
            message = "将从 ${group.siteCount} 个站点取消订阅，并清除对应的标签更新记录。",
            confirmLabel = "删除订阅",
            destructive = true,
            onConfirm = {
                deleteTarget = null
                viewModel.deleteSubscriptionGroup(group)
            },
        )
    }

    deleteSavedSearchTarget?.let { saved ->
        RavenConfirmDialog(
            onDismissRequest = { deleteSavedSearchTarget = null },
            title = "删除保存的搜索「${saved.name}」？",
            message = "将移除该保存的搜索条件及其对应的收件箱更新记录。",
            confirmLabel = "删除",
            destructive = true,
            onConfirm = {
                deleteSavedSearchTarget = null
                viewModel.deleteSavedSearch(saved)
            },
        )
    }

    if (uiState.showSubscriptionsTutorial) {
        RavenFeatureTutorialDialog(
            featureTitle = "标签订阅指南",
            steps = listOf(
                RavenTutorialStep(
                    badge = "订阅专用于标签",
                    title = "长按任意作品标签快速订阅",
                    description = "「订阅」只针对标签更新（作品请使用「收藏」）。除了在此手动添加，在任意作品详情页长按标签也能一键订阅或取消订阅。",
                    icon = Icons.Outlined.Subscriptions,
                ),
                RavenTutorialStep(
                    badge = "多站聚合更新",
                    title = "一键检查全部订阅动态",
                    description = "同一标签可在多个站点聚合成一条订阅，点击右上角刷新按钮即可自动拉取各站最新作品并汇总到订阅收件箱。",
                    icon = Icons.Outlined.NotificationsActive,
                ),
            ),
            onComplete = viewModel::completeSubscriptionsTutorial,
            onSkipAll = viewModel::skipAllTutorials,
        )
    }
}


@Composable
private fun SubscriptionsToolbar(uiState: SubscriptionsUiState, viewModel: SubscriptionsViewModel, onAdd: () -> Unit) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${uiState.visibleSubscriptionGroups.size} 个标签订阅", modifier = Modifier.weight(1f), color = colors.inkSecondary)
        IconButton(onClick = onAdd, modifier = Modifier.testTag("subscriptions_add_button")) {
            Icon(Icons.Outlined.Add, contentDescription = "添加订阅", tint = colors.inkPrimary)
        }
        IconButton(
            onClick = { viewModel.refreshAllUpdates() },
            enabled = !uiState.refreshProgress.isRefreshing,
            modifier = Modifier.testTag("subscriptions_refresh_button"),
        ) {
            Icon(Icons.Outlined.Refresh, contentDescription = "检查更新", tint = colors.inkPrimary)
        }
    }
}

private fun LazyListScope.subscriptionManagementItems(
    uiState: SubscriptionsUiState,
    viewModel: SubscriptionsViewModel,
    onAdd: () -> Unit,
    onEdit: (SubscriptionGroup) -> Unit,
    onDelete: (SubscriptionGroup) -> Unit,
) {
    if (uiState.refreshProgress.isRefreshing) {
        item(key = "sub_refresh_progress") {
            val colors = LocalRavenColors.current
            val p = uiState.refreshProgress
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RavenShapes.ControlShape)
                    .background(colors.surface1)
                    .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "正在并发检查更新（${p.completedSources} / ${p.totalSources}）…",
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = colors.inkPrimary,
                )
                if (p.totalSources > 0) {
                    LinearProgressIndicator(
                        progress = {
                            (p.completedSources.toFloat() / p.totalSources.toFloat()).coerceIn(0f, 1f)
                        },
                        color = colors.crimson,
                        trackColor = colors.surface3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    if (!uiState.message.isNullOrBlank()) {
        item(key = "sub_msg") {
            LibraryFeedbackBanner(
                message = uiState.message.orEmpty(),
                tone = RavenStatusTone.ACCENT,
                onDismiss = viewModel::clearMessage,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }

    if (uiState.subscriptionSiteOptions.isNotEmpty()) {
        item(key = "sub_site_chips") {
            LibrarySiteFilterChips(
                options = uiState.subscriptionSiteOptions,
                selectedSiteId = uiState.selectedSiteId,
                onSelectSite = viewModel::selectSubscriptionSite,
            )
        }
    }
        if (uiState.visibleSubscriptionGroups.isEmpty()) {
            item(key = "sub_empty") {
                RavenEmptyState(
                    title = if (uiState.selectedSiteId == null) "暂无订阅设置" else "当前站点暂无订阅",
                    message = "添加标签 Slug 并选择单站点、多站点或全站点范围，即可在多个站点聚合成一条逻辑订阅。",
                    icon = Icons.Outlined.Subscriptions,
                    actionLabel = "添加订阅",
                    onActionClick = onAdd,
                )
            }
        } else {
            item(key = "sub_add_entry") {
                RavenPrimaryButton(
                    text = "添加标签订阅",
                    onClick = onAdd,
                    leadingIcon = Icons.Outlined.Add,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .testTag("subscriptions_add_entry_button"),
                )
            }
            items(
                items = uiState.visibleSubscriptionGroups,
                key = { it.key },
            ) { group ->
                val isChecking = group.subscriptions.any { sub ->
                    SubscriptionsViewModel.subscriptionSourceId(sub) in uiState.checkingSourceIds
                }
                SubscriptionGroupRow(
                    group = group,
                    siteLabels = uiState.siteLabels,
                    isChecking = isChecking,
                    onCheck = { viewModel.checkSubscriptionGroup(group) },
                    onEdit = { onEdit(group) },
                    onDelete = { onDelete(group) },
                    modifier = Modifier
                        .animateItem()
                        .padding(horizontal = 16.dp),
                )
            }
        }
}

private fun LazyListScope.savedSearchesManagementSection(
    savedSearches: List<SavedSearch>,
    siteLabels: Map<SiteId, String>,
    navigator: LibraryNavigator,
    onDelete: (SavedSearch) -> Unit,
) {
    item(key = "saved_searches_section") {
        val colors = LocalRavenColors.current
        RavenGroupedSection(
            title = "保存的搜索 (${savedSearches.size})",
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .testTag("subscriptions_saved_searches_section"),
        ) {
            if (savedSearches.isEmpty()) {
                RavenGroupedRow(
                    title = "暂无保存的搜索",
                    subtitle = "在搜索页点击「保存搜索」即可在此统一管理与追踪更新。",
                    icon = Icons.Outlined.Search,
                )
            } else {
                savedSearches.forEachIndexed { index, saved ->
                    val siteSummary = saved.siteIds.joinToString(" · ") { siteLabels[it] ?: it.value }
                    val subtitle = buildList {
                        if (saved.query.isNotBlank()) add("关键词：${saved.query}")
                        if (siteSummary.isNotBlank()) add(siteSummary)
                    }.joinToString(" · ")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) {
                                navigator.openSearch(
                                    initialQuery = saved.query.takeIf(String::isNotBlank),
                                    crossSite = saved.siteIds.size > 1,
                                    sourceSiteId = saved.siteIds.firstOrNull(),
                                )
                            }
                            .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp)
                            .testTag("saved_search_row_${saved.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = saved.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (subtitle.isNotBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        IconButton(
                            onClick = { onDelete(saved) },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("delete_saved_search_${saved.id}"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "删除保存的搜索",
                                tint = colors.error,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    if (index < savedSearches.lastIndex) {
                        RavenGroupedDivider(insetWithIcon = true)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubscriptionGroupRow(
    group: SubscriptionGroup,
    siteLabels: Map<SiteId, String>,
    isChecking: Boolean,
    onCheck: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val siteNames = group.subscriptions
        .map { siteLabels[it.siteId] ?: it.siteId.value }
        .joinToString(" · ")
    var menuExpanded by remember(group.key) { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onEdit)
            .padding(12.dp)
            .testTag("subscription_group_${group.key}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RavenShapes.ControlShape)
                .background(colors.surface2),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Tag,
                contentDescription = null,
                tint = colors.crimson,
                modifier = Modifier.size(18.dp),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = group.label,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                RavenStatusPill(text = group.coverage.label, tone = RavenStatusTone.ACCENT)
                RavenStatusPill(text = "${group.siteCount} 站点")
                RavenStatusPill(
                    text = "${group.unreadCount} 未读",
                    tone = if (group.unreadCount > 0) RavenStatusTone.ACCENT else RavenStatusTone.NEUTRAL,
                )
                if (group.scope != SearchScope.TAG) {
                    RavenStatusPill(text = group.scope.displayLabel())
                }
            }
            if (siteNames.isNotBlank()) {
                Text(
                    text = siteNames,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = onCheck,
                enabled = !isChecking,
                modifier = Modifier.size(48.dp),
            ) {
                if (isChecking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.crimson,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "检查整组更新",
                        tint = colors.inkSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = "订阅更多操作",
                        tint = colors.inkSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = colors.surface2,
                ) {
                    DropdownMenuItem(
                        text = { Text("修改订阅", color = colors.inkPrimary) },
                        leadingIcon = {
                            Icon(Icons.Outlined.Edit, contentDescription = null, tint = colors.inkSecondary)
                        },
                        onClick = {
                            menuExpanded = false
                            onEdit()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("删除订阅", color = colors.error) },
                        leadingIcon = {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = colors.error)
                        },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SubscriptionEditorSheet(
    initialGroup: SubscriptionGroup?,
    eligibleSites: List<SiteFilterOption>,
    siteLabels: Map<SiteId, String>,
    isSaving: Boolean = false,
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onSave: (
        slug: String,
        label: String,
        coverage: SubscriptionCoverage,
        siteIds: Set<SiteId>,
    ) -> Unit,
) {
    val colors = LocalRavenColors.current
    val selectableSites = remember(eligibleSites, initialGroup, siteLabels) {
        val extraSiteIds = initialGroup?.subscriptions.orEmpty()
            .map { it.siteId }
            .filter { siteId -> eligibleSites.none { it.siteId == siteId } }
        eligibleSites + extraSiteIds.distinct().map { siteId ->
            SiteFilterOption(
                siteId = siteId,
                label = siteLabels[siteId] ?: siteId.value,
            )
        }
    }

    var slug by rememberSaveable(initialGroup?.key) { mutableStateOf(initialGroup?.slug.orEmpty()) }
    var label by rememberSaveable(initialGroup?.key) { mutableStateOf(initialGroup?.label.orEmpty()) }
    var coverage by remember(initialGroup?.key) {
        mutableStateOf(initialGroup?.coverage ?: SubscriptionCoverage.SINGLE)
    }
    var selectedSiteIds by remember(initialGroup?.key) {
        mutableStateOf(initialGroup?.siteIds.orEmpty())
    }

    val canSave = slug.trim().isNotEmpty() && when (coverage) {
        SubscriptionCoverage.ALL -> eligibleSites.isNotEmpty()
        SubscriptionCoverage.SINGLE -> selectedSiteIds.size == 1
        SubscriptionCoverage.MULTI -> selectedSiteIds.size >= 2
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = if (initialGroup == null) "添加标签订阅" else "编辑标签订阅",
        subtitle = "同一 Slug 与标签范围在多个站点聚合为一条逻辑订阅",
        modifier = Modifier.testTag("subscription_editor_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = slug,
                onValueChange = { if (initialGroup == null) slug = it },
                label = { Text("标签 Slug") },
                placeholder = { Text("例如 cyberpunk") },
                singleLine = true,
                enabled = initialGroup == null,
                readOnly = initialGroup != null,
                supportingText = if (initialGroup != null) {
                    { Text("Slug 创建后不可修改") }
                } else {
                    null
                },
                shape = RavenShapes.ControlShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.inkPrimary,
                    unfocusedTextColor = colors.inkPrimary,
                    disabledTextColor = colors.inkTertiary,
                    focusedContainerColor = colors.surface1,
                    unfocusedContainerColor = colors.surface1,
                    cursorColor = colors.crimson,
                    focusedBorderColor = colors.crimson,
                    unfocusedBorderColor = colors.outlineSubtle,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("subscription_slug_field"),
            )

            OutlinedTextField(
                value = label,
                onValueChange = { label = it.take(80) },
                label = { Text("显示名称") },
                placeholder = { Text("留空则使用 Slug") },
                singleLine = true,
                shape = RavenShapes.ControlShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.inkPrimary,
                    unfocusedTextColor = colors.inkPrimary,
                    focusedContainerColor = colors.surface1,
                    unfocusedContainerColor = colors.surface1,
                    cursorColor = colors.crimson,
                    focusedBorderColor = colors.crimson,
                    unfocusedBorderColor = colors.outlineSubtle,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("subscription_label_field"),
            )

            Text(
                text = "订阅范围",
                style = MaterialTheme.typography.labelLarge,
                color = colors.inkPrimary,
            )
            RavenFilterChipRow(
                items = SubscriptionCoverage.entries,
                selectedItem = coverage,
                labelProvider = { it.label },
                onItemSelected = { next ->
                    coverage = next
                    if (next == SubscriptionCoverage.SINGLE && selectedSiteIds.size > 1) {
                        selectedSiteIds = selectedSiteIds.take(1).toSet()
                    }
                },
                keyProvider = { it.name },
                contentPadding = PaddingValues(0.dp),
            )

            when (coverage) {
                SubscriptionCoverage.ALL -> {
                    Text(
                        text = "将订阅所有支持在线标签搜索的站点（共 ${eligibleSites.size} 个）。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkSecondary,
                    )
                }

                SubscriptionCoverage.SINGLE,
                SubscriptionCoverage.MULTI,
                -> {
                    Text(
                        text = if (coverage == SubscriptionCoverage.SINGLE) {
                            "选择一个站点"
                        } else {
                            "选择至少两个站点"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.inkPrimary,
                    )
                    if (selectableSites.isEmpty()) {
                        Text(
                            text = "暂无可选站点",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.inkSecondary,
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 240.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(
                                items = selectableSites,
                                key = { it.siteId.value },
                            ) { site ->
                                val selected = site.siteId in selectedSiteIds
                                val role = if (coverage == SubscriptionCoverage.SINGLE) {
                                    Role.RadioButton
                                } else {
                                    Role.Checkbox
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RavenShapes.ControlShape)
                                        .background(
                                            if (selected) colors.crimson.copy(alpha = 0.12f) else colors.surface1,
                                        )
                                        .border(
                                            width = 0.5.dp,
                                            color = if (selected) colors.crimson.copy(alpha = 0.45f) else colors.hairline,
                                            shape = RavenShapes.ControlShape,
                                        )
                                        .clickable(role = role) {
                                            selectedSiteIds = when (coverage) {
                                                SubscriptionCoverage.SINGLE -> setOf(site.siteId)
                                                SubscriptionCoverage.MULTI -> if (selected) {
                                                    selectedSiteIds - site.siteId
                                                } else {
                                                    selectedSiteIds + site.siteId
                                                }
                                                SubscriptionCoverage.ALL -> selectedSiteIds
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                        .testTag("subscription_site_${site.siteId.value}"),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = site.label,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = site.siteId.value,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.inkSecondary,
                                            maxLines = 1,
                                        )
                                    }
                                    Icon(
                                        imageVector = if (selected) {
                                            Icons.Outlined.CheckCircle
                                        } else {
                                            Icons.Outlined.RadioButtonUnchecked
                                        },
                                        contentDescription = null,
                                        tint = if (selected) colors.crimson else colors.inkTertiary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.error,
                    modifier = Modifier.fillMaxWidth().testTag("subscription_editor_error"),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RavenSecondaryButton(
                    text = "取消",
                    onClick = onDismiss,
                    enabled = !isSaving,
                    modifier = Modifier.weight(1f),
                )
                RavenPrimaryButton(
                    text = if (initialGroup == null) "添加订阅" else "保存修改",
                    onClick = {
                        onSave(
                            slug.trim(),
                            label.trim(),
                            coverage,
                            if (coverage == SubscriptionCoverage.ALL) emptySet() else selectedSiteIds,
                        )
                    },
                    enabled = canSave && !isSaving,
                    loading = isSaving,
                    leadingIcon = if (initialGroup == null) Icons.Outlined.Add else Icons.Outlined.Edit,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("subscription_save_button"),
                )
            }
        }
    }
}
