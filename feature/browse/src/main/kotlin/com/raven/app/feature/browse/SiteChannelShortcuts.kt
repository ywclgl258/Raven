package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.toSiteFeedRoute

internal fun BrowseNavigator.openChannel(siteId: SiteId, section: SiteSectionSpec) {
    if (section.isDirectory) {
        openSiteDirectory(siteId, section.id)
    } else {
        val request = FeedRequest(
            siteId = siteId,
            section = section.id,
            category = section.category.takeIf(String::isNotBlank),
            sort = section.defaultSort,
            mediaKind = section.mediaKind,
        )
        openSiteFeed(request.toSiteFeedRoute(title = section.title))
    }
}

@Composable
internal fun HomeChannelShortcuts(
    siteId: SiteId,
    uiState: HomeUiState,
    navigator: BrowseNavigator,
) {
    val signIn = stringResource(R.string.browse_site_channel_sign_in)
    Column(modifier = Modifier.testTag("home_site_channels")) {
        RavenSectionHeader(
            title = stringResource(R.string.browse_site_channels),
            actionLabel = stringResource(R.string.browse_site_all_channels),
            onActionClick = { navigator.openSiteFunctions(siteId) },
        )
        key(siteId) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(uiState.featuredSections, key = { it.channelKey }, contentType = { "channel" }) { section ->
                    val locked = uiState.channelAccess.isLocked(section)
                    RavenFilterChip(
                        label = section.channelLabel,
                        selected = false,
                        leadingIcon = section.channelIcon(locked),
                        onClick = { navigator.openChannel(siteId, section) },
                        modifier = Modifier.testTag("home_channel_${section.id}").semantics {
                            if (locked) stateDescription = signIn
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun AllSiteChannelsButton(siteId: SiteId, navigator: BrowseNavigator) {
    RavenIconButton(
        onClick = { navigator.openSiteFunctions(siteId) },
        modifier = Modifier.testTag("site_channels_button"),
        contentDescription = stringResource(R.string.browse_site_all_channels),
    ) {
        Icon(RavenIcons.Outlined.GridView, contentDescription = null, tint = LocalRavenColors.current.inkPrimary)
    }
}

internal val SiteSectionSpec.channelKey: String
    get() = if (isDirectory) "directory:$id" else "feed:$id"

internal fun SiteSectionSpec.channelIcon(locked: Boolean): ImageVector = when {
    locked -> RavenIcons.Outlined.Lock
    isDirectory -> RavenIcons.Outlined.FolderOpen
    else -> RavenIcons.Outlined.Collections
}
