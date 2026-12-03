package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

internal class SiteTileOptions(
    val activeSiteId: SiteId,
    val startupDefaultSiteId: SiteId?,
    val pinned: Set<SiteId>,
    val editPinsMode: Boolean,
    val startupSiteMode: Boolean,
    val authenticated: Set<SiteId>,
    val unhealthy: Set<SiteId>,
    val select: (SiteId) -> Unit,
    val selectDefault: (SiteId) -> Unit,
    val togglePin: (SiteId) -> Unit,
) {
    fun open(id: SiteId) = when {
        startupSiteMode -> selectDefault(id)
        editPinsMode -> togglePin(id)
        else -> select(id)
    }
}

@Composable
internal fun SiteSwitcherGroupSection(group: SiteSwitcherGroup, columns: Int, tiles: SiteTileOptions, showHeading: Boolean) {
    val colors = LocalRavenColors.current

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showHeading) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 2.dp),
            ) {
                group.category.icon?.let { icon ->
                    Icon(icon, contentDescription = null, tint = colors.inkSecondary, modifier = Modifier.size(15.dp))
                }
                Text(
                    text = stringResource(group.category.title),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.inkSecondary,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = group.sites.size.toString(),
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = colors.inkTertiary,
                )
            }
        }
        SiteSwitcherCompactGrid(group.sites, columns, tiles)
    }
}

@Composable
private fun SiteSwitcherCompactGrid(sites: List<SiteDescriptor>, columns: Int, tiles: SiteTileOptions) {
    val rows = remember(sites, columns) { sites.chunked(columns.coerceAtLeast(1)) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { rowSites ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowSites.forEach { site ->
                    SiteSwitcherTile(site = site, tiles = tiles, modifier = Modifier.weight(1f))
                }
                repeat(columns - rowSites.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
