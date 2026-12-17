package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.LikeSelection
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCommentLike
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextField
import com.raven.app.core.designsystem.component.RavenTextFieldOptions
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.CommentAction
import com.raven.app.core.sitespi.CommentCommand
import com.raven.app.core.sitespi.CommentInteractions
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.launch

internal class CommentComposer(
    private val url: String,
    private val chapter: Boolean,
    private val actions: CommentInteractions,
) {
    val supported = actions.supported(chapter)
    val options = actions.options
    val replies = actions.replies.takeUnless { chapter }
    var thread by mutableStateOf<CommentItem?>(null)
        private set
    var draft by mutableStateOf("")
        private set
    var reply by mutableStateOf<CommentItem?>(null)
        private set
    var sending by mutableStateOf(false)
        private set
    var liked by mutableStateOf(emptySet<String>())
        private set
    var message by mutableStateOf<String?>(null)
        private set

    fun edit(value: String) {
        if (!sending && value.length <= CommentCommand.MAX_TEXT) {
            draft = value
            message = null
        }
    }

    fun localError() {
        message = "本机喜欢读写失败，请稍后重试"
    }

    fun openThread(root: CommentItem?) {
        if (sending || replies == null) return
        thread = root
        select(root)
    }

    fun select(target: CommentItem?) {
        if (sending) return
        reply = target ?: thread
        message = null
    }

    private fun failureMessage(error: Throwable) = when (error) {
        is SiteException.AuthRequired -> "请先登录后再操作"
        is SiteException.RateLimited -> "操作过于频繁，请稍后再试"
        else -> "未确认操作结果，请重新打开评论核对"
    }

    suspend fun submit(
        like: CommentItem? = null,
        subjectId: String? = null,
        onPublished: suspend () -> Unit = {},
    ) {
        if (sending || (like != null && like.id in liked)) return
        val action = when {
            like != null -> CommentAction.LIKE
            reply != null -> CommentAction.REPLY
            else -> CommentAction.POST
        }
        val body = if (like == null) draft.trim() else ""
        if (action !in supported || (like == null && body.isEmpty())) return
        if (like == null && !options.accepts(body)) {
            message = "请输入 ${options.minLength}–${options.maxLength} 个字"
            return
        }
        sending = true
        message = null
        try {
            val error = suspendRunCatching {
                actions.submit(CommentCommand(url, chapter, action, (like ?: reply)?.id, body, subjectId))
            }.exceptionOrNull()
            if (error != null) {
                message = failureMessage(error)
            } else if (like != null) {
                liked += like.id
            } else {
                draft = ""
                if (replies != null && thread == null) thread = reply
                reply = thread
                message = "已发送"
                onPublished()
            }
        } finally {
            sending = false
        }
    }
}

@Composable
internal fun rememberCommentComposer(work: ReaderWork, url: String, chapter: Boolean): CommentComposer? {
    val actions = work.interactions ?: return null
    if (url.isBlank() || actions.supported(chapter).isEmpty() && !actions.options.localLikes) return null
    return remember(actions, url, chapter) { CommentComposer(url, chapter, actions) }
}

@Composable
internal fun CommentRowActions(
    composer: CommentComposer,
    comment: CommentItem,
    loading: Boolean,
    replyCount: Int,
    local: LikeSelection?,
    onLike: () -> Unit,
) {
    val enabled = !loading && !composer.sending
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
        if (composer.replies != null && composer.thread == null && replyCount > 0) {
            RavenTextButton(
                text = "$replyCount 条回复", enabled = enabled, onClick = { composer.openThread(comment) },
                size = RavenButtonSize.Small, accent = false,
            )
        }
        if (local != null) RavenCommentLike(local, comment.id)
        if (!composer.options.localLikes && CommentAction.LIKE in composer.supported) {
            val liked = comment.id in composer.liked
            RavenTextButton(
                text = if (liked) "已赞" else "点赞",
                enabled = enabled && !liked,
                onClick = onLike,
            )
        }
        if (CommentAction.REPLY in composer.supported) {
            RavenTextButton(
                text = "回复", enabled = enabled, size = RavenButtonSize.Small, onClick = { composer.select(comment) },
            )
        }
    }
}

@Composable
internal fun CommentEditor(
    composer: CommentComposer,
    loading: Boolean,
    subjectId: String?,
    onPublished: suspend () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val target = composer.reply
    val colors = LocalRavenColors.current
    val hideIme = { focusManager.clearFocus(); keyboardController?.hide() }
    Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 12.dp)) {
        composer.message?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = colors.inkSecondary) }
        if (target == null && CommentAction.POST !in composer.supported) return@Column
        if (target != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "回复 ${target.author.ifBlank { "匿名" }}", style = MaterialTheme.typography.labelLarge,
                    color = colors.inkSecondary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (target != composer.thread) {
                    RavenTextButton(
                        text = "取消回复",
                        enabled = !composer.sending,
                        onClick = {
                            hideIme()
                            composer.select(null)
                        },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RavenTextField(
                value = composer.draft,
                onValueChange = composer::edit,
                modifier = Modifier.weight(1f),
                options = RavenTextFieldOptions(
                    enabled = !composer.sending, maxLines = 3,
                    placeholder = { Text(if (target == null) "写下评论" else "写下回复") },
                ),
            )
            val body = composer.draft.trim()
            val options = composer.options
            if (body.isNotEmpty() && options.maxLength < CommentCommand.MAX_TEXT) {
                Text(
                    "${body.codePointCount(0, body.length)}/${options.maxLength}",
                    style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary,
                )
            }
            RavenTextButton(
                text = "发送",
                enabled = !loading && !composer.sending && body.isNotEmpty(),
                onClick = {
                    hideIme()
                    scope.launch { composer.submit(subjectId = subjectId, onPublished = onPublished) }
                },
            )
        }
    }
}
