package com.raven.app.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenBottomSheetStyle
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.DiscussionLayout
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.model.WorkSection
import com.raven.app.core.sitespi.CommentInteractions
import com.raven.app.core.sitespi.CommentTargets
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.WorkReplySource
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal typealias LoadWorkComments = suspend (Int) -> WorkCommentPage

internal data class ReaderWork(
    val layout: WorkLayout = WorkLayout.Default,
    val loadComments: LoadWorkComments? = null,
    val chapterComments: WorkCommentSource? = null,
    val workUrl: String = "",
    val interactions: CommentInteractions? = null,
    val siteId: SiteId? = null,
) {
    val hasChapterPreview get() = hasReaderComments && chapterComments != null && layout.discussion.previewCount > 0
    val detailComments get() = loadComments?.takeIf { layout.shows(WorkSection.COMMENTS) }
    val hasReaderComments get() = (chapterComments != null || loadComments != null) &&
        layout.reader?.contains(ReaderSection.COMMENTS) != false
}

internal fun SitePlugin?.readerWork(
    scope: CoroutineScope,
    url: String,
    dispatchers: AppDispatchers,
    offlineOnly: Boolean = false,
): StateFlow<ReaderWork> = flow {
    if (this@readerWork == null || offlineOnly || url.isBlank()) return@flow
    val features = workFeatures()
    fun WorkCommentSource.onIo() = WorkCommentSource { target, offset ->
        withContext(dispatchers.io) { loadComments(target, offset) }
    }
    val load: LoadWorkComments? = features.comments?.onIo()?.let { source ->
        { offset -> source.loadComments(url, offset) }
    }
    val interactions = features.interactions?.let { actions ->
        val replies = actions.replies?.let { source ->
            WorkReplySource { target, parent, offset ->
                withContext(dispatchers.io) { source.loadReplies(target, parent, offset) }
            }
        }
        CommentInteractions(actions.work, actions.chapter, actions.options, replies) { command ->
            withContext(dispatchers.io) { actions.submit(command) }
        }
    }
    emit(ReaderWork(features.layout, load, features.chapterComments?.onIo(), url, interactions, id))
}.flowOn(dispatchers.io).stateIn(scope, SharingStarted.Eagerly, ReaderWork())

@Composable
internal fun WorkCommentsAction(
    work: ReaderWork,
    label: String = stringResource(R.string.reader_comments),
    modifier: Modifier = Modifier,
) {
    val load = work.detailComments ?: return
    var visible by rememberSaveable { mutableStateOf(false) }
    RavenTextButton(text = label, modifier = modifier, onClick = { visible = true })
    if (visible) key(load) { WorkCommentsSheet(work, load, null, work.workUrl) { visible = false } }
}

@Composable
internal fun ReaderDiscussionSheet(
    work: ReaderWork,
    chapterUrl: String,
    chapterTitle: String,
    preview: WorkCommentPage? = null,
    onDismiss: () -> Unit,
) {
    val source = work.chapterComments
    val load: LoadWorkComments? = remember(work, chapterUrl) {
        if (source == null) work.loadComments else { offset -> source.loadComments(chapterUrl, offset) }
    }
    if (load == null || !work.hasReaderComments) return
    val url = if (source == null) work.workUrl else chapterUrl
    key(load, url) { WorkCommentsSheet(work, load, chapterTitle.takeIf { source != null }, url, preview, onDismiss) }
}

private data class DiscussionState(
    val comments: List<CommentItem> = emptyList(),
    val nextOffset: Int? = 0,
    val total: Int? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val targets: CommentTargets? = null,
) {
    fun append(page: WorkCommentPage, offset: Int): DiscussionState {
        val merged = (comments + page.comments).distinctBy { it.id }
        val duplicate = page.comments.isNotEmpty() && merged.size == comments.size
        val metadata = if (targets == null) page.targets else {
            val more = requireNotNull(page.targets)
            require(targets.subjectId == more.subjectId)
            CommentTargets(targets.subjectId, targets.replyCounts + more.replyCounts)
        }
        return DiscussionState(
            merged, page.nextOffset?.takeIf { it > offset && !duplicate }, page.total ?: total, targets = metadata,
        )
    }
}

