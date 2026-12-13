package com.raven.app.feature.browse

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.state.nullableEnumStateSaver
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CrossSiteSourceSheet(
    sites: List<SiteDescriptor>,
    selectedIds: List<SiteId>,
    onApply: (List<SiteId>) -> Unit,
    onDismiss: () -> Unit,
) {
    val allIds = remember(sites) { sites.map { it.id }.toSet() }
    val groups = remember(sites) { groupSearchSources(sites) }
    var expanded by rememberSaveable(saver = nullableEnumStateSaver(MediaKind.entries)) {
        mutableStateOf(groups.keys.firstOrNull())
    }
    var selection by rememberSaveable(selectedIds) { mutableStateOf(selectedIds.map { it.value }) }
    val draft = remember(allIds, selection) { allIds.filterTo(linkedSetOf()) { it.value in selection } }
    val allSelected = draft.isNotEmpty() && draft.size == allIds.size
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.browse_search_sources),
        subtitle = stringResource(R.string.browse_search_sources_selected, draft.size, allIds.size),
        trailingAction = {
            RavenTextButton(
                text = stringResource(if (allSelected) R.string.browse_search_clear else R.string.browse_search_all),
                onClick = { selection = if (allSelected) emptyList() else allIds.map { it.value } },
                size = RavenButtonSize.Small,
                modifier = Modifier.testTag("cross_source_toggle_all"),
            )
        },
    ) {
        Column(Modifier.fillMaxWidth().testTag("cross_site_source_sheet")) {
            RavenGroupedSection(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                groups.forEach { (kind, kindSites) ->
                    if (kind != groups.firstKey()) RavenGroupedDivider()
                    CrossSiteGroup(
                        kind = kind,
                        sites = kindSites,
                        draft = draft,
                        expanded = expanded == kind,
                        onExpand = { expanded = if (expanded == kind) null else kind },
                        onDraftChange = { next -> selection = next.map { it.value } },
                    )
                }
            }
            RavenPrimaryButton(
                text = if (draft.isEmpty()) stringResource(R.string.browse_search_sources_min)
                    else stringResource(R.string.browse_search_sources_apply, draft.size),
                onClick = { onApply(draft.toList()) },
                enabled = draft.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag("cross_source_apply_button"),
            )
        }
    }
}

@Composable
private fun CrossSiteGroup(
    kind: MediaKind,
    sites: List<SiteDescriptor>,
    draft: Set<SiteId>,
    expanded: Boolean,
    onExpand: () -> Unit,
    onDraftChange: (Set<SiteId>) -> Unit,
) {
    val ids = remember(sites) { sites.map { it.id }.toSet() }
    val reduced = LocalMotionReduced.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SourceChoice(
            label = kind.displayLabel(),
            count = ids.count { it in draft },
            total = ids.size,
            onClick = { onDraftChange(toggleCategory(draft, ids)) },
            modifier = Modifier.weight(1f).testTag("source_quick_kind_${kind.name.lowercase()}"),
        )
        RavenIconButton(
            icon = RavenIcons.Outlined.ExpandMore,
            contentDescription = stringResource(
                if (expanded) R.string.browse_search_hide_sites else R.string.browse_search_show_sites,
                kind.displayLabel(),
            ),
            onClick = onExpand,
            modifier = Modifier.rotate(if (expanded) 180f else 0f).testTag("source_expand_${kind.name.lowercase()}"),
        )
    }
    AnimatedVisibility(
        visible = expanded,
        enter = RavenMotion.sectionExpandEnter(reduced),
        exit = RavenMotion.sectionExpandExit(reduced),
    ) {
        SourceGrid(Modifier.background(LocalRavenColors.current.surface2).padding(start = 12.dp)) { cell ->
            sites.forEach { site ->
                val selected = site.id in draft
                SourceChoice(
                    label = site.shortName,
                    count = if (selected) 1 else 0,
                    total = 1,
                    showCount = false,
                    onClick = { onDraftChange(if (selected) draft - site.id else draft + site.id) },
                    modifier = cell.testTag("source_site_${site.id.value}"),
                )
            }
        }
    }
}

internal fun toggleCategory(current: Set<SiteId>, kindIds: Set<SiteId>): Set<SiteId> =
    if (current.containsAll(kindIds)) current - kindIds else current + kindIds
