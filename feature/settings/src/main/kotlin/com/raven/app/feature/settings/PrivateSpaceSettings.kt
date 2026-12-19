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
import com.raven.app.core.designsystem.component.RavenSheetDoneAction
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

    RavenBottomSheet(
        title = "私密空间",
        onDismissRequest = onDismiss,
        trailingAction = { RavenSheetDoneAction(text = "完成", onClick = onDismiss) },
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            onDispose { }
        }
        PrivateSpaceContent(
            callbacks = PrivateSpaceSheetCallbacks(
                coordinator = coordinator,
                preferencesRepository = preferencesRepository,
                shelfRepository = shelfRepository,
                siteRegistry = siteRegistry,
                onMessage = onMessage,
                onBusyChange = onBusyChange,
                onSetPin = onSetPin,
            ),
            unlocked = unlocked,
            hasPin = hasPin,
            hasPrivateData = hasPrivateData,
            busy = busy,
            changingExistingPin = changingExistingPin,
            onChangePin = { changingPin = true },
            message = message,
        )
    }
}

/** Callbacks shared by the private-space sheet body so the sheet keeps a readable parameter list. */
private class PrivateSpaceSheetCallbacks(
    val coordinator: PrivateSpaceCoordinator,
    val preferencesRepository: PreferencesRepository,
    val shelfRepository: ShelfRepository,
    val siteRegistry: SiteRegistry,
    val onMessage: (String?) -> Unit,
    val onBusyChange: (Boolean) -> Unit,
    val onSetPin: suspend (String) -> String?,
)

@Composable
private fun PrivateSpaceContent(
    callbacks: PrivateSpaceSheetCallbacks,
    unlocked: Boolean,
    hasPin: Boolean,
    hasPrivateData: Boolean,
    busy: Boolean,
    changingExistingPin: Boolean,
    onChangePin: () -> Unit,
    message: String?,
) {
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            !unlocked && !hasPin && !hasPrivateData -> {
                PrivateSpaceEnrollment(busy, callbacks.onBusyChange, callbacks.onMessage, callbacks.onSetPin)
            }
            !unlocked -> PrivateSpaceAuthentication(
                coordinator = callbacks.coordinator,
                hasPin = hasPin,
                busy = busy,
                onBusyChange = callbacks.onBusyChange,
                onMessage = callbacks.onMessage,
            )
            changingExistingPin -> PrivateSpacePinForm(
                changingPin = true,
                busy = busy,
                onBusyChange = callbacks.onBusyChange,
                onMessage = callbacks.onMessage,
                onSubmit = callbacks.onSetPin,
            )
            else -> {
                PrivateSpaceManagement(
                    preferencesRepository = callbacks.preferencesRepository,
                    shelfRepository = callbacks.shelfRepository,
                    siteRegistry = callbacks.siteRegistry,
                    onMessage = callbacks.onMessage,
                )
                SettingsSecondaryButton(if (hasPin) "修改独立 PIN" else "设置独立 PIN", onClick = onChangePin)
                SettingsPrimaryButton("锁定私密空间", onClick = callbacks.coordinator::lock)
            }
        }
        message?.let { SettingsNoticeBanner(it, tone = RavenStatusTone.ERROR) }
    }
}
