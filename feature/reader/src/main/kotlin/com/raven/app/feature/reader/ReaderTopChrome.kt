package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenMorphToggleIcon
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.ravenLikeBurst
import com.raven.app.core.designsystem.component.rememberRavenLikeBurst
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion

internal fun readerChromeEnter(motionReduced: Boolean): EnterTransition =
    if (motionReduced) EnterTransition.None else fadeIn(tween(160, easing = RavenMotion.HarmonyDecelerationEasing))

internal fun readerChromeExit(motionReduced: Boolean): ExitTransition =
    if (motionReduced) ExitTransition.None else fadeOut(tween(120, easing = RavenMotion.HarmonyDecelerationEasing))

@Composable
internal fun ReaderTopBarActions(uiState: ReaderUiState, viewModel: ReaderViewModel, openWorkDetail: () -> Unit) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    if (uiState.detail != null) {
        RavenIconButton(
            onClick = openWorkDetail,
            modifier = Modifier.testTag(ReaderTestTags.READER_OPEN_DETAIL),
            contentDescription = "返回作品详情",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Info,
                contentDescription = null,
                tint = colors.inkPrimary,
            )
        }
        RavenIconButton(
            onClick = {
                feedback.perform(
                    if (uiState.isCurrentPageBookmarked) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.FAVORITE,
                )
                viewModel.toggleCurrentPageBookmark()
            },
            contentDescription = if (uiState.isCurrentPageBookmarked) "取消书签" else "添加书签",
        ) {
            RavenMorphToggleIcon(
                active = uiState.isCurrentPageBookmarked,
                activeGlyph = RavenMorphIcons.BookmarkFilled,
                inactiveGlyph = RavenMorphIcons.BookmarkOutline,
                activeTint = colors.crimson,
                inactiveTint = colors.inkPrimary,
                size = 24.dp,
                springPreset = MorphSpringPreset.SNAPPY,
                contentDescription = null,
            )
        }

        val favoriteBurst = rememberRavenLikeBurst()
        RavenIconButton(
            onClick = {
                if (!uiState.isCurrentPageImageFavorited) favoriteBurst?.play()
                feedback.perform(
                    if (uiState.isCurrentPageImageFavorited) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.FAVORITE,
                )
                viewModel.toggleCurrentPageImageFavorite()
            },
            contentDescription = if (uiState.isCurrentPageImageFavorited) "取消收藏单图" else "收藏单图",
        ) {
            RavenMorphToggleIcon(
                active = uiState.isCurrentPageImageFavorited,
                activeGlyph = RavenMorphIcons.HeartFilled,
                inactiveGlyph = RavenMorphIcons.HeartOutline,
                activeTint = colors.crimson,
                inactiveTint = colors.inkPrimary,
                size = 24.dp,
                springPreset = MorphSpringPreset.BOUNCY,
                modifier = Modifier.ravenLikeBurst(favoriteBurst, colors.crimson),
                contentDescription = null,
            )
        }
    }
}

@Composable
internal fun BoxScope.ReaderTopChrome(
    uiState: ReaderUiState,
    viewModel: ReaderViewModel,
    navigator: ReaderNavigator,
    openWorkDetail: () -> Unit,
    motionReduced: Boolean,
) {
    val colors = LocalRavenColors.current
    AnimatedVisibility(
        visible = uiState.chromeVisible,
        enter = readerChromeEnter(motionReduced),
        exit = readerChromeExit(motionReduced),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .testTag(ReaderTestTags.READER_TOP_BAR),
    ) {
        val subtitle = buildList {
            add(uiState.siteDisplayName)
            if (uiState.offlineOnly) add("离线")
            if (uiState.displayTotalPages > 0) {
                add(RavenFormatters.formatPageProgress(uiState.displayCurrentPage, uiState.displayTotalPages))
            }
        }.joinToString(" · ")

        RavenTopBar(
            title = uiState.displayTitle,
            subtitle = subtitle,
            frosted = true,
            navigationIcon = {
                RavenIconButton(onClick = navigator::navigateBack, contentDescription = "返回") {
                    Icon(
                        imageVector = RavenIcons.AutoMirrored.ArrowBack,
                        contentDescription = null,
                        tint = colors.inkPrimary,
                    )
                }
            },
            actions = {
                ReaderTopBarActions(uiState, viewModel, openWorkDetail)
            },
        )
    }
}
