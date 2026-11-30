package com.raven.app.feature.library

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PushPin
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule

/** 片单选择/编辑与智能片单编辑 Sheet，含建议名称生成。 */

/**
 * Single-screen `RavenBottomSheet` for adding 1 or multiple works to any shelf (or creating one inline).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfPickerBottomSheet(
    shelves: List<ShelfWithSummary>,
    itemCount: Int,
    onSelectShelf: (shelfId: String) -> Unit,
    onCreateAndAdd: (name: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    var creatingNew by rememberSaveable { mutableStateOf(false) }
    var newName by rememberSaveable { mutableStateOf("") }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "加入片单",
        subtitle = "将 $itemCount 项作品保存到指定片单",
        modifier = Modifier.testTag("shelf_picker_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenGroupedSection(title = "选择片单") {
                shelves.forEachIndexed { index, summary ->
                    if (index > 0) RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = summary.shelf.name,
                        subtitle = summary.shelf.note.takeIf { it.isNotBlank() },
                        value = "${summary.itemCount} 项",
                        icon = if (summary.shelf.isPinned) Icons.Outlined.PushPin else Icons.Outlined.BookmarkBorder,
                        iconTint = if (summary.shelf.id == Shelf.WATCH_LATER_ID) colors.crimson else colors.inkPrimary,
                        showChevron = true,
                        onClick = {
                            onSelectShelf(summary.shelf.id)
                            onDismiss()
                        },
                    )
                }
            }

            if (!creatingNew) {
                RavenSecondaryButton(
                    text = "新建片单并加入",
                    onClick = { creatingNew = true },
                    modifier = Modifier.fillMaxWidth(),
                    variant = RavenSecondaryButtonVariant.Surface1,
                    leadingIcon = Icons.Outlined.Add,
                )
            } else {
                RavenGroupedSection(title = "新建片单") {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        LibraryTextInputField(
                            value = newName,
                            onValueChange = { newName = it.take(ShelfRepository.MAX_SHELF_NAME_LENGTH) },
                            placeholder = "输入新片单名称",
                            onImeAction = {
                                if (newName.trim().isNotEmpty()) {
                                    onCreateAndAdd(newName.trim())
                                    onDismiss()
                                }
                            },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        ) {
                            RavenTextButton(
                                text = "取消",
                                onClick = { creatingNew = false },
                                size = RavenButtonSize.Small,
                                tone = RavenTextButtonTone.Neutral,
                            )
                            RavenPrimaryButton(
                                text = "创建并加入",
                                onClick = {
                                    val trimmed = newName.trim()
                                    if (trimmed.isNotEmpty()) {
                                        onCreateAndAdd(trimmed)
                                        onDismiss()
                                    }
                                },
                                enabled = newName.trim().isNotEmpty(),
                                variant = RavenPrimaryButtonVariant.Cta,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Single-screen Create / Edit Custom Shelf `RavenBottomSheet`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfEditorBottomSheet(
    editingShelf: Shelf?,
    onSave: (name: String, note: String, isPinned: Boolean) -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val isSystem = editingShelf?.isSystem == true || editingShelf?.id == Shelf.WATCH_LATER_ID
    var name by rememberSaveable(editingShelf?.id) { mutableStateOf(editingShelf?.name.orEmpty()) }
    var note by rememberSaveable(editingShelf?.id) { mutableStateOf(editingShelf?.note.orEmpty()) }
    var isPinned by rememberSaveable(editingShelf?.id) { mutableStateOf(editingShelf?.isPinned ?: false) }

    val trimmedName = name.trim()
    val canSave = trimmedName.isNotEmpty() && trimmedName.length <= ShelfRepository.MAX_SHELF_NAME_LENGTH

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = if (editingShelf == null) "新建片单" else "编辑片单",
        subtitle = if (isSystem) "内置稍后看片单可编辑备注与置顶状态" else "支持备注说明与置顶排序",
        modifier = Modifier.testTag("shelf_editor_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RavenGroupedSection(title = "基本信息") {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LibraryTextInputField(
                        value = name,
                        onValueChange = { if (!isSystem) name = it.take(ShelfRepository.MAX_SHELF_NAME_LENGTH) },
                        label = "片单名称",
                        placeholder = "例如：周末精选、经典补番",
                        enabled = !isSystem,
                        supportingText = if (isSystem) {
                            "内置「稍后看」片单不可修改名称"
                        } else {
                            "${trimmedName.length} / ${ShelfRepository.MAX_SHELF_NAME_LENGTH}"
                        },
                    )
                    LibraryTextInputField(
                        value = note,
                        onValueChange = { note = it.take(ShelfRepository.MAX_SHELF_NOTE_LENGTH) },
                        label = "备注（可选）",
                        placeholder = "记录片单主题、观看顺序或收藏说明…",
                        singleLine = false,
                        minLines = 2,
                        maxLines = 4,
                        supportingText = "${note.length} / ${ShelfRepository.MAX_SHELF_NOTE_LENGTH}",
                    )
                }
                RavenGroupedDivider()
                LibraryMorphPinSwitchRow(
                    title = "置顶片单",
                    subtitle = "在鸦巢片单列表顶部优先显示",
                    checked = isPinned,
                    onCheckedChange = { isPinned = it },
                )
            }

            if (onDelete != null && !isSystem) {
                RavenGroupedSection {
                    RavenGroupedRow(
                        title = "删除片单",
                        subtitle = "仅删除片单分组，不会删除已下载或收藏记录",
                        icon = Icons.Outlined.DeleteOutline,
                        destructive = true,
                        onClick = onDelete,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RavenSecondaryButton(
                    text = "取消",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    variant = RavenSecondaryButtonVariant.Surface1,
                    maxLines = 2,
                )

                RavenPrimaryButton(
                    text = if (editingShelf == null) "创建片单" else "保存修改",
                    onClick = {
                        if (canSave) {
                            onSave(trimmedName, note.trim(), isPinned)
                            onDismiss()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("shelf_editor_save_button"),
                    enabled = canSave,
                    variant = RavenPrimaryButtonVariant.Cta,
                    maxLines = 2,
                )
            }
        }
    }
}

/**
 * Single-screen Create / Edit Smart Shelf `RavenBottomSheet` selecting rule (`UNFINISHED` /
 * `OFFLINE_UNSEEN` / `RECENT`), optional `mediaKindFilter`, optional `siteIdFilter`, pin toggle,
 * and name on one scrollable sheet.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SmartShelfEditorBottomSheet(
    editingShelf: SmartShelf?,
    siteOptions: List<SiteFilterOption>,
    onSave: (
        name: String,
        rule: SmartShelfRule,
        mediaKindFilter: MediaKind?,
        siteIdFilter: SiteId?,
        isPinned: Boolean,
        filterSpec: SmartShelfFilterSpec,
    ) -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    var name by rememberSaveable(editingShelf?.id) { mutableStateOf(editingShelf?.name.orEmpty()) }
    var selectedRule by rememberSaveable(editingShelf?.id) {
        mutableStateOf(editingShelf?.rule ?: SmartShelfRule.UNFINISHED)
    }
    var selectedKind by rememberSaveable(editingShelf?.id) {
        mutableStateOf(editingShelf?.mediaKindFilter)
    }
    var selectedSiteIdRaw by rememberSaveable(editingShelf?.id) {
        mutableStateOf(editingShelf?.siteIdFilter?.value)
    }
    var isPinned by rememberSaveable(editingShelf?.id) {
        mutableStateOf(editingShelf?.isPinned ?: false)
    }

    var useCombinedFilters by rememberSaveable(editingShelf?.id) {
        mutableStateOf(editingShelf == null || !editingShelf.filterSpec.isEmpty)
    }
    var filterSpec by rememberSaveable(editingShelf?.id, stateSaver = SmartShelfFilterSpecSaver) {
        mutableStateOf(editingShelf?.filterSpec ?: SmartShelfFilterSpec())
    }

    val selectedSiteId = selectedSiteIdRaw?.let(SiteId::of)
    val suggestedName = remember(useCombinedFilters, filterSpec, selectedRule, selectedKind, selectedSiteId, siteOptions) {
        if (useCombinedFilters && !filterSpec.isEmpty) {
            buildList {
                if (filterSpec.includeTags.isNotEmpty()) add(filterSpec.includeTags.first())
                if (filterSpec.siteIds.size == 1) {
                    val onlyId = SiteId.of(filterSpec.siteIds.first())
                    add(siteOptions.firstOrNull { it.siteId == onlyId }?.label ?: onlyId.value)
                }
                if (filterSpec.offlineOnly) add("离线")
                when (filterSpec.completedState) {
                    "COMPLETED" -> add("已完成")
                    "UNFINISHED" -> add("未完成")
                }
            }.joinToString(" · ").ifBlank { "组合智能片单" }
        } else {
            buildSuggestedSmartShelfName(
                rule = selectedRule,
                mediaKind = selectedKind,
                siteLabel = selectedSiteId?.let { id -> siteOptions.firstOrNull { it.siteId == id }?.label ?: id.value },
            )
        }
    }
    val effectiveName = name.trim().ifBlank { suggestedName }

    val draft = SmartShelf(
        id = editingShelf?.id.orEmpty(),
        name = effectiveName,
        rule = selectedRule,
        mediaKindFilter = selectedKind.takeUnless { useCombinedFilters },
        siteIdFilter = selectedSiteId.takeUnless { useCombinedFilters },
        isPinned = isPinned,
        filterSpec = if (useCombinedFilters) {
            filterSpec.copy(completedState = filterSpec.completedState.ifBlank { "ANY" })
        } else SmartShelfFilterSpec(),
    )

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = if (editingShelf == null) "新建智能片单" else "编辑智能片单",
        subtitle = "根据规则实时聚合跨站内容，单页配置完成",
        modifier = Modifier.testTag("smart_shelf_editor_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RavenGroupedSection(title = "名称与置顶") {
                Column(modifier = Modifier.padding(14.dp)) {
                    LibraryTextInputField(
                        value = name,
                        onValueChange = { name = it.take(ShelfRepository.MAX_SHELF_NAME_LENGTH) },
                        label = "智能片单名称",
                        placeholder = "留空将自动命名为「$suggestedName」",
                    )
                }
                RavenGroupedDivider()
                LibraryMorphPinSwitchRow(
                    title = "置顶智能片单",
                    checked = isPinned,
                    onCheckedChange = { isPinned = it },
                )
            }

            RavenGroupedSection(title = "规则模式") {
                RavenGroupedSwitchRow(
                    title = "组合筛选",
                    subtitle = "开启后按标签、站点、类型、离线与状态多维自由组合",
                    checked = useCombinedFilters,
                    onCheckedChange = { useCombinedFilters = it },
                )
            }
            if (useCombinedFilters) {
                CombinedSmartShelfFilters(
                    filter = filterSpec,
                    sites = siteOptions,
                    onChange = { filterSpec = it },
                    shelfKey = editingShelf?.id,
                )
                if (filterSpec.isEmpty) {
                    Text(
                        text = "请至少选择或填写一项组合条件，或关闭「组合筛选」改用预设规则。",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalRavenColors.current.warning,
                    )
                }
            } else {
                LegacySmartShelfFilters(
                    selectedRule, selectedKind, selectedSiteId, siteOptions,
                    onSelectRule = { selectedRule = it },
                    onSelectKind = { selectedKind = it },
                    onSelectSite = { selectedSiteIdRaw = it?.value },
                )
            }
            SmartShelfPreview(draft)

            if (onDelete != null) {
                RavenGroupedSection {
                    RavenGroupedRow(
                        title = "删除智能片单",
                        icon = Icons.Outlined.DeleteOutline,
                        destructive = true,
                        onClick = onDelete,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RavenSecondaryButton(
                    text = "取消",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    variant = RavenSecondaryButtonVariant.Surface1,
                    maxLines = 2,
                )

                val canSaveSmart = !useCombinedFilters || !filterSpec.isEmpty
                RavenPrimaryButton(
                    text = if (editingShelf == null) "创建智能片单" else "保存修改",
                    onClick = {
                        onSave(
                            effectiveName,
                            selectedRule,
                            draft.mediaKindFilter,
                            draft.siteIdFilter,
                            isPinned,
                            draft.filterSpec,
                        )
                        onDismiss()
                    },
                    enabled = canSaveSmart,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("smart_shelf_editor_save_button"),
                    variant = RavenPrimaryButtonVariant.Cta,
                    maxLines = 2,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LegacySmartShelfFilters(
    selectedRule: SmartShelfRule,
    selectedKind: MediaKind?,
    selectedSiteId: SiteId?,
    siteOptions: List<SiteFilterOption>,
    onSelectRule: (SmartShelfRule) -> Unit,
    onSelectKind: (MediaKind?) -> Unit,
    onSelectSite: (SiteId?) -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenGroupedSection(title = "聚合规则") {
        SmartShelfRule.entries.forEachIndexed { index, rule ->
            if (index > 0) RavenGroupedDivider()
            val selected = selectedRule == rule
            RavenGroupedRow(
                title = rule.displayLabel(),
                subtitle = rule.description(),
                onClick = { onSelectRule(rule) },
                trailingContent = {
                    if (selected) {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = "已选中",
                            tint = colors.crimson,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                },
            )
        }
    }

    RavenGroupedSection(title = "内容类型（可选）") {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LibraryMediaFilter.entries.forEach { option ->
                RavenFilterChip(
                    label = option.label,
                    selected = selectedKind == option.mediaKind,
                    onClick = { onSelectKind(option.mediaKind) },
                )
            }
        }
    }

    RavenGroupedSection(title = "限定站点（可选）") {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RavenFilterChip(
                label = "全部站点",
                selected = selectedSiteId == null,
                onClick = { onSelectSite(null) },
            )
            val filteredSites = remember(siteOptions, selectedKind) {
                if (selectedKind == null) {
                    siteOptions
                } else {
                    siteOptions.filter { it.primaryKind == null || it.primaryKind == selectedKind }
                }
            }
            filteredSites.forEach { site ->
                RavenFilterChip(
                    label = site.label,
                    selected = selectedSiteId == site.siteId,
                    onClick = { onSelectSite(site.siteId) },
                )
            }
        }
    }
}

internal fun buildSuggestedSmartShelfName(
    rule: SmartShelfRule,
    mediaKind: MediaKind?,
    siteLabel: String?,
): String = buildList {
    siteLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
    mediaKind?.let { add(it.displayLabel()) }
    add(
        when (rule) {
            SmartShelfRule.UNFINISHED -> "未看完"
            SmartShelfRule.OFFLINE_UNSEEN -> "已离线未看"
            SmartShelfRule.RECENT -> "近 30 天新增"
        },
    )
}.joinToString(" · ")
