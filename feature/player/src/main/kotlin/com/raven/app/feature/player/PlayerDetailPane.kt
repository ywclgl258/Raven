package com.raven.app.feature.player

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.TimestampParser
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.ravenWorkSections
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RAVEN_TABULAR_FONT_FEATURE
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.WorkSection

/**
 * Clickable text rendering `HH:MM:SS` / `MM:SS` timestamps parsed by [TimestampParser] as direct
 * Raven Crimson seek links without using deprecated `ClickableText`.
 */
@Composable
fun TimestampText(
    text: String,
    maxDurationMs: Long?,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val annotated = rememberTimestampText(text, maxDurationMs, onSeekTo)

    Text(
        text = annotated,
        style = style,
        color = LocalRavenColors.current.inkSecondary,
        maxLines = maxLines,
        overflow = overflow,
        modifier = modifier,
    )
}

@Composable
internal fun rememberTimestampText(text: String, maxDurationMs: Long?, onSeekTo: (Long) -> Unit): AnnotatedString {
    val colors = LocalRavenColors.current
    val spans = remember(text, maxDurationMs) {
        TimestampParser.parseSpans(text, maxDurationMs?.takeIf { it > 0L })
    }

    val seek by rememberUpdatedState(onSeekTo)
    return remember(text, spans, colors.crimsonText) {
        buildAnnotatedString {
            var cursor = 0
            for (span in spans) {
                if (span.start > cursor) {
                    append(text.substring(cursor, span.start))
                }
                val link = LinkAnnotation.Clickable(
                    tag = "timestamp_${span.positionMs}",
                    styles = TextLinkStyles(
                        style = SpanStyle(
                            color = colors.crimsonText,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = RAVEN_TABULAR_FONT_FEATURE,
                        ),
                    ),
                    linkInteractionListener = { seek(span.positionMs) },
                )
                withLink(link) {
                    append(span.matchedText)
                }
                cursor = span.end
            }
            if (cursor < text.length) {
                append(text.substring(cursor))
            }
        }
    }
}

/**
 * Scrollable rich video detail pane shown below the player in portrait and alongside the player
 * on wide screens (`>= 840dp`, hidden in fullscreen and PiP).
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun PlayerDetailPane(
    uiState: PlayerUiState,
    compactRelatedList: Boolean,
    actions: PlayerDetailActions,
    onShareClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val listState = rememberLazyListState()
    LaunchedEffect(uiState.siteId, uiState.mediaId) {
        listState.scrollToItem(0)
    }
    val commentsExpandedState = remember(uiState.mediaId) { mutableStateOf(false) }
    val maxDurationForLinks = uiState.effectiveDurationMs.takeIf { it > 0L }
    val combinedTags = remember(uiState.tags, uiState.characters, uiState.categories) {
        (uiState.tags + uiState.characters + uiState.categories)
            .distinctBy { "${it.tag.namespace.lowercase()}:${it.tag.slug.lowercase()}" }
    }

    PlayerDetailList(modifier, listState) {
        playerDetailQueue(uiState, actions.queue.onConfirmQueueNext, actions.queue.onEndQueue, actions.queue.onOpenQueue)

        playerDetailMetadata(uiState, actions.metadata.onAuthorClick, colors)

        playerDetailActions(
            uiState = uiState,
            collection = actions.collection,
            onOpenDownloadSheet = actions.queue.onOpenDownloadSheet,
            onOpenAddBookmark = actions.queue.onOpenAddBookmark,
            onOpenExternalPlayers = actions.metadata.onOpenExternalPlayers,
            onShareClick = onShareClick,
        )

        ravenWorkSections(
            uiState.local.workLayout,
            WorkSection.DESCRIPTION to { playerDetailDescription(uiState, actions.metadata.onSeekTo, maxDurationForLinks) },
            WorkSection.TAGS to { playerDetailTags(actions.metadata.onTagClick, actions.metadata.onTagLongClick, colors, combinedTags) },
        )

        playerDetailBookmarks(
            uiState, actions.queue.onOpenAddBookmark, actions.bookmarks.onJumpBookmark,
            actions.bookmarks.onEditBookmark, actions.bookmarks.onDeleteBookmark, colors,
        )

        ravenWorkSections(
            uiState.local.workLayout,
            WorkSection.COMMENTS to {
                playerDetailComments(uiState, actions.metadata.onSeekTo, colors, motionReduced, maxDurationForLinks, commentsExpandedState)
            },
            WorkSection.RELATED to { playerDetailRelated(uiState, compactRelatedList, actions.bookmarks.onRelatedClick) },
        )
    }
}

@Composable
private fun PlayerDetailList(modifier: Modifier, listState: LazyListState, content: LazyListScope.() -> Unit) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(LocalRavenColors.current.canvas),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .testTag(PlayerTestTags.PLAYER_DETAIL_PANE),
            contentPadding = PaddingValues(bottom = RavenSpacing.PageBottom),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Section),
        ) {
            content()
        }

        RavenScrollToTopButton(
            listState = listState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 18.dp, bottom = 22.dp),
        )
    }
}