private class DiscussionPager(private val load: LoadWorkComments, preview: WorkCommentPage?) {
    var state by mutableStateOf(preview?.let { DiscussionState().append(it, 0) } ?: DiscussionState())
        private set

    fun publishedReply(parent: String) {
        val targets = state.targets ?: return
        val counts = targets.replyCounts
        val count = counts[parent] ?: return
        if (count == Int.MAX_VALUE) return
        state = state.copy(targets = targets.copy(replyCounts = counts + (parent to count + 1)))
    }

    suspend fun loadNext(refresh: Boolean = false) {
        val offset = if (refresh) 0 else state.nextOffset ?: return
        if (state.loading) return
        state = state.copy(loading = true, error = null)
        val result = try {
            suspendRunCatching { (if (refresh) DiscussionState() else state).append(load(offset), offset) }
        } catch (cancelled: CancellationException) {
            state = state.copy(loading = false)
            throw cancelled
        }
        state = result.fold(
            onSuccess = { it },
            onFailure = { failure ->
                val message = when (failure) {
                    is SiteException.AuthRequired -> "登录后可查看评论"
                    is SiteException.RateLimited -> "请求过于频繁，请稍后再试"
                    else -> "评论加载失败，请稍后重试"
                }
                state.copy(loading = false, error = message, nextOffset = offset)
            },
        )
    }
}

@Composable
private fun rememberDiscussion(
    load: LoadWorkComments,
    preview: WorkCommentPage? = null,
    collapsed: Boolean = false,
): DiscussionPager {
    val pager = remember(load, preview) { DiscussionPager(load, preview) }
    if (!collapsed && preview == null) {
        LaunchedEffect(pager) { if (pager.state.nextOffset == 0) pager.loadNext() }
    }
    return pager
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkCommentsSheet(
    work: ReaderWork,
    load: LoadWorkComments,
    chapterTitle: String?,
    url: String,
    preview: WorkCommentPage? = null,
    onDismiss: () -> Unit,
) {
    val root = rememberDiscussion(load, preview)
    val rootScroll = rememberLazyListState()
    val layout = work.layout.discussion
    val chapter = chapterTitle != null
    val composer = rememberCommentComposer(work, url, chapter)
    val subjectId = root.state.targets?.subjectId
    val local = rememberLocalLikes(work.siteId, subjectId, chapter, composer)
    val thread = composer?.thread
    val replies = composer?.replies
    val pager = if (thread != null && replies != null) {
        val fetch = remember<LoadWorkComments>(replies, url, thread.id, subjectId) {
            { offset ->
                replies.loadReplies(url, thread.id, offset).also {
                    require(subjectId == null || it.targets?.subjectId == subjectId)
                }
            }
        }
        rememberDiscussion(fetch)
    } else root
    val scroll = if (thread == null) rootScroll else rememberLazyListState()
    val state = pager.state
    val editorBlocked = state.loading || (state.error != null && state.comments.isEmpty())
    val title = when {
        thread != null -> "评论回复"
        chapter -> stringResource(R.string.reader_chapter_comments)
        else -> "作品评论"
    }
    val dismiss = { if (thread == null) onDismiss() else composer.openThread(null) }
    val total = state.total?.let { stringResource(R.string.reader_comment_count, it) }
    val subtitle = listOfNotNull(chapterTitle?.takeIf(String::isNotBlank), total).joinToString(" · ")
    RavenBottomSheet(
        title = title,
        subtitle = subtitle.takeIf(String::isNotBlank),
        style = RavenBottomSheetStyle(opaque = true),
        onDismissRequest = dismiss,
        trailingAction = { RavenTextButton(text = if (thread == null) "关闭" else "返回评论", onClick = dismiss) },
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.78f)) {
            DiscussionList(pager, composer, chapter, layout, local, scroll, Modifier.fillMaxWidth().weight(1f))
            if (composer != null) CommentEditor(composer, editorBlocked, subjectId) {
                val parent = composer.thread
                if (parent != null) root.publishedReply(parent.id)
                if (thread != null || parent == null) {
                    pager.loadNext(refresh = true)
                    scroll.scrollToItem(0)
                }
            }
        }
    }
}

