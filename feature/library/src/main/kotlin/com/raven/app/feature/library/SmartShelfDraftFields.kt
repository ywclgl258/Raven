package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SmartShelfNameFields(
    suggestedName: String,
    controls: SmartShelfDraftControls,
) {
    RavenGroupedSection(title = "名称与置顶") {
        Column(modifier = Modifier.padding(14.dp)) {
            LibraryTextInputField(
                value = controls.name,
                onValueChange = { controls.name = it.take(ShelfRepository.MAX_SHELF_NAME_LENGTH) },
                label = "智能片单名称",
                placeholder = "留空将自动命名为「$suggestedName」",
            )
        }
        RavenGroupedDivider()
        LibraryMorphPinSwitchRow(
            title = "置顶智能片单",
            checked = controls.isPinned,
            onCheckedChange = { controls.isPinned = it },
        )
    }

    RavenGroupedSection(title = "规则模式") {
        RavenGroupedSwitchRow(
            title = "组合筛选",
            subtitle = "开启后按标签、站点、类型、离线与状态多维自由组合",
            checked = controls.useCombinedFilters,
            onCheckedChange = { controls.useCombinedFilters = it },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SmartShelfEditorFilters(
    editingShelf: SmartShelf?,
    siteOptions: List<SiteFilterOption>,
    onDelete: (() -> Unit)?,
    selectedSiteId: SiteId?,
    draft: SmartShelf,
    controls: SmartShelfDraftControls,
) {
    if (controls.useCombinedFilters) {
        CombinedSmartShelfFilters(
            filter = controls.filterSpec,
            sites = siteOptions,
            onChange = { controls.filterSpec = it },
            shelfKey = editingShelf?.id,
        )
        if (controls.filterSpec.isEmpty) {
            Text(
                text = "请至少选择或填写一项组合条件，或关闭「组合筛选」改用预设规则。",
                style = MaterialTheme.typography.bodySmall,
                color = LocalRavenColors.current.warning,
            )
        }
    } else {
        LegacySmartShelfFilters(
            controls.selectedRule, controls.selectedKind, selectedSiteId, siteOptions,
            onSelectRule = { controls.selectedRule = it },
            onSelectKind = { controls.selectedKind = it },
            onSelectSite = { controls.selectedSiteIdRaw = it?.value },
        )
    }
    SmartShelfPreview(draft)

    if (onDelete != null) {
        RavenGroupedSection {
            RavenGroupedRow(
                title = "删除智能片单",
                icon = RavenIcons.Outlined.DeleteOutline,
                destructive = true,
                onClick = onDelete,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SmartShelfEditorActions(
    editingShelf: SmartShelf?,
    onSave: (
        name: String,
        rule: SmartShelfRule,
        mediaKindFilter: MediaKind?,
        siteIdFilter: SiteId?,
        isPinned: Boolean,
        filterSpec: SmartShelfFilterSpec,
    ) -> Unit,
    onDismiss: () -> Unit,
    draft: SmartShelf,
    effectiveName: String,
    controls: SmartShelfDraftControls,
) {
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

        val canSaveSmart = !controls.useCombinedFilters || !controls.filterSpec.isEmpty
        RavenPrimaryButton(
            text = if (editingShelf == null) "创建智能片单" else "保存修改",
            onClick = {
                onSave(
                    effectiveName,
                    controls.selectedRule,
                    draft.mediaKindFilter,
                    draft.siteIdFilter,
                    controls.isPinned,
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
