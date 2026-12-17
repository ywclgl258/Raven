package com.raven.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.designsystem.component.LocalAccountAction
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AccountOutcome
import com.raven.app.core.sitespi.AccountReview
import com.raven.app.core.sitespi.AccountWriter
import com.raven.app.core.sitespi.SiteRegistry
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

@Composable
internal fun ProvideAccountActions(settings: AppSettings, content: @Composable () -> Unit) {
    val registry = koinInject<SiteRegistry>()
    val privacy = koinInject<SettingsDataStore>().privacy
    AccountActionHost(settings, registry, { privacy.isIncognitoForSiteAsync(it.value) }, content)
}

@Composable
internal fun AccountActionHost(
    settings: AppSettings,
    registry: SiteRegistry,
    incognito: suspend (SiteId) -> Boolean,
    content: @Composable () -> Unit,
) {
    val catalog by registry.catalog.collectAsState()
    val incognitoMode = settings.incognitoMode
    val incognitoSiteIds = settings.incognitoSiteIds
    val incognito: (String?) -> Boolean = { siteId ->
        incognitoMode || (siteId != null && siteId in incognitoSiteIds)
    }
    var selected by remember(catalog, incognitoMode, incognitoSiteIds) { mutableStateOf<MediaItem?>(null) }
    val launch = remember(catalog, incognitoMode, incognitoSiteIds) {
        val actions: (MediaItem) -> (() -> Unit)? = { item ->
            val plugin = registry.get(item.siteId)
            if (!incognito(item.siteId.value) && item.siteId !in catalog.signedOrigins &&
                plugin?.accountWriter?.accepts(item) == true && registry.builtIns.any { it === plugin }
            ) ({ selected = item }) else null
        }
        actions
    }
    CompositionLocalProvider(LocalAccountAction provides launch, content = content)
    val item = selected ?: return
    val plugin = registry.get(item.siteId) ?: return
    val writer = plugin.accountWriter ?: return
    key(item, writer) {
        AccountActionSheet(item, plugin.descriptor.displayName, writer, onDismiss = { selected = null }) {
            !incognito(item.siteId) && registry.catalog.value === catalog &&
                plugin.authProvider.currentAuthState().isAuthenticated
        }
    }
}

private sealed interface ReviewState {
    data object Reading : ReviewState
    data class Ready(val review: AccountReview, val index: Int? = null) : ReviewState
    data object Sending : ReviewState
    data class Notice(val text: String) : ReviewState
}

private val messages = mapOf(
    AccountOutcome.VERIFIED to "已重新核对，原站当前状态与所选一致。",
    AccountOutcome.ALREADY_SET to "原站已经是所选状态，无需提交。",
    AccountOutcome.CHANGED to "原站状态有变，请重新核对。",
    AccountOutcome.BUSY to "该站有操作正在提交，请稍后核对。",
    AccountOutcome.UNVERIFIED to "未能确认结果。请重新核对原站状态，避免重复提交。",
)

private suspend fun reviewResult(block: suspend () -> ReviewState): ReviewState = try {
    withContext(Dispatchers.IO) { block() }
} catch (_: SiteException.AuthRequired) {
    ReviewState.Notice("请先在站点设置中登录原站账号。")
} catch (_: SiteException.Cancelled) {
    ReviewState.Notice("账号、站点或浏览模式已改变，请关闭后重新打开。")
} catch (_: SiteException) {
    ReviewState.Notice("无法核实原站状态，请稍后重新核对。")
} catch (_: IOException) {
    ReviewState.Notice("连接中断，请重新核对原站状态。")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountActionSheet(
    item: MediaItem,
    siteName: String,
    writer: AccountWriter,
    onDismiss: () -> Unit,
    allowed: suspend () -> Boolean,
) {
    var state by remember { mutableStateOf<ReviewState>(ReviewState.Reading) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(writer) {
        val epoch = writer.sessionChanges.first()
        writer.sessionChanges.first { it != epoch }
        onDismiss()
    }
    LaunchedEffect(state == ReviewState.Reading) {
        if (state == ReviewState.Reading) state = reviewResult { ReviewState.Ready(writer.open(item, allowed)) }
    }
    RavenBottomSheet(onDismissRequest = onDismiss, title = "原站账号操作 · $siteName", subtitle = item.title) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
        ) {
            when (val screen = state) {
                ReviewState.Reading -> Text("正在读取原站状态…")
                ReviewState.Sending -> Text("正在提交并核对结果，请勿重复操作。")
                is ReviewState.Notice -> {
                    Text(screen.text)
                    RavenSecondaryButton("重新核对", { state = ReviewState.Reading }, Modifier.fillMaxWidth())
                }
                is ReviewState.Ready -> ReviewChoices(
                    screen, onSelect = { state = screen.copy(index = it) },
                    onConfirm = { index ->
                        if (state == screen) {
                            state = ReviewState.Sending
                            scope.launch {
                                state = reviewResult {
                                    ReviewState.Notice(messages.getValue(screen.review.confirm(index)))
                                }
                            }
                        }
                    },
                )
            }
            RavenSecondaryButton("关闭", onDismiss, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ReviewChoices(screen: ReviewState.Ready, onSelect: (Int?) -> Unit, onConfirm: (Int) -> Unit) {
    val review = screen.review
    val index = screen.index
    Text("${review.username.ifBlank { "当前登录账号" }} · ${review.status}")
    if (index == null) {
        review.choices.forEachIndexed { i, label ->
            RavenSecondaryButton(label, { onSelect(i) }, Modifier.fillMaxWidth(), maxLines = 2)
        }
    } else {
        Text("将更改原站账号中的记录，本地收藏和播放历史保持不变。")
        RavenPrimaryButton("确认${review.choices[index]}", { onConfirm(index) }, Modifier.fillMaxWidth(), maxLines = 2)
        RavenSecondaryButton("返回选择", { onSelect(null) }, Modifier.fillMaxWidth())
    }
}
