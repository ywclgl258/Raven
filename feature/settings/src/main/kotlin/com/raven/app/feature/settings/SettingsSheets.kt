package com.raven.app.feature.settings

import android.app.Activity
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.security.PrivacyLockStore
import java.io.File
import java.text.NumberFormat

/** 设置页 Sheet 层：网络诊断、隐私 PIN 设置、更新可用与应用许可/免责声明。从 `SettingsScreen.kt` 拆出，包名与 `testTag` 契约不变。 */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NetworkDiagnosticsSheet(
    state: NetworkDiagnosticsUiState,
    sites: List<SiteDescriptor>,
    fallbackSiteId: SiteId,
    onSelectSite: (SiteId) -> Unit,
    onRunProbe: (SiteId) -> Unit,
    onResetMirrorLease: (SiteId) -> Unit,
    onDismiss: () -> Unit,
) {
    val selectedId = state.selectedSiteId ?: fallbackSiteId
    val selectedDescriptor = sites.firstOrNull { it.id == selectedId }
    val report = state.report

    LaunchedEffect(selectedId) {
        if (report == null || report.siteId != selectedId) {
            onSelectSite(selectedId)
        }
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        presentation = com.raven.app.core.designsystem.component.RavenSheetPresentation.Center,
        detent = com.raven.app.core.designsystem.component.RavenSheetDetent.Large,
        title = "网络与代理诊断",
        subtitle = "实时检测系统代理、IPv4 优先 DNS、TLS 证书与站点连通性",
        modifier = Modifier.testTag("settings_diagnostics_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (sites.isNotEmpty()) {
                RavenFilterChipRow(
                    items = sites,
                    selectedItem = selectedDescriptor,
                    labelProvider = { it.shortName },
                    keyProvider = { it.id.value },
                    onItemSelected = { descriptor -> onSelectSite(descriptor.id) },
                    contentPadding = PaddingValues(horizontal = 0.dp),
                )
            }

            if (report != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val statusTone = when {
                        state.isProbing -> RavenStatusTone.NEUTRAL
                        report.errorMessage != null -> RavenStatusTone.ERROR
                        report.httpStatus == null -> if (report.isConnected) RavenStatusTone.NEUTRAL else RavenStatusTone.WARNING
                        report.reachable -> RavenStatusTone.SUCCESS
                        else -> RavenStatusTone.ERROR
                    }
                    val statusLabel = when {
                        state.isProbing -> "正在探针实测…"
                        report.errorMessage != null -> "连接异常"
                        report.httpStatus == null -> if (report.isConnected) "待实测" else "网络离线"
                        report.reachable -> "连通正常 · HTTP ${report.httpStatus} · ${report.latencyMs} ms"
                        else -> "连接异常${report.httpStatus?.let { " · HTTP $it" }.orEmpty()}"
                    }
                    RavenStatusPill(text = statusLabel, tone = statusTone)
                    RavenStatusPill(
                        text = if (report.isMetered) "计费网络" else "非计费网络",
                        tone = if (report.isMetered) RavenStatusTone.WARNING else RavenStatusTone.NEUTRAL,
                    )
                }

                RavenGroupedSection(title = "连接与路由快照") {
                    RavenGroupedRow(
                        title = "目标站点",
                        subtitle = report.targetHost,
                        value = report.siteName,
                    )
                    RavenGroupedDivider()
                    RavenGroupedRow(
                        title = "系统代理",
                        subtitle = report.proxyDescription,
                    )
                    RavenGroupedDivider()
                    RavenGroupedRow(
                        title = "路由纪元 (routeEpoch)",
                        value = "#${report.routeEpoch}",
                    )
                    RavenGroupedDivider()
                    RavenGroupedRow(
                        title = "最近握手节点",
                        subtitle = report.lastPeer.ifBlank { "尚未建立外部连接" },
                    )
                }

                val errMsg = report.errorMessage
                if (!errMsg.isNullOrBlank()) {
                    SettingsNoticeBanner(
                        title = "实测错误信息",
                        message = errMsg,
                        tone = RavenStatusTone.ERROR,
                    )
                }

                RavenGroupedSection(title = "本次运行网络统计") {
                    RavenGroupedRow(title = "限速等待次数", value = report.pacingWaitCount.toString())
                    RavenGroupedDivider()
                    val lookups = report.mediaRedirectLookups
                    RavenGroupedRow(
                        title = "媒体重定向缓存命中率",
                        subtitle = "${lookups.hits} 次命中 · ${lookups.misses} 次未命中",
                        value = lookups.hitRate?.let { NumberFormat.getPercentInstance().format(it) } ?: "暂无请求",
                    )
                }
            }

            val hostDiag = state.hostDiagnostics
            if (hostDiag != null) {
                RavenGroupedSection(title = "站点镜像路由与租约状态") {
                    RavenGroupedRow(
                        title = "当前租约域名",
                        subtitle = "候选：${hostDiag.candidateHosts.joinToString(" · ")}",
                        value = hostDiag.activeHost ?: "默认直连",
                    )
                    if (hostDiag.leaseRemainingMs > 0L) {
                        RavenGroupedDivider()
                        RavenGroupedRow(
                            title = "租约剩余时间",
                            value = "${(hostDiag.leaseRemainingMs / 1000L)} 秒",
                        )
                    }
                    if (hostDiag.coolingDownHosts.isNotEmpty()) {
                        RavenGroupedDivider()
                        RavenGroupedRow(
                            title = "故障冷却域名",
                            subtitle = hostDiag.coolingDownHosts.entries.joinToString(" · ") { (host, remMs) ->
                                "$host (${remMs / 1000L}s)"
                            },
                            value = "${hostDiag.coolingDownHosts.size} 个",
                        )
                    }
                }
                if (hostDiag.candidateHosts.size > 1 || hostDiag.recentMirrorSwitches.isNotEmpty()) {
                    RavenGroupedSection(title = "本次运行镜像切换历史") {
                        if (hostDiag.recentMirrorSwitches.isEmpty()) {
                            RavenGroupedRow(title = "暂无镜像切换")
                        }
                        hostDiag.recentMirrorSwitches.forEachIndexed { index, switch ->
                            if (index > 0) RavenGroupedDivider()
                            RavenGroupedRow(
                                title = switch.fromHost,
                                subtitle = "切换到 ${switch.toHost}",
                                value = "${switch.count} 次",
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hostDiag != null && hostDiag.candidateHosts.size > 1) {
                    SettingsSecondaryButton(
                        text = "重置镜像租约",
                        onClick = { onResetMirrorLease(selectedId) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_diagnostics_reset_lease_button"),
                    )
                }
                SettingsPrimaryButton(
                    text = if (state.isProbing) "正在实测…" else "运行连通探针",
                    icon = Icons.Rounded.Refresh,
                    loading = state.isProbing,
                    onClick = { onRunProbe(selectedId) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_diagnostics_run_button"),
                )
            }
        }
    }
}

private fun canAuthenticateBiometricForPinGuard(activity: Activity?): Boolean {
    if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        return activity.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
    }
    val manager = activity.getSystemService(BiometricManager::class.java) ?: return false
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    } else {
        @Suppress("DEPRECATION")
        manager.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
    }
}

@RequiresApi(Build.VERSION_CODES.P)
private fun launchBiometricGuard(
    activity: Activity,
    title: String,
    subtitle: String,
    onSucceeded: () -> Unit,
    onError: (String) -> Unit,
): CancellationSignal? {
    if (activity.isFinishing || activity.isDestroyed) return null
    val signal = CancellationSignal()
    val builder = BiometricPrompt.Builder(activity)
        .setTitle(title)
        .setSubtitle(subtitle)
        .setNegativeButton("取消", activity.mainExecutor) { _, _ -> }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
    }
    return try {
        builder.build().authenticate(
            signal,
            activity.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    if (!signal.isCanceled && !activity.isFinishing && !activity.isDestroyed) {
                        onSucceeded()
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    if (!signal.isCanceled && errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED) {
                        onError(errString?.toString().orEmpty().ifBlank { "生物识别验证失败" })
                    }
                }
            },
        )
        signal
    } catch (_: RuntimeException) {
        onError("当前设备生物识别验证暂不可用")
        null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PrivacyPinSetupSheet(
    hasExistingPin: Boolean,
    onSavePin: (newPin: String, currentPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) -> Unit,
    onClearPin: (currentPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val activity = LocalContext.current.findActivity()
    val biometricSupported = remember(activity) { canAuthenticateBiometricForPinGuard(activity) }
    var currentPinInput by remember { mutableStateOf("") }
    var biometricVerified by remember { mutableStateOf(false) }
    var pinInput by remember { mutableStateOf("") }
    var pinConfirm by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }
    var activeSignal by remember { mutableStateOf<CancellationSignal?>(null) }

    DisposableEffect(Unit) {
        onDispose { activeSignal?.cancel() }
    }

    val handleDismiss = {
        activeSignal?.cancel()
        currentPinInput = ""
        biometricVerified = false
        pinInput = ""
        pinConfirm = ""
        localError = null
        showClearConfirmDialog = false
        onDismiss()
    }

    SecureWindowEffect(enabled = true)

    RavenBottomSheet(
        onDismissRequest = handleDismiss,
        presentation = com.raven.app.core.designsystem.component.RavenSheetPresentation.Center,
        title = if (hasExistingPin) "管理应用解锁 PIN" else "设置应用解锁 PIN",
        subtitle = "4 至 8 位数字，经加盐 PBKDF2 与 AndroidKeyStore 加密保存",
        modifier = Modifier.testTag("settings_pin_setup_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (hasExistingPin) {
                if (biometricVerified) {
                    SettingsNoticeBanner(
                        title = "已通过生物识别身份验证",
                        message = "可继续修改应用锁主 PIN，或清除并关闭应用锁。",
                        tone = RavenStatusTone.SUCCESS,
                    )
                } else {
                    SettingsTextField(
                        value = currentPinInput,
                        onValueChange = { next ->
                            if (next.length <= 8 && next.all(Char::isDigit)) {
                                currentPinInput = next
                                localError = null
                            }
                        },
                        label = "当前主 PIN（修改或清除前必填）",
                        isPassword = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            imeAction = ImeAction.Next,
                        ),
                        modifier = Modifier.testTag("settings_pin_current_input"),
                    )
                    if (biometricSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && activity != null) {
                        SettingsSecondaryButton(
                            text = "使用生物识别验证原身份",
                            icon = Icons.Outlined.Fingerprint,
                            onClick = {
                                activeSignal?.cancel()
                                activeSignal = launchBiometricGuard(
                                    activity = activity,
                                    title = "验证应用锁身份",
                                    subtitle = "修改或清除应用锁主 PIN 前需先验证",
                                    onSucceeded = {
                                        biometricVerified = true
                                        localError = null
                                    },
                                    onError = { msg -> localError = msg },
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            SettingsTextField(
                value = pinInput,
                onValueChange = { next ->
                    if (next.length <= 8 && next.all(Char::isDigit)) {
                        pinInput = next
                        localError = null
                    }
                },
                label = "输入新 PIN (4–8 位数字)",
                isPassword = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.testTag("settings_pin_new_input"),
            )
            SettingsTextField(
                value = pinConfirm,
                onValueChange = { next ->
                    if (next.length <= 8 && next.all(Char::isDigit)) {
                        pinConfirm = next
                        localError = null
                    }
                },
                label = "再次确认 PIN",
                isPassword = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.testTag("settings_pin_confirm_input"),
            )

            val err = localError
            if (!err.isNullOrBlank()) {
                SettingsNoticeBanner(message = err, tone = RavenStatusTone.ERROR)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hasExistingPin) {
                    SettingsSecondaryButton(
                        text = "清除并关闭",
                        destructive = true,
                        enabled = !isSaving,
                        onClick = {
                            if (!biometricVerified && currentPinInput.isBlank()) {
                                localError = "清除应用锁前请先输入当前主 PIN 或使用生物识别验证"
                            } else {
                                localError = null
                                showClearConfirmDialog = true
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_pin_clear_button"),
                    )
                } else {
                    SettingsSecondaryButton(
                        text = "取消",
                        onClick = handleDismiss,
                        modifier = Modifier.weight(1f),
                    )
                }
                SettingsPrimaryButton(
                    text = "保存并启用",
                    loading = isSaving,
                    enabled = !isSaving,
                    onClick = {
                        val validationError = when {
                            hasExistingPin && !biometricVerified && currentPinInput.isBlank() ->
                                "修改 PIN 前请先输入当前主 PIN 或完成生物识别验证"
                            !PrivacyLockStore.isValidPinFormat(pinInput) -> "PIN 必须为 4 到 8 位纯数字"
                            pinInput != pinConfirm -> "两次输入的 PIN 不一致"
                            else -> null
                        }
                        if (validationError != null) {
                            localError = validationError
                        } else {
                            isSaving = true
                            localError = null
                            val candidate = pinInput
                            val oldPin = currentPinInput.takeIf { it.isNotBlank() }
                            val bioOk = biometricVerified
                            onSavePin(candidate, oldPin, bioOk) { saved ->
                                isSaving = false
                                if (saved) {
                                    currentPinInput = ""
                                    biometricVerified = false
                                    pinInput = ""
                                    pinConfirm = ""
                                } else {
                                    localError = if (hasExistingPin && !bioOk) {
                                        "当前主 PIN 不正确或保存失败，请重试"
                                    } else {
                                        "保存 PIN 失败，请重试"
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_pin_save_button"),
                )
            }
        }
    }

    if (showClearConfirmDialog) {
        RavenConfirmDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            title = "清除并关闭应用锁？",
            message = "将永久移除应用锁主 PIN 及已配置的访客/伪装 PIN，应用启动与从后台返回时将不再要求解锁验证。",
            confirmLabel = "确认清除并关闭",
            destructive = true,
            onConfirm = {
                showClearConfirmDialog = false
                isSaving = true
                val oldPin = currentPinInput.takeIf { it.isNotBlank() }
                val bioOk = biometricVerified
                onClearPin(oldPin, bioOk) { cleared ->
                    isSaving = false
                    if (cleared) {
                        currentPinInput = ""
                        biometricVerified = false
                        pinInput = ""
                        pinConfirm = ""
                    } else {
                        localError = "当前主 PIN 不正确，未能清除应用锁"
                    }
                }
            },
            modifier = Modifier.testTag("settings_pin_clear_confirm_dialog"),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VerifyDisableAppLockSheet(
    onConfirmDisable: (currentPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val activity = LocalContext.current.findActivity()
    val biometricSupported = remember(activity) { canAuthenticateBiometricForPinGuard(activity) }
    var currentPin by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var isVerifying by remember { mutableStateOf(false) }
    var activeSignal by remember { mutableStateOf<CancellationSignal?>(null) }

    DisposableEffect(Unit) {
        onDispose { activeSignal?.cancel() }
    }

    SecureWindowEffect(enabled = true)

    RavenBottomSheet(
        onDismissRequest = {
            activeSignal?.cancel()
            currentPin = ""
            onDismiss()
        },
        presentation = com.raven.app.core.designsystem.component.RavenSheetPresentation.Center,
        title = "验证主 PIN 以关闭应用锁",
        subtitle = "为防止旁人误关或绕过锁定，关闭应用锁前需校验当前主 PIN 或生物识别",
        modifier = Modifier.testTag("settings_disable_app_lock_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsTextField(
                value = currentPin,
                onValueChange = { next ->
                    if (next.length <= 8 && next.all(Char::isDigit)) {
                        currentPin = next
                        localError = null
                    }
                },
                label = "输入当前主 PIN",
                isPassword = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.testTag("settings_disable_lock_pin_input"),
            )

            if (biometricSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && activity != null) {
                SettingsSecondaryButton(
                    text = "使用生物识别验证并关闭",
                    icon = Icons.Outlined.Fingerprint,
                    enabled = !isVerifying,
                    onClick = {
                        activeSignal?.cancel()
                        activeSignal = launchBiometricGuard(
                            activity = activity,
                            title = "关闭应用启动 PIN 锁",
                            subtitle = "通过生物识别验证后立即关闭应用锁",
                            onSucceeded = {
                                isVerifying = true
                                onConfirmDisable(null, true) { ok ->
                                    isVerifying = false
                                    if (!ok) localError = "关闭应用锁失败，请重试"
                                }
                            },
                            onError = { msg -> localError = msg },
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            val err = localError
            if (!err.isNullOrBlank()) {
                SettingsNoticeBanner(message = err, tone = RavenStatusTone.ERROR)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SettingsSecondaryButton(
                    text = "取消",
                    enabled = !isVerifying,
                    onClick = {
                        currentPin = ""
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                )
                SettingsPrimaryButton(
                    text = "验证并关闭",
                    loading = isVerifying,
                    enabled = !isVerifying && currentPin.isNotBlank(),
                    onClick = {
                        isVerifying = true
                        localError = null
                        val candidate = currentPin
                        onConfirmDisable(candidate, false) { ok ->
                            isVerifying = false
                            if (ok) {
                                currentPin = ""
                            } else {
                                localError = "当前主 PIN 不正确，请重新输入"
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_disable_lock_confirm_button"),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DecoyPinSetupSheet(
    hasDecoyPin: Boolean,
    onSaveDecoyPin: (decoyPin: String, currentMainPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) -> Unit,
    onClearDecoyPin: (currentMainPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val activity = LocalContext.current.findActivity()
    val biometricSupported = remember(activity) { canAuthenticateBiometricForPinGuard(activity) }
    var currentMainPin by remember { mutableStateOf("") }
    var biometricVerified by remember { mutableStateOf(false) }
    var decoyInput by remember { mutableStateOf("") }
    var decoyConfirm by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var activeSignal by remember { mutableStateOf<CancellationSignal?>(null) }

    DisposableEffect(Unit) {
        onDispose { activeSignal?.cancel() }
    }

    val handleDismiss = {
        activeSignal?.cancel()
        currentMainPin = ""
        biometricVerified = false
        decoyInput = ""
        decoyConfirm = ""
        localError = null
        showClearConfirm = false
        onDismiss()
    }

    SecureWindowEffect(enabled = true)

    RavenBottomSheet(
        onDismissRequest = handleDismiss,
        presentation = com.raven.app.core.designsystem.component.RavenSheetPresentation.Center,
        title = if (hasDecoyPin) "管理访客 / 伪装 PIN" else "设置访客 / 伪装 PIN",
        subtitle = "Decoy Vault · 与主 PIN 隔离存储，绝不纳入加密备份",
        modifier = Modifier.testTag("settings_decoy_pin_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsNoticeBanner(
                title = "访客视图安全说明",
                message = "在应用锁屏输入访客 PIN 后不会报错，而是自动进入安全封面模糊 + 隐藏私密空间的访客视图。访客 PIN 仅以加盐摘要保存在本机硬件密钥库，不纳入任何导出或同步备份，且不能与主 PIN 相同。",
                tone = RavenStatusTone.NEUTRAL,
            )

            if (biometricVerified) {
                SettingsNoticeBanner(
                    title = "已通过生物识别验证主身份",
                    message = "可继续设置或清除访客 PIN。",
                    tone = RavenStatusTone.SUCCESS,
                )
            } else {
                SettingsTextField(
                    value = currentMainPin,
                    onValueChange = { next ->
                        if (next.length <= 8 && next.all(Char::isDigit)) {
                            currentMainPin = next
                            localError = null
                        }
                    },
                    label = "当前主 PIN（校验主身份必填）",
                    isPassword = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.testTag("settings_decoy_main_pin_input"),
                )
                if (biometricSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && activity != null) {
                    SettingsSecondaryButton(
                        text = "使用生物识别验证主身份",
                        icon = Icons.Outlined.Fingerprint,
                        onClick = {
                            activeSignal?.cancel()
                            activeSignal = launchBiometricGuard(
                                activity = activity,
                                title = "验证主身份",
                                subtitle = "管理访客/伪装 PIN 前需先验证",
                                onSucceeded = {
                                    biometricVerified = true
                                    localError = null
                                },
                                onError = { msg -> localError = msg },
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            SettingsTextField(
                value = decoyInput,
                onValueChange = { next ->
                    if (next.length <= 8 && next.all(Char::isDigit)) {
                        decoyInput = next
                        localError = null
                    }
                },
                label = "输入访客 PIN (4–8 位数字，不可与主 PIN 相同)",
                isPassword = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.testTag("settings_decoy_new_pin_input"),
            )
            SettingsTextField(
                value = decoyConfirm,
                onValueChange = { next ->
                    if (next.length <= 8 && next.all(Char::isDigit)) {
                        decoyConfirm = next
                        localError = null
                    }
                },
                label = "再次确认访客 PIN",
                isPassword = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.testTag("settings_decoy_confirm_pin_input"),
            )

            val err = localError
            if (!err.isNullOrBlank()) {
                SettingsNoticeBanner(message = err, tone = RavenStatusTone.ERROR)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hasDecoyPin) {
                    SettingsSecondaryButton(
                        text = "清除访客 PIN",
                        destructive = true,
                        enabled = !isSaving,
                        onClick = {
                            if (!biometricVerified && currentMainPin.isBlank()) {
                                localError = "清除访客 PIN 前请先输入当前主 PIN 或通过生物识别验证"
                            } else {
                                localError = null
                                showClearConfirm = true
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_decoy_clear_button"),
                    )
                } else {
                    SettingsSecondaryButton(
                        text = "取消",
                        onClick = handleDismiss,
                        modifier = Modifier.weight(1f),
                    )
                }
                SettingsPrimaryButton(
                    text = "保存访客 PIN",
                    loading = isSaving,
                    enabled = !isSaving,
                    onClick = {
                        val validationError = when {
                            !biometricVerified && currentMainPin.isBlank() ->
                                "请先输入当前主 PIN 或使用生物识别验证主身份"
                            !PrivacyLockStore.isValidPinFormat(decoyInput) ->
                                "访客 PIN 必须为 4 到 8 位纯数字"
                            decoyInput != decoyConfirm -> "两次输入的访客 PIN 不一致"
                            currentMainPin.isNotBlank() && decoyInput == currentMainPin ->
                                "访客 PIN 不能与主 PIN 相同"
                            else -> null
                        }
                        if (validationError != null) {
                            localError = validationError
                        } else {
                            isSaving = true
                            localError = null
                            val candidate = decoyInput
                            val mainPin = currentMainPin.takeIf { it.isNotBlank() }
                            val bioOk = biometricVerified
                            onSaveDecoyPin(candidate, mainPin, bioOk) { saved ->
                                isSaving = false
                                if (saved) {
                                    currentMainPin = ""
                                    biometricVerified = false
                                    decoyInput = ""
                                    decoyConfirm = ""
                                } else {
                                    localError = "主 PIN 校验未通过或访客 PIN 与主 PIN 冲突"
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_decoy_save_button"),
                )
            }
        }
    }

    if (showClearConfirm) {
        RavenConfirmDialog(
            onDismissRequest = { showClearConfirm = false },
            title = "清除访客 / 伪装 PIN？",
            message = "清除后仅保留主应用锁 PIN，锁屏输入原访客 PIN 将不再进入访客视图。",
            confirmLabel = "确认清除",
            destructive = true,
            onConfirm = {
                showClearConfirm = false
                isSaving = true
                val mainPin = currentMainPin.takeIf { it.isNotBlank() }
                val bioOk = biometricVerified
                onClearDecoyPin(mainPin, bioOk) { ok ->
                    isSaving = false
                    if (!ok) {
                        localError = "当前主 PIN 不正确，未能清除访客 PIN"
                    }
                }
            },
            modifier = Modifier.testTag("settings_decoy_clear_confirm_dialog"),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteIncognitoSheet(
    sites: List<SiteDescriptor>,
    incognitoSiteIds: Set<String>,
    globalIncognitoEnabled: Boolean,
    onToggleSiteIncognito: (SiteId, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        detent = com.raven.app.core.designsystem.component.RavenSheetDetent.Large,
        title = "按站点自动无痕",
        subtitle = "开启后在该站点浏览、观看与阅读不写入历史记录与首页续看",
        modifier = Modifier.testTag("settings_site_incognito_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (globalIncognitoEnabled) {
                SettingsNoticeBanner(
                    title = "当前已开启全局无痕模式",
                    message = "全部站点当前均处于无痕状态；关闭全局无痕后，下方按站规则将继续独立生效。",
                    tone = RavenStatusTone.ACCENT,
                )
            }
            RavenGroupedSection(
                title = "站点无痕名单（已启用 ${incognitoSiteIds.size} 个）",
            ) {
                sites.forEachIndexed { idx, site ->
                    if (idx > 0) RavenGroupedDivider(insetWithIcon = true)
                    val checked = site.id.value in incognitoSiteIds
                    RavenGroupedSwitchRow(
                        title = site.displayName,
                        subtitle = site.defaultHost,
                        icon = Icons.Outlined.VisibilityOff,
                        checked = checked,
                        onCheckedChange = { enabled -> onToggleSiteIncognito(site.id, enabled) },
                        modifier = Modifier.testTag("settings_site_incognito_${site.id.value}"),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UpdateAvailableSheet(
    state: UpdateUiState.Available,
    onDownload: () -> Unit,
    onInstall: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val release = state.release
    val readyFile = state.readyApk
    val progress = state.downloadProgress

    val downloading = state.isDownloading
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        presentation = com.raven.app.core.designsystem.component.RavenSheetPresentation.Center,
        title = "发现新版本 ${release.tagName}",
        subtitle = "${release.asset.fileName} · ${RavenFormatters.formatByteSize(release.asset.sizeBytes)}",
        // 下载中误触背景会丢掉已下载的分块，必须走"取消下载"这个显式操作。
        dismissOnScrimClick = !downloading,
        modifier = Modifier.testTag("settings_update_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (release.releaseNotes.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RavenShapes.CardShape)
                        .background(colors.surface1)
                        .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "更新日志",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.inkSecondary,
                    )
                    Text(
                        text = release.releaseNotes,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkPrimary,
                    )
                }
            }

            if (state.isDownloading && progress != null) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "正在下载并准备校验签名…",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary,
                        )
                        Text(
                            text = "${RavenFormatters.formatByteSize(progress.downloadedBytes)} / ${RavenFormatters.formatByteSize(progress.totalBytes)}",
                            style = MaterialTheme.typography.labelMedium.tabular(),
                            color = colors.inkPrimary,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { progress.fraction },
                        color = colors.crimson,
                        trackColor = colors.surface3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            val err = state.downloadError
            if (!err.isNullOrBlank()) {
                SettingsNoticeBanner(
                    title = "更新失败",
                    message = err,
                    tone = RavenStatusTone.ERROR,
                )
            }

            if (readyFile != null) {
                SettingsNoticeBanner(
                    title = "完整性与签名已通过校验",
                    message = "安装包已完成字节长度、SHA-256 及应用签名证书链校验，可直接调用系统安装器。",
                    tone = RavenStatusTone.SUCCESS,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SettingsSecondaryButton(
                    text = if (state.isDownloading) "取消下载" else "稍后再说",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                if (readyFile != null) {
                    SettingsPrimaryButton(
                        text = "立即安装",
                        icon = Icons.Outlined.SystemUpdate,
                        onClick = { onInstall(readyFile) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_update_install_button"),
                    )
                } else {
                    SettingsPrimaryButton(
                        text = if (state.isDownloading) "下载中…" else "下载更新",
                        icon = Icons.Outlined.CloudDownload,
                        loading = state.isDownloading,
                        onClick = onDownload,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_update_download_button"),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LicensesAndDisclaimerSheet(
    appInfo: RavenAppInfo,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val libraries = listOf(
        "Kotlin & Coroutines & Serialization" to "Apache-2.0",
        "AndroidX Jetpack Compose / Material 3 / Navigation / Room / DataStore / WorkManager" to "Apache-2.0",
        "AndroidX Media3 (ExoPlayer / HLS / DASH)" to "Apache-2.0",
        "OkHttp 4" to "Apache-2.0",
        "Coil 3" to "Apache-2.0",
        "Jsoup" to "MIT",
        "Koin DI" to "Apache-2.0",
        "ZXing Core (Offline QR Codec)" to "Apache-2.0",
    )

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        presentation = com.raven.app.core.designsystem.component.RavenSheetPresentation.Center,
        title = "开源许可与免责说明",
        subtitle = "渡鸦 Raven v${appInfo.versionName}",
        modifier = Modifier.testTag("settings_licenses_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SettingsNoticeBanner(
                title = "免责与隐私声明",
                message = "渡鸦 (Raven) 是纯本地开源媒体浏览器客户端，不托管、不索引、不分发任何第三方内容，亦不与任何外部站点存在隶属关系。所有历史记录、收藏、片单与站点会话均仅保存在本机，敏感凭据通过 AndroidKeyStore 硬件级密钥加密存储，绝不上传至任何服务器。",
                tone = RavenStatusTone.NEUTRAL,
            )

            RavenGroupedSection(title = "核心开源组件") {
                libraries.forEachIndexed { idx, (name, license) ->
                    if (idx > 0) RavenGroupedDivider()
                    RavenGroupedRow(
                        title = name,
                        value = license,
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            SettingsPrimaryButton(
                text = "关闭",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
