package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBackAction
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopBarStyle
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun SiteFunctionsScreen(
    route: RavenRoute.SiteFunctions,
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
    viewModel: SiteFunctionsViewModel = koinViewModel(
        key = "site_functions_${route.siteId}",
        parameters = { parametersOf(route) },
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    if (uiState.supportsAuth || uiState.requiresAuthGate) {
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshAuthState() }
    }
    var showPreferences by rememberSaveable(route.siteId) { mutableStateOf(false) }
    SiteChannelsContent(uiState, navigator, { showPreferences = true }, modifier)
    if (showPreferences) {
        uiState.site?.id?.let { siteId ->
            SiteQuickPrefsSheetHost(
                model = SiteQuickPrefsModel(
                    uiState = uiState,
                    onActivateSite = viewModel::activateSite,
                    onSelectLanguage = viewModel::setComicLanguage,
                    onSelectReaderMode = viewModel::setReaderMode,
                    onToggleTranslateTags = viewModel::setTranslateTags,
                    onToggleSiteIncognito = viewModel::setSiteIncognito,
                    onSetStartupDefaultSite = viewModel::setStartupDefaultSite,
                    onOpenSiteAccount = { showPreferences = false; navigator.openSiteAccount(siteId) },
                    onOpenDiagnostics = { showPreferences = false; navigator.openNetworkDiagnostics(siteId) },
                    onOpenChannels = { showPreferences = false; navigator.openSiteFunctions(siteId) },
                ),
                onDismiss = { showPreferences = false },
            )
        }
    }
}

@Composable
private fun SiteChannelsContent(
    uiState: SiteFunctionsUiState,
    navigator: BrowseNavigator,
    onOpenPreferences: () -> Unit,
    modifier: Modifier,
) {
    val site = uiState.site
    Column(modifier.fillMaxSize().background(LocalRavenColors.current.canvas).testTag("site_functions_screen")) {
        SiteChannelsTopBar(site?.id, site?.displayName, uiState.canSearch, navigator, onOpenPreferences)
        if (site == null) {
            RavenEmptyState(
                title = stringResource(R.string.browse_site_channels_missing),
                message = stringResource(R.string.browse_site_channels_missing_description),
                actionLabel = stringResource(R.string.browse_site_back),
                onActionClick = navigator::navigateBack,
            )
        } else {
            SiteChannelList(site, uiState, navigator)
        }
    }
}

@Composable
private fun SiteChannelsTopBar(
    siteId: SiteId?,
    siteName: String?,
    canSearch: Boolean,
    navigator: BrowseNavigator,
    onOpenPreferences: () -> Unit,
) {
    val ink = LocalRavenColors.current.inkPrimary
    RavenTopBar(
        title = siteName ?: stringResource(R.string.browse_site_channels),
        subtitle = if (siteName != null) stringResource(R.string.browse_site_all_channels) else null,
        navigationIcon = {
            RavenBackAction(onClick = navigator::navigateBack, contentDescription = stringResource(R.string.browse_site_back))
        },
        style = RavenTopBarStyle(frosted = true),
        actions = {
            if (siteId != null && canSearch) {
                RavenIconButton(
                    onClick = { navigator.openSearch(sourceSiteId = siteId) },
                    contentDescription = stringResource(R.string.browse_site_search),
                ) {
                    Icon(RavenIcons.Outlined.Search, contentDescription = null, tint = ink)
                }
            }
            if (siteId != null) {
                RavenIconButton(
                    onClick = onOpenPreferences,
                    contentDescription = stringResource(R.string.browse_site_quick_preferences),
                ) {
                    Icon(RavenIcons.Outlined.Tune, contentDescription = null, tint = ink)
                }
            }
        },
    )
}

@Composable
private fun SiteChannelList(site: SiteDescriptor, uiState: SiteFunctionsUiState, navigator: BrowseNavigator) {
    val siteId = site.id
    val feedGroups = remember(uiState.feedSections) { uiState.feedSections.groupBy { it.groupTitle } }
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("site_channel_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "site_downloads", contentType = "site_downloads") { SiteDownloadActions(site, uiState, navigator) }
        feedGroups.forEach { (group, channels) ->
            channelGroup("feeds:$group", R.string.browse_site_feed_channels, channels, uiState, group) {
                navigator.openChannel(siteId, it)
            }
        }
        channelGroup("directories", R.string.browse_site_directory_channels, uiState.directorySections, uiState) {
            navigator.openChannel(siteId, it)
        }
        item(key = "site_personal", contentType = "personal") { SitePersonalActions(siteId, uiState, navigator) }
    }
}

private fun LazyListScope.channelGroup(
    key: String,
    title: Int,
    sections: List<SiteSectionSpec>,
    uiState: SiteFunctionsUiState,
    groupTitle: String? = null,
    onOpen: (SiteSectionSpec) -> Unit,
) {
    if (sections.isEmpty()) return
    item(key = key, contentType = "channels") {
        RavenGroupedSection(title = groupTitle?.takeIf { it.isNotBlank() } ?: stringResource(title)) {
            val access = ChannelAccess(uiState.authState.isAuthenticated, uiState.requiresAuthGate)
            sections.forEachIndexed { index, section ->
                val locked = access.isLocked(section)
                SiteChannelRow(
                    section, index, locked, "site_channel_",
                    value = if (locked) stringResource(R.string.browse_site_channel_sign_in) else null,
                    onOpen = onOpen,
                )
            }
        }
    }
}

@Composable
internal fun SiteChannelRow(
    section: SiteSectionSpec,
    index: Int,
    locked: Boolean,
    tagPrefix: String,
    value: String? = null,
    title: String = section.title,
    onOpen: (SiteSectionSpec) -> Unit,
) {
    if (index > 0) RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = title,
        subtitle = section.subtitle.ifBlank { null },
        value = value,
        icon = section.channelIcon(locked),
        showChevron = true,
        onClick = { onOpen(section) },
        modifier = Modifier.testTag("$tagPrefix${section.channelKey}"),
    )
}

@Composable
private fun SitePersonalActions(siteId: SiteId, uiState: SiteFunctionsUiState, navigator: BrowseNavigator) {
    RavenGroupedSection(title = stringResource(R.string.browse_site_personal)) {
        RavenGroupedRow(
            title = stringResource(R.string.browse_site_favorites),
            subtitle = stringResource(R.string.browse_site_favorites_local),
            value = uiState.favoriteCount.takeIf { it > 0 }?.toString(),
            icon = RavenIcons.Outlined.FavoriteBorder,
            showChevron = true,
            onClick = { navigator.openFavorites(siteId) },
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = stringResource(R.string.browse_site_subscriptions),
            value = uiState.subscriptionCount.takeIf { it > 0 }?.toString(),
            icon = RavenIcons.Outlined.Notifications,
            showChevron = true,
            onClick = { navigator.openSubscriptions(siteId) },
        )
        if (uiState.supportsAuth) {
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = stringResource(R.string.browse_site_account),
                subtitle = uiState.site?.nativeTagSettingsUrl?.let { stringResource(R.string.browse_site_tag_settings) },
                icon = RavenIcons.Outlined.ManageAccounts,
                showChevron = true,
                onClick = { navigator.openSiteAccount(siteId) },
            )
        }
    }
}
