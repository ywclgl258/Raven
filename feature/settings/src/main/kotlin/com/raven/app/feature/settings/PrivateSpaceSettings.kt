@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.sitespi.SiteRegistry
import org.koin.compose.koinInject

@Composable
internal fun PrivateSpaceSettings(
    coordinator: PrivateSpaceCoordinator = koinInject(),
    access: PrivateLibraryAccess = koinInject(),
    preferencesRepository: PreferencesRepository = koinInject(),
    shelfRepository: ShelfRepository = koinInject(),
    siteRegistry: SiteRegistry = koinInject(),
) {
    val visibility by remember(access) { access.observe(includeUnlocked = false) }
        .collectAsStateWithLifecycle(initialValue = null)
    val session by coordinator.session.collectAsStateWithLifecycle()
    var hasPin by remember { mutableStateOf(false) }
    LaunchedEffect(coordinator, session.unlocked, session.revision) {
        hasPin = coordinator.hasPin()
    }
    val hasPrivateData = visibility?.hasPrivateData == true
    val statusLabel = when {
        session.unlocked -> "已解锁"
        hasPrivateData || hasPin -> "已锁定"
        else -> "未启用"
    }

    var open by remember { mutableStateOf(false) }
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = "私密空间",
        subtitle = "隐藏指定站点与自定义片单，切至后台自动复锁",
        value = statusLabel,
        icon = RavenIcons.Outlined.Lock,
        showChevron = true,
        onClick = { open = true },
    )
    if (open) {
        PrivateSpaceSheet(
            coordinator = coordinator,
            preferencesRepository = preferencesRepository,
            shelfRepository = shelfRepository,
            siteRegistry = siteRegistry,
            unlocked = session.unlocked,
            hasPrivateData = hasPrivateData,
            initialHasPin = hasPin,
            onPinChanged = { hasPin = it },
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun PrivateSpaceSheet(
    coordinator: PrivateSpaceCoordinator,
    preferencesRepository: PreferencesRepository,
    shelfRepository: ShelfRepository,
    siteRegistry: SiteRegistry,
    unlocked: Boolean,
    hasPrivateData: Boolean,
    initialHasPin: Boolean,
    onPinChanged: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var changingPin by remember(unlocked) { mutableStateOf(false) }
    var hasPin by remember { mutableStateOf(initialHasPin) }
    var busy by remember { mutableStateOf(false) }
    var message by remember(unlocked, changingPin) { mutableStateOf<String?>(null) }
    LaunchedEffect(coordinator) {
        hasPin = coordinator.hasPin()
        onPinChanged(hasPin)
    }

    val onMessage: (String?) -> Unit = { message = it }
    val onBusyChange: (Boolean) -> Unit = { busy = it }
    val changingExistingPin = unlocked && changingPin
    val onSetPin: suspend (String) -> String? = { pin ->
        if (coordinator.setPin(pin)) {
            hasPin = true
            onPinChanged(true)
            if (changingExistingPin) changingPin = false
            null
        } else if (changingExistingPin) {
            "保存 PIN 失败，请重新解锁后重试"
        } else {
            "保存 PIN 失败，请重试"
        }
    }

    RavenBottomSheet(title = "私密空间", onDismissRequest = onDismiss) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            onDispose { }
        }
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                !unlocked && !hasPin && !hasPrivateData -> {
                    PrivateSpaceEnrollment(busy, onBusyChange, onMessage, onSetPin)
                }
                !unlocked -> PrivateSpaceAuthentication(
                    coordinator = coordinator,
                    hasPin = hasPin,
                    busy = busy,
                    onBusyChange = onBusyChange,
                    onMessage = onMessage,
                )
                changingPin -> PrivateSpacePinForm(
                    changingPin = true,
                    busy = busy,
                    onBusyChange = onBusyChange,
                    onMessage = onMessage,
                    onSubmit = onSetPin,
                )
                else -> {
                    PrivateSpaceManagement(
                        preferencesRepository = preferencesRepository,
                        shelfRepository = shelfRepository,
                        siteRegistry = siteRegistry,
                        onMessage = { message = it },
                    )
                    SettingsSecondaryButton(if (hasPin) "修改独立 PIN" else "设置独立 PIN", onClick = { changingPin = true })
                    SettingsPrimaryButton("锁定私密空间", onClick = coordinator::lock)
                }
            }
            message?.let { SettingsNoticeBanner(it, tone = RavenStatusTone.ERROR) }
        }
    }
}
