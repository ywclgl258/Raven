package com.raven.app.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.designsystem.icon.RavenIcons
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

data class LikeSelection(val ids: Set<String>?, val toggle: (String) -> Unit)

@Composable
fun rememberLikeSelection(
    group: String,
    observe: (String) -> Flow<Set<String>>,
    toggle: suspend (String, String) -> Unit,
    onError: () -> Unit,
): LikeSelection = key(group) {
    val scope = rememberCoroutineScope()
    val report by rememberUpdatedState(onError)
    val flow = remember(observe, group) {
        observe(group).catch { error ->
            if (error !is IOException) throw error
            RavenLog.w("LocalCommentLikes", "Cannot read saved likes")
            report()
        }
    }
    val ids by flow.collectAsStateWithLifecycle(initialValue = null)
    LikeSelection(ids) { id ->
        scope.launch {
            try {
                toggle(group, id)
            } catch (error: IOException) {
                RavenLog.w("LocalCommentLikes", "Cannot save like")
                report()
            }
        }
    }
}

@Composable
fun RavenCommentLike(local: LikeSelection, id: String) {
    val marked = local.ids?.contains(id) == true
    RavenTextButton(
        text = if (marked) "本机已喜欢" else "本机喜欢",
        enabled = local.ids != null,
        accent = marked, size = RavenButtonSize.Small,
        leadingIcon = if (marked) RavenIcons.Filled.Favorite else RavenIcons.Outlined.FavoriteBorder,
        onClick = { local.toggle(id) },
    )
}
