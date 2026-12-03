package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSegmentedTabs
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.state.enumStateSaver
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteId
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/** 「订阅与更新」双分栏：更新收件箱 / 订阅与追更。路由别名分别直达对应分栏。 */
public enum class SubscriptionsUpdatesPane(val label: String) {
    INBOX("更新收件箱"),
    SUBSCRIPTIONS("订阅与追更"),
}

/**
 * 合并后的「订阅与更新」页（N1 追更工作台的一等宿主，Phase B 扩展）。
 * - `RavenRoute.GlobalInbox` → 初始落在「更新收件箱」分栏
 * - `RavenRoute.Subscriptions` → 初始落在「订阅与追更」分栏
 * 通知与桌面快捷方式的旧深链保持有效。
 */
@Composable
fun SubscriptionsUpdatesScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    initialPane: SubscriptionsUpdatesPane = SubscriptionsUpdatesPane.INBOX,
    initialSiteId: SiteId? = null,
    sharedViewModel: SubscriptionsViewModel = koinViewModel(
        key = "subscriptions_updates_${initialSiteId?.value ?: "all"}",
        parameters = { parametersOf(SubscriptionsParams(initialSiteId)) },
    ),
    inboxViewModel: SubscriptionsViewModel = sharedViewModel,
    subscriptionsViewModel: SubscriptionsViewModel = sharedViewModel,
) {
    val colors = LocalRavenColors.current
    var pane by rememberSaveable(initialPane, saver = enumStateSaver(SubscriptionsUpdatesPane.entries)) {
        mutableStateOf(initialPane)
    }
    val inboxState by inboxViewModel.uiState.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("subscriptions_updates_screen"),
    ) {
        RavenTopBar(
            title = "订阅与更新",
            subtitle = if (inboxState.unreadCount > 0) "${inboxState.unreadCount} 条未读更新" else "全部已读",
            navigationIcon = {
                RavenIconButton(onClick = navigator::navigateBack, contentDescription = "返回") {
                    Icon(
                        imageVector = RavenIcons.AutoMirrored.ArrowBack,
                        contentDescription = null,
                        tint = colors.inkPrimary,
                    )
                }
            },
        )

        RavenSegmentedTabs(
            items = SubscriptionsUpdatesPane.entries,
            selectedItem = pane,
            labelProvider = SubscriptionsUpdatesPane::label,
            onItemSelected = { pane = it },
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("subscriptions_updates_pane_tabs"),
        )

        androidx.compose.foundation.layout.Box(modifier = Modifier.weight(1f)) {
            when (pane) {
                SubscriptionsUpdatesPane.INBOX -> GlobalInboxScreen(
                    navigator = navigator,
                    viewModel = inboxViewModel,
                )

                SubscriptionsUpdatesPane.SUBSCRIPTIONS -> SubscriptionsScreen(
                    navigator = navigator,
                    initialSiteId = initialSiteId,
                    viewModel = subscriptionsViewModel,
                )
            }
        }
    }
}
