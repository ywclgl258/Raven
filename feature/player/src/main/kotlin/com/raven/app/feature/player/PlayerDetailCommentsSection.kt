package com.raven.app.feature.player

import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.LocalCommentLikes
import com.raven.app.core.designsystem.component.LikeSelection
import com.raven.app.core.designsystem.component.RavenCommentLike
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.rememberLikeSelection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.DiscussionLayout
import com.raven.app.core.model.WorkSection
import com.raven.app.core.sitespi.DiscussionPager
import com.raven.app.core.sitespi.DiscussionState
import com.raven.app.core.sitespi.hasStableId
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

internal data class PlayerDiscussion(
    val rows: List<CommentItem>,
    val layout: DiscussionLayout,
    val expanded: Boolean,
    val toggle: () -> Unit,
    val page: DiscussionState?,
    val load: () -> Unit,
    val likes: LikeSelection?,
)

@Composable
internal fun rememberPlayerDiscussion(ui: PlayerUiState): PlayerDiscussion? {
    val layout = ui.local.workLayout
    if (!layout.shows(WorkSection.COMMENTS)) return null
    val url = ui.url
    val source = ui.local.commentSource?.takeUnless { ui.isOffline || url.isBlank() }
    if (ui.comments.isEmpty() && (source == null || ui.local.detail == null)) return null
    return key(ui.siteId, ui.mediaId, url, source) {
        var expanded by remember { mutableStateOf(false) }
        val pager = remember {
            source?.let { DiscussionPager(load = { offset -> it.loadComments(url, offset) }) }
        }
        val page = pager?.state?.collectAsStateWithLifecycle()?.value
        val scope = rememberCoroutineScope()
        LaunchedEffect(expanded, pager) {
            if (expanded && pager?.state?.value?.nextOffset == 0) pager.loadNext()
        }
        val rows = if (page == null || page.nextOffset == 0) ui.comments else page.comments
        val subject = page?.targets?.subjectId ?: "video/${ui.mediaId}"
        val local = if (expanded && ui.local.localCommentLikes && ui.siteId != null && ui.mediaId.isNotBlank()) {
            val store = koinInject<LocalCommentLikes>()
            val group = LocalCommentLikes.group(ui.siteId, false, subject)
            val context = LocalContext.current
            rememberLikeSelection(group, store::observe, store::toggle) {
                Toast.makeText(context, "本机喜欢读写失败，请稍后重试", Toast.LENGTH_SHORT).show()
            }
        } else null
        PlayerDiscussion(
            rows = remember(rows) { rows.distinctBy { it.id } },
            layout = layout.discussion,
            expanded = expanded,
            toggle = { expanded = !expanded },
            page = page,
            load = { scope.launch { pager?.loadNext() } },
            likes = local,
        )
    }
}

internal fun LazyListScope.playerDetailComments(
    discussion: PlayerDiscussion?,
    onSeekTo: (Long) -> Unit,
    maxDurationForLinks: Long?,
) {
    val feed = discussion ?: return
    item(key = "comments_section") {
        CommentCard {
            DiscussionHeader(feed)
            if (!feed.expanded) {
                feed.rows.take(feed.layout.previewCount).forEachIndexed { index, comment ->
                    if (index > 0 && feed.layout.dividers) RavenGroupedDivider()
                    PlayerCommentRow(comment, feed.layout, maxDurationForLinks, onSeekTo)
                }
            }
        }
    }
    if (!feed.expanded) return
    items(feed.rows, key = { "video-comment:${it.id}" }, contentType = { "video-comment" }) { comment ->
        CommentCard {
            PlayerCommentRow(comment, feed.layout, maxDurationForLinks, onSeekTo)
            val target = feed.page?.targets?.replyCounts?.containsKey(comment.id) ?: comment.hasStableId
            if (target && feed.likes != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    RavenCommentLike(feed.likes, comment.id)
                }
            }
        }
    }
    val page = feed.page ?: return
    if (page.nextOffset != null || feed.rows.isEmpty()) {
        item(key = "comments_more") { MoreComments(page, feed.load) }
    }
}

@Composable
private fun CommentCard(content: @Composable () -> Unit) {
    val reduced = LocalMotionReduced.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).ravenCardSurface()
            .animateContentSize(animationSpec = if (reduced) snap() else RavenMotion.interactiveSpringSpec())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun DiscussionHeader(feed: PlayerDiscussion) {
    val colors = LocalRavenColors.current
    val angle by animateFloatAsState(
        targetValue = if (feed.expanded) 180f else 0f,
        animationSpec = if (LocalMotionReduced.current) snap() else {
            tween(durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
        },
        label = "playerCommentsChevronRotation",
    )
    val count = feed.page?.total ?: feed.rows.size.takeIf { feed.page?.nextOffset == null }
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = feed.toggle).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = count?.let { "评论 ($it)" } ?: "评论", modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium.tabular(), color = colors.inkPrimary,
        )
        Text(
            text = if (feed.expanded) "收起" else "展开",
            style = MaterialTheme.typography.labelMedium, color = colors.inkSecondary,
        )
        Icon(
            imageVector = RavenIcons.Outlined.ExpandMore, contentDescription = null, tint = colors.inkSecondary,
            modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = angle },
        )
    }
}

@Composable
private fun MoreComments(page: DiscussionState, load: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        val message = when {
            page.loading -> "正在加载评论…"
            page.nextOffset == null -> "暂无评论"
            else -> page.error
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = LocalRavenColors.current.inkSecondary) }
        if (!page.loading && page.nextOffset != null) {
            RavenTextButton(text = if (page.error == null) "加载更多评论" else "重试", onClick = load)
        }
    }
}