@Composable
private fun DiscussionList(
    pager: DiscussionPager,
    composer: CommentComposer?,
    chapter: Boolean,
    layout: DiscussionLayout,
    local: LikeSelection?,
    scroll: LazyListState,
    modifier: Modifier,
) {
    val state = pager.state
    val scope = rememberCoroutineScope()
    LazyColumn(modifier, state = scroll) {
        composer?.thread?.let { parent ->
            item(contentType = "parent") {
                WorkCommentRow(parent, layout)
                RavenGroupedDivider()
            }
        }
        itemsIndexed(
            state.comments, key = { _, comment -> comment.id }, contentType = { _, _ -> "comment" },
        ) { index, comment ->
            if (index > 0 && layout.dividers) RavenGroupedDivider()
            WorkCommentRow(comment, layout)
            val count = state.targets?.replyCounts?.get(comment.id)
            if (composer != null && (count != null || state.targets == null)) {
                CommentRowActions(composer, comment, state.loading, count ?: 0, local) {
                    scope.launch { composer.submit(like = comment, subjectId = state.targets?.subjectId) }
                }
            }
        }
        item(contentType = "footer") {
            DiscussionFooter(state, chapter) {
                scope.launch { pager.loadNext(refresh = state.nextOffset == 0) }
            }
        }
    }
}

@Composable
private fun DiscussionFooter(state: DiscussionState, chapter: Boolean, onNext: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
    ) {
        if (state.loading || (state.nextOffset == 0 && state.error == null)) {
            RavenCircularProgress()
            return@Column
        }
        val empty = if (chapter) stringResource(R.string.reader_chapter_comments_empty) else "暂无评论"
        val message = state.error ?: empty.takeIf { state.comments.isEmpty() && state.nextOffset == null }
        if (message != null) {
            Text(message, style = MaterialTheme.typography.bodyMedium, color = LocalRavenColors.current.inkSecondary)
        }
        if (state.nextOffset != null) {
            RavenTextButton(text = if (state.error == null) "加载更多评论" else "重试", onClick = onNext)
        }
    }
}

@Composable
internal fun ChapterDiscussionPreview(
    entry: StripFeedEntry.Discussion,
    work: ReaderWork,
    onMore: (ReaderSheet.Comments) -> Unit,
) {
    val colors = LocalRavenColors.current
    val source = work.chapterComments ?: return
    val layout = work.layout.discussion
    if (!work.hasChapterPreview) return
    var collapsed by rememberSaveable(entry.url, layout.collapsed) { mutableStateOf(layout.collapsed) }
    val load = remember<LoadWorkComments>(source, entry.url) { { offset -> source.loadComments(entry.url, offset) } }
    val pager = rememberDiscussion(load, collapsed = collapsed)
    val state = pager.state
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().background(colors.surface1).padding(vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.reader_chapter_comments),
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkPrimary,
            )
            Text(
                text = state.total?.let { " · $it" }.orEmpty(),
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkSecondary,
                modifier = Modifier.weight(1f),
            )
            RavenTextButton(
                text = stringResource(if (collapsed) R.string.reader_show_comments else R.string.reader_hide_comments),
                onClick = { collapsed = !collapsed },
            )
        }
        if (collapsed) return@Column
        if (state.comments.isEmpty()) {
            DiscussionFooter(state, chapter = true) { scope.launch { pager.loadNext() } }
            if (state.nextOffset != null) return@Column
        }
        val hasMore = state.comments.size > layout.previewCount || state.nextOffset != null ||
            !work.interactions?.chapter.isNullOrEmpty() || work.interactions?.options?.localLikes == true
        state.comments.take(layout.previewCount).forEach { comment ->
            WorkCommentRow(comment, layout, maxLines = if (hasMore) layout.previewLines else Int.MAX_VALUE)
        }
        if (!hasMore) return@Column
        RavenTextButton(
            text = stringResource(R.string.reader_more_comments),
            onClick = {
                val page = WorkCommentPage(state.comments, state.nextOffset, state.total, state.targets)
                onMore(ReaderSheet.Comments(entry.url, entry.title, page))
            },
            modifier = Modifier.fillMaxWidth(),
            accent = false,
        )
    }
}
