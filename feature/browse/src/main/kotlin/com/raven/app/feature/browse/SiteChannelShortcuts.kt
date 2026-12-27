package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import com.raven.app.core.designsystem.component.ravenHorizontalEdgeFade
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.toSiteFeedRoute

internal fun BrowseNavigator.openChannel(siteId: SiteId, section: SiteSectionSpec) {
    if (section.isDirectory) {
        openSiteDirectory(siteId, section.id)
    } else {
        openSiteFeed(section.toSiteFeedRoute(siteId))
    }
}

@Composable
internal fun HomeAccountShortcuts(siteId: SiteId, uiState: HomeUiState, navigator: BrowseNavigator) {
    val signIn = stringResource(R.string.browse_site_channel_sign_in)
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("home_site_account"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RavenFilterChip(
            label = stringResource(R.string.browse_site_account),
            leadingIcon = RavenIcons.Outlined.ManageAccounts,
            selected = false,
            onClick = { navigator.openSiteAccount(siteId) },
        )
        uiState.accountFolder?.let { folder ->
            val locked = uiState.channelAccess.isLocked(folder)
            RavenFilterChip(
                label = folder.title,
                leadingIcon = if (locked) RavenIcons.Outlined.Lock else RavenIcons.Outlined.FolderOpen,
                selected = false,
                modifier = Modifier.testTag("home_account_folders").semantics {
                    if (locked) stateDescription = signIn
                },
                onClick = { navigator.openSiteAccountFolders(siteId) },
            )
        }
        uiState.accountSections.forEach { section ->
            key(section.channelKey) {
                HomeChannelChip(section, section.title, uiState.channelAccess, signIn) {
                    navigator.openChannel(siteId, section)
                }
            }
        }
    }
}

@Composable
private fun HomeChannelChip(
    section: SiteSectionSpec,
    label: String,
    access: ChannelAccess,
    signIn: String,
    onClick: () -> Unit,
) {
    val locked = access.isLocked(section)
    RavenFilterChip(
        label = label,
        selected = false,
        leadingIcon = section.channelIcon(locked),
        onClick = onClick,
        modifier = Modifier.testTag("home_channel_${section.id}").semantics {
            if (locked) stateDescription = signIn
        },
    )
}

@Composable
internal fun HomeChannelShortcuts(
    siteId: SiteId,
    uiState: HomeUiState,
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
) {
    val signIn = stringResource(R.string.browse_site_channel_sign_in)
    key(siteId, uiState.mediaKind) {
        val channels = rememberLazyListState()
        LazyRow(
            state = channels,
            modifier = modifier.testTag("home_site_channels").ravenHorizontalEdgeFade(listState = channels),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "all_channels") {
                RavenFilterChip(
                    label = stringResource(R.string.browse_site_all_channels),
                    leadingIcon = RavenIcons.Outlined.GridView,
                    selected = false,
                    onClick = { navigator.openSiteFunctions(siteId) },
                )
            }
            items(uiState.featuredSections, key = { it.channelKey }, contentType = { "channel" }) { section ->
                HomeChannelChip(section, section.channelLabel, uiState.channelAccess, signIn) {
                    navigator.openChannel(siteId, section)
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
