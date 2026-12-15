package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBackAction
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenMorphToggleIcon
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopBarStyle
import com.raven.app.core.designsystem.component.ravenLikeBurst
import com.raven.app.core.designsystem.component.rememberRavenLikeBurst
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.ReaderTopAction

@Composable
internal fun ReaderTopBarActions(
    uiState: ReaderUiState,
    actions: ReaderScreenActions,
    openWorkDetail: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    if (uiState.detail == null) return
    ReaderTopActions(
        actions.work.collectAsStateWithLifecycle().value.layout.menu.top,
        ReaderTopAction.DETAIL to {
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
        },
        ReaderTopAction.BOOKMARK to {
            RavenIconButton(
                onClick = {
                    feedback.perform(
                        if (uiState.isCurrentPageBookmarked) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.FAVORITE,
                    )
                    actions.panelActions.toggleCurrentPageBookmark()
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
        },
        ReaderTopAction.FAVORITE to {
            val favoriteBurst = rememberRavenLikeBurst()
            RavenIconButton(
                onClick = {
                    actions.panelActions.toggleCurrentPageImageFavorite { added ->
                        if (added) favoriteBurst?.play()
                        feedback.perform(if (added) RavenFeedbackEffect.FAVORITE else RavenFeedbackEffect.TOGGLE_OFF)
                    }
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
        },
    )
}

@Composable
internal fun ReaderTopActions(
    order: List<ReaderTopAction>?,
    vararg actions: Pair<ReaderTopAction, @Composable () -> Unit>,
    required: Set<ReaderTopAction> = emptySet(),
) {
    val available = actions.toMap()
    val selected = order?.let { it.toSet() + required } ?: available.keys
    selected.forEach { id -> key(id) { available[id]?.invoke() } }
}

@Composable
internal fun BoxScope.ReaderTopChrome(
    uiState: ReaderUiState,
    navigator: ReaderNavigator,
    actions: ReaderScreenActions,
    openWorkDetail: () -> Unit,
    motionReduced: Boolean,
) {
    val colors = LocalRavenColors.current
    AnimatedVisibility(
        visible = uiState.chromeVisible,
        enter = RavenMotion.mediaChromeEnter(motionReduced),
        exit = RavenMotion.mediaChromeExit(motionReduced),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .testTag(ReaderTestTags.READER_TOP_BAR),
    ) {
        val subtitle = buildList {
            if (uiState.displayTotalPages > 0) {
                val pages = RavenFormatters.formatPageProgress(uiState.displayCurrentPage, uiState.displayTotalPages)
                add(pages)
            }
            if (uiState.offlineOnly) add("离线")
            if (uiState.siteDisplayName.isNotBlank() && uiState.siteDisplayName != uiState.displayTitle) {
                add(uiState.siteDisplayName)
            }
        }.joinToString(" · ")

        RavenTopBar(
            title = uiState.displayTitle,
            subtitle = subtitle,
            style = RavenTopBarStyle(frosted = true),
            navigationIcon = {
                RavenBackAction(onClick = navigator::navigateBack)
            },
            actions = {
                ReaderTopBarActions(uiState, actions, openWorkDetail)
            },
        )
    }
}
