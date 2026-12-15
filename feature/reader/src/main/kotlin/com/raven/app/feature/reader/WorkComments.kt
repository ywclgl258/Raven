package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.model.WorkSection
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.suspendRunCatching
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
) {
    val detailComments get() = loadComments?.takeIf { layout.shows(WorkSection.COMMENTS) }
}

internal fun SitePlugin?.readerWork(
    scope: CoroutineScope,
    url: String,
    dispatchers: AppDispatchers,
    offlineOnly: Boolean = false,
): StateFlow<ReaderWork> = flow {
    if (this@readerWork == null || offlineOnly || url.isBlank()) return@flow
    val features = workFeatures()
    val load: LoadWorkComments? = features.comments?.let { source ->
        { offset -> withContext(dispatchers.io) { source.loadComments(url, offset) } }
    }
    emit(ReaderWork(features.layout, load))
}.flowOn(dispatchers.io).stateIn(scope, SharingStarted.Eagerly, ReaderWork())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkCommentsAction(load: LoadWorkComments?) {
    if (load == null) return
    var visible by rememberSaveable { mutableStateOf(false) }
    RavenTextButton(text = "评论", onClick = { visible = true })
    if (visible) {
        RavenBottomSheet(
            title = "作品评论",
            style = RavenBottomSheetStyle(opaque = true),
            onDismissRequest = { visible = false },
            trailingAction = { RavenTextButton(text = "关闭", onClick = { visible = false }) },
        ) {
            WorkCommentList(load, modifier = Modifier.fillMaxHeight(0.78f))
        }
    }
}

private data class DiscussionState(
    val comments: List<CommentItem> = emptyList(),
    val nextOffset: Int? = 0,
    val loading: Boolean = false,
    val error: String? = null,
) {
    fun append(page: WorkCommentPage, offset: Int): DiscussionState {
        val merged = (comments + page.comments).distinctBy { it.id }
        val duplicate = page.comments.isNotEmpty() && merged.size == comments.size
        return DiscussionState(merged, page.nextOffset?.takeIf { it > offset && !duplicate })
    }
}

@Composable
internal fun WorkCommentList(load: LoadWorkComments, modifier: Modifier = Modifier) {
    var state by remember(load) { mutableStateOf(DiscussionState()) }
    val scope = rememberCoroutineScope()
    suspend fun loadNext() {
        val offset = state.nextOffset ?: return
        if (state.loading) return
        state = state.copy(loading = true, error = null)
        state = suspendRunCatching { load(offset) }.fold(
            onSuccess = { state.append(it, offset) },
            onFailure = { failure ->
                val message = when (failure) {
                    is SiteException.AuthRequired -> "登录后可查看评论"
                    is SiteException.RateLimited -> "请求过于频繁，请稍后再试"
                    else -> "评论加载失败，请稍后重试"
                }
                state.copy(loading = false, error = message)
            },
        )
    }
    LaunchedEffect(load) { loadNext() }
    LazyColumn(modifier.fillMaxWidth()) {
        itemsIndexed(state.comments, key = { _, comment -> comment.id }) { index, comment ->
            if (index > 0) RavenGroupedDivider()
            WorkCommentRow(comment)
        }
        item {
            DiscussionFooter(state) { scope.launch { loadNext() } }
        }
    }
}

@Composable
private fun DiscussionFooter(state: DiscussionState, onNext: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
    ) {
        if (state.loading) {
            RavenCircularProgress()
            return@Column
        }
        val message = state.error ?: "暂无评论".takeIf { state.comments.isEmpty() && state.nextOffset == null }
        if (message != null) {
            Text(message, style = MaterialTheme.typography.bodyMedium, color = LocalRavenColors.current.inkSecondary)
        }
        if (state.nextOffset != null) {
            RavenTextButton(text = if (state.error == null) "加载更多评论" else "重试", onClick = onNext)
        }
    }
}
