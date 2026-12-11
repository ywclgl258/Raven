package com.raven.app.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

/** Collapsible section header for favorites grouping; folders render a folder icon. */
@Composable
internal fun FavoritesSectionHeader(
    section: FavoriteSection,
    uiState: FavoritesUiState,
    actions: FavoritesScreenActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { actions.filters.toggleSection(section.key) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = if (section.folderId != null) {
            if (section.isCollapsed) RavenIcons.Outlined.Folder else RavenIcons.Outlined.FolderOpen
        } else {
            if (section.isCollapsed) RavenIcons.AutoMirrored.ArrowForward else RavenIcons.Outlined.ExpandMore
        }
        Icon(icon, contentDescription = null, tint = colors.crimson, modifier = Modifier.size(20.dp))
        Spacer(Modifier.size(8.dp))
        Text(
            text = section.title,
            color = colors.inkPrimary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "${section.items.size}",
            color = colors.inkTertiary,
        )
    }
}
