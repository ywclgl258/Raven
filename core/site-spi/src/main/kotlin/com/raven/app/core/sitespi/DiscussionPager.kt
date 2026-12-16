package com.raven.app.core.sitespi

import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.SiteException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DiscussionState(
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

class DiscussionPager(private val load: suspend (Int) -> WorkCommentPage, preview: WorkCommentPage? = null) {
    private val current = MutableStateFlow(preview?.let { DiscussionState().append(it, 0) } ?: DiscussionState())
    val state = current.asStateFlow()

    fun publishedReply(parent: String) {
        val state = current.value
        val targets = state.targets ?: return
        val counts = targets.replyCounts
        val count = counts[parent] ?: return
        if (count == Int.MAX_VALUE) return
        current.value = state.copy(targets = targets.copy(replyCounts = counts + (parent to count + 1)))
    }

    suspend fun loadNext(refresh: Boolean = false) {
        val state = current.value
        val offset = if (refresh) 0 else state.nextOffset ?: return
        if (state.loading || !current.compareAndSet(state, state.copy(loading = true, error = null))) return
        val result = try {
            suspendRunCatching { (if (refresh) DiscussionState() else state).append(load(offset), offset) }
        } catch (cancelled: CancellationException) {
            current.value = state
            throw cancelled
        }
        current.value = result.fold(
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
