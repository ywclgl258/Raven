package com.raven.app.feature.settings

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.security.PrivacyLockStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class SettingsPinController(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val auxState: MutableStateFlow<SettingsAuxState>,
    private val preferencesRepository: PreferencesRepository,
    private val privacyLockStore: PrivacyLockStore?,
    private val coordinator: AppLockSessionCoordinator?,
) {
    private val changes = Mutex()

    suspend fun readPinStatus() = changes.withLock {
        val (main, decoy) = withContext(dispatchers.io) {
            (privacyLockStore?.hasPin() == true) to (privacyLockStore?.hasDecoyPin() == true)
        }
        auxState.update { it.copy(hasAppPin = main, hasDecoyPin = decoy) }
    }

    fun configureAppPin(
        pin: String,
        onResult: (Boolean) -> Unit,
        currentPin: String?,
        biometricVerified: Boolean,
    ): Boolean {
        val store = privacyLockStore ?: return reject("当前环境不支持 PIN 应用锁存储", onResult)
        if (!PrivacyLockStore.isValidPinFormat(pin)) return reject("PIN 必须为 4 到 8 位数字", onResult)
        change(onResult, "保存 PIN 失败") { revision ->
            val error = authorize(store.hasPin(), revision, currentPin, biometricVerified, "当前主 PIN 校验未通过，无法修改解锁 PIN")
            if (error != null) return@change error
            preferencesRepository.privacy.setAppLockEnabled(true)
            val hasDecoy = withContext(dispatchers.io) {
                store.setPin(pin)
                store.hasDecoyPin()
            }
            auxState.update {
                it.copy(hasAppPin = true, hasDecoyPin = hasDecoy).withFeedback("已设置应用锁 PIN 并开启锁定保护")
            }
            null
        }
        return true
    }

    fun clearAppPin(currentPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) {
        val store = privacyLockStore ?: run {
            reject("当前环境不支持 PIN 应用锁存储", onResult)
            return
        }
        change(onResult, "清除应用锁 PIN 失败，请重试") { revision ->
            val error = authorize(store.hasPin(), revision, currentPin, biometricVerified, "清除应用锁 PIN 前请先验证当前主 PIN 或生物识别")
            if (error != null) return@change error
            preferencesRepository.privacy.setAppLockEnabled(false)
            withContext(dispatchers.io) { store.clearPin() }
            auxState.update {
                it.copy(hasAppPin = false, hasDecoyPin = false).withFeedback("已关闭并清除应用锁 PIN")
            }
            null
        }
    }

    fun setAppLockEnabled(enabled: Boolean, currentPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) {
        change(onResult, "更新应用锁设置失败，请重试") { revision ->
            val hasPin = privacyLockStore?.hasPin() == true
            if (enabled && !hasPin) return@change "请先设置 4 到 8 位数字解锁 PIN"
            if (!enabled) {
                val error = authorize(hasPin, revision, currentPin, biometricVerified, "关闭应用锁前请先验证当前主 PIN 或生物识别")
                if (error != null) return@change error
            }
            preferencesRepository.privacy.setAppLockEnabled(enabled)
            null
        }
    }

    fun configureDecoyPin(
        decoyPin: String,
        currentMainPin: String?,
        biometricVerified: Boolean,
        onResult: (Boolean) -> Unit,
    ): Boolean {
        val store = privacyLockStore ?: return reject("当前环境不支持访客 PIN 存储", onResult)
        if (!PrivacyLockStore.isValidPinFormat(decoyPin)) return reject("访客 PIN 必须为 4 到 8 位数字", onResult)
        change(onResult, "保存访客 PIN 失败") { revision ->
            if (!store.hasPin()) return@change "请先设置主解锁 PIN 后再配置访客 PIN"
            val error = authorize(true, revision, currentMainPin, biometricVerified, "当前主 PIN 校验未通过，无法配置访客 PIN")
            if (error != null) return@change error
            withContext(dispatchers.io) { store.setDecoyPin(decoyPin) }
            auxState.update { it.copy(hasDecoyPin = true).withFeedback("已设置访客/伪装 PIN（不纳入加密备份）") }
            null
        }
        return true
    }

    fun clearDecoyPin(currentMainPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) {
        val store = privacyLockStore ?: run {
            onResult(false)
            return
        }
        change(onResult, "清除访客 PIN 失败，请重试") { revision ->
            val error = authorize(store.hasPin(), revision, currentMainPin, biometricVerified, "清除访客 PIN 前请先验证当前主 PIN 或生物识别")
            if (error != null) return@change error
            withContext(dispatchers.io) { store.clearDecoyPin() }
            auxState.update { it.copy(hasDecoyPin = false).withFeedback("已清除访客/伪装 PIN") }
            null
        }
    }

    private suspend fun authorize(
        hasPin: Boolean,
        revision: Long?,
        currentPin: String?,
        biometricVerified: Boolean,
        invalidMessage: String,
    ): String? {
        if (!hasPin || biometricVerified) return null
        val candidate = currentPin?.trim().orEmpty()
        val valid = candidate.isNotEmpty() && coordinator?.verifyPrimaryPin(candidate) == true
        if (!isCurrentSession(revision)) return SESSION_CHANGED
        if (valid) return null
        val seconds = coordinator?.lockoutSecondsRemaining() ?: 0L
        return if (seconds > 0L) "尝试次数过多，请 $seconds 秒后再试" else invalidMessage
    }

    private fun change(onResult: (Boolean) -> Unit, failureMessage: String, action: suspend (Long?) -> String?) {
        val revision = coordinator?.state?.value?.sessionRevision
        scope.launch {
            val error = changes.withLock {
                if (!isCurrentSession(revision)) return@withLock SESSION_CHANGED
                try {
                    action(revision)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (invalid: IllegalArgumentException) {
                    invalid.message ?: failureMessage
                } catch (_: Exception) {
                    failureMessage
                }
            }
            if (error == null) onResult(true) else reject(error, onResult)
        }
    }

    private fun isCurrentSession(revision: Long?): Boolean {
        val state = coordinator?.state?.value ?: return true
        return state.lockInitialized && !state.isLocked && state.sessionRevision == revision
    }

    private fun reject(message: String, onResult: (Boolean) -> Unit): Boolean {
        auxState.update { it.withFeedback(message) }
        onResult(false)
        return false
    }

    private companion object {
        const val SESSION_CHANGED = "应用已锁定，请解锁后重试"
    }
}
