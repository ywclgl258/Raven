package com.raven.app.feature.settings

import android.os.Build
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.security.PrivacyLockStore
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** Configuration, recovery, and authentication for the private library space. */
@OptIn(ExperimentalMaterial3Api::class)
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
        icon = Icons.Outlined.Lock,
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

@OptIn(ExperimentalMaterial3Api::class)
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
                    SettingsNoticeBanner(
                        "先设置独立 PIN 即可开启私密空间并配置隐藏站点与隐藏片单。",
                        tone = RavenStatusTone.NEUTRAL,
                    )
                    PrivateSpacePinForm(
                        changingPin = true,
                        busy = busy,
                        onBusyChange = { busy = it },
                        onMessage = { message = it },
                        onSubmit = { pin ->
                            if (coordinator.setPin(pin)) {
                                hasPin = true
                                onPinChanged(true)
                                null
                            } else {
                                "保存 PIN 失败，请重试"
                            }
                        },
                    )
                }
                !unlocked -> PrivateSpaceAuthentication(
                    coordinator = coordinator,
                    hasPin = hasPin,
                    busy = busy,
                    onBusyChange = { busy = it },
                    onMessage = { message = it },
                )
                changingPin -> PrivateSpacePinForm(
                    changingPin = true,
                    busy = busy,
                    onBusyChange = { busy = it },
                    onMessage = { message = it },
                    onSubmit = { pin ->
                        if (coordinator.setPin(pin)) {
                            hasPin = true
                            onPinChanged(true)
                            changingPin = false
                            null
                        } else {
                            "保存 PIN 失败，请重新解锁后重试"
                        }
                    },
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

@Composable
private fun PrivateSpaceManagement(
    preferencesRepository: PreferencesRepository,
    shelfRepository: ShelfRepository,
    siteRegistry: SiteRegistry,
    onMessage: (String?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val settings by preferencesRepository.settings.collectAsStateWithLifecycle(initialValue = null)
    val shelves by remember(shelfRepository) { shelfRepository.observeShelves() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val hiddenSites = settings?.hiddenSiteIds.orEmpty()
    val sites = remember(siteRegistry) { siteRegistry.allDescriptors().filterNot { it.id.isLocal } }
    val customShelves = remember(shelves) { shelves.filterNot { it.isSystem } }

    if (customShelves.isNotEmpty()) {
        RavenGroupedSection(title = "隐藏片单") {
            customShelves.forEachIndexed { index, shelf ->
                if (index > 0) RavenGroupedDivider()
                RavenGroupedSwitchRow(
                    title = shelf.name,
                    checked = shelf.isHidden,
                    onCheckedChange = { hidden ->
                        scope.launch {
                            runCatching { shelfRepository.setShelfHidden(shelf.id, hidden) }
                                .onFailure { onMessage("更新片单隐藏状态失败，请重试") }
                        }
                    },
                )
            }
        }
    }
    if (sites.isNotEmpty()) {
        RavenGroupedSection(title = "隐藏站点") {
            sites.forEachIndexed { index, site ->
                if (index > 0) RavenGroupedDivider()
                RavenGroupedSwitchRow(
                    title = site.displayName,
                    checked = site.id in hiddenSites,
                    onCheckedChange = { hidden ->
                        scope.launch {
                            runCatching { preferencesRepository.setSiteHidden(site.id, hidden) }
                                .onFailure { onMessage("更新站点隐藏状态失败，请重试") }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun PrivateSpaceAuthentication(
    coordinator: PrivateSpaceCoordinator,
    hasPin: Boolean,
    busy: Boolean,
    onBusyChange: (Boolean) -> Unit,
    onMessage: (String?) -> Unit,
) {
    if (hasPin) {
        PrivateSpacePinForm(
            changingPin = false,
            busy = busy,
            onBusyChange = onBusyChange,
            onMessage = onMessage,
            onSubmit = { pin ->
                when (coordinator.unlockWithPin(pin)) {
                    PrivateSpaceCoordinator.PinResult.SUCCESS -> null
                    PrivateSpaceCoordinator.PinResult.INCORRECT -> "独立 PIN 不正确"
                    PrivateSpaceCoordinator.PinResult.LOCKED_OUT -> "尝试次数过多，请稍后重试"
                    PrivateSpaceCoordinator.PinResult.UNAVAILABLE -> "当前无法验证独立 PIN"
                }
            },
        )
    }
    val activity = LocalContext.current.findActivity()
    var biometricSignal by remember { mutableStateOf<CancellationSignal?>(null) }
    DisposableEffect(biometricSignal) { onDispose { biometricSignal?.cancel() } }
    val canUseBiometric = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
        activity != null &&
        coordinator.canAuthenticateBiometric(activity)
    val canUseDeviceCredential = !hasPin && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
        activity != null &&
        coordinator.canAuthenticateDeviceCredential(activity)
    if (canUseBiometric || canUseDeviceCredential) {
        SettingsSecondaryButton(
            text = if (!hasPin && canUseDeviceCredential) "使用生物识别或系统锁屏解锁" else "使用生物识别解锁",
            enabled = !busy,
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    biometricSignal?.cancel()
                    biometricSignal = coordinator.unlockWithBiometric(
                        activity = requireNotNull(activity),
                        allowDeviceCredential = !hasPin,
                        onError = onMessage,
                    )
                }
            },
        )
    } else if (!hasPin) {
        SettingsNoticeBanner("此设备未开启生物识别或系统锁屏密码，请先在系统设置中启用锁屏验证以解锁恢复的私密资料。", tone = RavenStatusTone.WARNING)
    }
}

@Composable
private fun PrivateSpacePinForm(
    changingPin: Boolean,
    busy: Boolean,
    onBusyChange: (Boolean) -> Unit,
    onMessage: (String?) -> Unit,
    onSubmit: suspend (String) -> String?,
) {
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    SettingsTextField(
        value = pin,
        onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) pin = it },
        label = if (changingPin) "新 PIN（4–8 位数字）" else "独立 PIN",
        isPassword = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
    )
    if (changingPin) {
        SettingsTextField(
            value = confirmation,
            onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) confirmation = it },
            label = "确认新 PIN",
            isPassword = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        )
    }
    SettingsPrimaryButton(
        text = if (changingPin) "保存 PIN" else "解锁",
        enabled = !busy && PrivacyLockStore.isValidPinFormat(pin) && (!changingPin || pin == confirmation),
        loading = busy,
        onClick = {
            val candidate = pin
            pin = ""
            confirmation = ""
            onBusyChange(true)
            onMessage(null)
            scope.launch {
                try {
                    onMessage(onSubmit(candidate))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    onMessage("验证暂不可用，请重试")
                } finally {
                    onBusyChange(false)
                }
            }
        },
    )
}
