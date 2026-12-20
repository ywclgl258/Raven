package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.component.shelfCoverWidth
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenSpacing

internal fun LazyListScope.continueWatchingShelf(
    uiState: ProfileUiState,
    navigator: LibraryNavigator,
) {
    item(key = "profile_continue_shelf") {
        RavenHorizontalShelf(
            title = "继续观看与阅读",
            subtitle = "${uiState.continueItems.size} 项未完成",
            actionLabel = if (uiState.unfinishedSmartShelfId.isNullOrBlank()) "全部历史" else "未完成片单",
            onActionClick = { navigator.openProfileContinueAll(uiState.unfinishedSmartShelfId) },
            modifier = Modifier.testTag("profile_continue_shelf"),
        ) {
            items(
                items = uiState.shelfContinueItems,
                key = { "cont_${it.compositeKey}" },
            ) { entry ->
                if (entry.kind.isVideo || entry.kind.isAudio) {
                    RavenVideoCard(
                        item = entry.mediaItem,
                        onClick = { navigator.openMedia(entry.mediaItem) },
                        progressFraction = entry.progressFraction.takeIf { it > 0f },
                        badgeText = entry.siteLabel,
                        subtitleOverride = entry.resumeLabel,
                        modifier = Modifier.width(entry.mediaItem.siteId.shelfCoverWidth(216.dp)),
                    )
                } else {
                    ProfileContinueGalleryCard(
                        entry = entry,
                        onClick = { navigator.openProfileContinue(entry) },
                        modifier = Modifier.width(142.dp),
                    )
                }
            }
        }
    }
}

internal fun LazyListScope.profileActivityItems(
    uiState: ProfileUiState,
    navigator: LibraryNavigator,
) {
    val inset = Modifier.padding(horizontal = RavenSpacing.ScreenHorizontal)
    if (uiState.isLoading) {
        item(key = "profile_loading") { ProfileLoadingPlaceholder(inset) }
        return
    }
    if (uiState.webDavHasConflict) accountOverview(uiState, navigator, inset)
    item(key = "profile_activity_tracking") {
        ProfileOverview(uiState, navigator, inset)
    }
    if (uiState.shelfContinueItems.isNotEmpty()) continueWatchingShelf(uiState, navigator)
    if (!uiState.webDavHasConflict) accountOverview(uiState, navigator, inset)
}

private fun LazyListScope.accountOverview(state: ProfileUiState, navigator: LibraryNavigator, modifier: Modifier) {
    item(key = "profile_account_sync_overview") {
        ProfileAccountSyncOverviewCard(state, navigator, modifier)
    }
}

@Composable
private fun ProfileOverview(state: ProfileUiState, navigator: LibraryNavigator, modifier: Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val spacing = Arrangement.spacedBy(RavenSpacing.Section)
        if (maxWidth >= 568.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            Row(horizontalArrangement = spacing) {
                ProfileResume(state.heroItem, navigator, Modifier.weight(1.2f))
                ActivityLinks(navigator, Modifier.weight(1f), state)
            }
        } else {
            Column(verticalArrangement = spacing) {
                ProfileResume(state.heroItem, navigator, Modifier.fillMaxWidth())
                ActivityLinks(navigator, Modifier.fillMaxWidth(), state)
            }
        }
    }
}

@Composable
private fun ProfileResume(hero: ProfileHeroItem?, navigator: LibraryNavigator, modifier: Modifier) {
    if (hero != null) {
        ProfileHeroFeatureCard(hero, { navigator.continueProfileHero(hero) }, modifier)
    } else {
        RavenGroupedSection(modifier) {
            RavenGroupedRow(
                title = "搜索作品",
                subtitle = "播放或阅读后，可以在这里继续上次的进度。",
                icon = RavenIcons.Outlined.Search,
                showChevron = true,
                onClick = { navigator.openSearch() },
            )
        }
    }
}
