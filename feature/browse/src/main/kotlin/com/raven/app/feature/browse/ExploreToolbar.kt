package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSiteSwitcherPill
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopBarStyle
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun ExploreToolbar(
    state: ExploreUiState,
    actions: ExploreDiscoveryActions,
    overlays: ExploreOverlays,
    navigator: BrowseNavigator,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    expanded: Boolean,
    onManageInterests: () -> Unit,
    titleOverride: String? = null,
) {
    val site = state.activeSite
    RavenTopBar(
        title = titleOverride ?: site?.displayName ?: "探索站点",
        navigationIcon = if (state.isBrowsing) {
            { RavenIconButton(icon = RavenIcons.AutoMirrored.ArrowBack, contentDescription = "返回发现", onClick = actions.onCloseResults) }
        } else null,
        titleContent = site?.takeUnless { expanded || titleOverride != null }?.let {
            {
                RavenSiteSwitcherPill(
                    shortName = it.shortName, mediaKind = state.effectiveMediaKind,
                    onClick = { overlays.showSiteSwitcher = true }, modifier = Modifier.testTag("site_switcher_pill"),
                )
            }
        },
        actions = {
            if (state.isBrowsing && state.interests.canChoose && !state.authGateRequired) {
                RavenTextButton(text = "加入兴趣", onClick = onManageInterests)
            }
            if (onToggleSafeCoverMode != null) BossKeyTopBarButton(safeCoverMode, onToggleSafeCoverMode)
            if (!state.isBrowsing && site != null) AllSiteChannelsButton(site.id, navigator)
        },
        style = RavenTopBarStyle(
            applyStatusBarsPadding = false,
            frosted = true,
        ),
    )
}
