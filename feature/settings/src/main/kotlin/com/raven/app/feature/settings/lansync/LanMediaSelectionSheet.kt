@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings.lansync

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCheckbox
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.feature.settings.SettingsPrimaryButton
import com.raven.app.feature.settings.SettingsSecondaryButton
import androidx.compose.runtime.MutableState
import androidx.compose.foundation.layout.ColumnScope
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun ColumnScope.LanMediaOfferList(
    uiState: LanSyncUiState,
    colors: RavenExtendedColors,
    selectedOfferIds: Set<String>,
    onSelectOffers: (Set<String>) -> Unit,
    validSelection: Set<String>,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f, fill = false)
            .heightIn(max = 360.dp)
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .testTag("lan_sync_media_offer_list"),
    ) {
        items(
            items = uiState.mediaOffers,
            key = { it.offerId },
        ) { offer ->
            val selected = offer.offerId in validSelection
            RavenGroupedRow(
                title = offer.title.ifBlank { offer.mediaId },
                subtitle = "${if (offer.kind.name == "VIDEO") "视频" else "图集"} · ${RavenFormatters.formatByteSize(offer.totalBytes)}",
                trailingContent = {
                    RavenCheckbox(
                        checked = selected,
                        onCheckedChange = null,
                    )
                },
                onClick = { onSelectOffers(if (selected) selectedOfferIds - offer.offerId else selectedOfferIds + offer.offerId) },
            )
            RavenGroupedDivider()
        }
    }
}

@Composable
internal fun LanMediaSelectionHeader(
    uiState: LanSyncUiState,
    colors: RavenExtendedColors,
    onSelectOffers: (Set<String>) -> Unit,
    validSelection: Set<String>,
    offeredIds: Set<String>,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "共 ${uiState.mediaOffers.size} 项可选 · 已选 ${validSelection.size} 项",
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = colors.inkSecondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            RavenTextButton(
                text = if (validSelection.size == offeredIds.size && offeredIds.isNotEmpty()) "清空" else "全选",
                size = RavenButtonSize.Small,
                tone = RavenTextButtonTone.Neutral,
                onClick = {
                    onSelectOffers(if (validSelection.size == offeredIds.size) emptySet() else offeredIds)
                },
            )
        }
    }
}

@Composable
internal fun LanMediaSelectionSheet(
    uiState: LanSyncUiState,
    onConfirmMediaSelection: (Set<String>) -> Unit,
    onCancelMediaSelection: () -> Unit,
    colors: RavenExtendedColors,
    selection: MutableState<Set<String>>,
) {
    var selectedOfferIds by selection
    val onSelectOffers: (Set<String>) -> Unit = { selectedOfferIds = it }
    RavenBottomSheet(
        onDismissRequest = onCancelMediaSelection,
        title = "选择要接收的离线媒体",
        subtitle = "逐块加密传输；完成后可直接离线打开",
        modifier = Modifier.testTag("lan_sync_media_selection_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val offeredIds = uiState.mediaOffers.mapTo(HashSet()) { it.offerId }
            val validSelection = selectedOfferIds intersect offeredIds
            LanMediaSelectionHeader(uiState, colors, onSelectOffers, validSelection, offeredIds)
            LanMediaOfferList(uiState, colors, selectedOfferIds, onSelectOffers, validSelection)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SettingsSecondaryButton(
                    text = "取消",
                    onClick = {
                        selectedOfferIds = emptySet()
                        onCancelMediaSelection()
                    },
                    modifier = Modifier.weight(1f),
                )
                SettingsPrimaryButton(
                    text = "接收 ${validSelection.size} 项",
                    icon = RavenIcons.Outlined.Download,
                    enabled = validSelection.isNotEmpty(),
                    onClick = {
                        val ids = validSelection
                        selectedOfferIds = emptySet()
                        onConfirmMediaSelection(ids)
                    },
                    modifier = Modifier
                        .weight(1.5f)
                        .testTag("lan_sync_media_confirm_button"),
                )
            }
        }
    }
}
