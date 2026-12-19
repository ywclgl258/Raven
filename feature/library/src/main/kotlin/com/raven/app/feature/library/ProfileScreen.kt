package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenCollapsingLargeTitleTopBar
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenLargeTitleHeader
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect
import com.raven.app.core.designsystem.component.rememberRavenLargeTitleCollapseFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenGlassBackdropHost
import com.raven.app.core.designsystem.theme.RavenSpacing
import org.koin.androidx.compose.koinViewModel

/**
 * 「我的」 Personal Consumption & Activity Hub (`ProfileScreen`).
 */
@Composable
fun ProfileScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    viewModel: ProfileViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ProfileScreenContent(
        uiState = uiState,
        navigator = navigator,
        modifier = modifier,
    )
}

@Composable
fun ProfileScreenContent(
    uiState: ProfileUiState,
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val listState = rememberLazyListState()
    RavenReselectScrollEffect(listState)
    val collapseFractionState = rememberRavenLargeTitleCollapseFraction(listState)
    val readCollapseFraction: () -> Float = remember(collapseFractionState) { { collapseFractionState.value } }
    val profileSubtitle = if (uiState.isIncognito) "无痕模式" else null

    RavenGlassBackdropHost(
        modifier = modifier
            .fillMaxSize()
            .testTag("profile_screen"),
        content = {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("profile_list"),
                contentPadding = PaddingValues(bottom = RavenSpacing.PageBottom + 72.dp),
                verticalArrangement = Arrangement.spacedBy(RavenSpacing.Section),
            ) {
                item(key = "profile_large_title") {
                    RavenLargeTitleHeader(
                        title = "我的",
                        subtitle = profileSubtitle,
                        collapseFractionProvider = readCollapseFraction,
                    )
                }

                profileActivityItems(uiState, navigator)
            }
        },
        overlay = {
            RavenCollapsingLargeTitleTopBar(
                title = "我的",
                subtitle = profileSubtitle,
                collapseFractionProvider = readCollapseFraction,
                ambientTint = if (uiState.isIncognito) null else colors.crimson,
                ambientGlowAlpha = 0.10f,
                actions = {
                    RavenIconButton(
                        onClick = navigator::openSettings,
                        modifier = Modifier.testTag("profile_settings_button"),
                        contentDescription = "设置",
                    ) {
                        Icon(
                            imageVector = RavenIcons.Outlined.Settings,
                            contentDescription = null,
                            tint = colors.inkPrimary,
                        )
                    }
                },
                modifier = Modifier.align(Alignment.TopCenter),
            )
        },
    )
}

internal fun LibraryNavigator.continueProfileHero(hero: ProfileHeroItem) {
    when {
        hero.kind.isAudio -> openAudioWork(
            siteId = hero.siteId,
            mediaId = hero.mediaId,
            url = hero.url,
            title = hero.title,
            coverUrl = hero.coverUrl,
        )
        hero.kind.isVideo -> openVideo(
            siteId = hero.siteId,
            mediaId = hero.mediaId,
            url = hero.url,
            title = hero.title,
            coverUrl = hero.coverUrl,
            offlineOnly = hero.siteId.isLocal,
        )
        else -> openReadingResume(hero.toResumeRecord())
    }
}

/**
 * Initial-load shimmer matching the hero, status banner, shelf, and grouped-row geometry so the
 * screen never flashes zero counts or empty-state copy before repositories hydrate.
 */
