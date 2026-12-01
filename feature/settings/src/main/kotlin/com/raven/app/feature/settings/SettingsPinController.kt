package com.raven.app.feature.settings

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.security.PrivacyLockStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SettingsPinController(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val auxState: MutableStateFlow<SettingsAuxState>,
    private val preferencesRepository: PreferencesRepository,
    private val privacyLockStore: PrivacyLockStore?,
) {
    fun refreshPinStatus() {
        scope.launch {
            val (hasPin, hasDecoy) = withContext(dispatchers.io) {
                val main = runCatching { privacyLockStore?.hasPin() ?: false }.getOrDefault(false)
                val decoy = runCatching { privacyLockStore?.hasDecoyPin() ?: false }.getOrDefault(false)
                main to decoy
            }
            auxState.update { it.copy(hasAppPin = hasPin, hasDecoyPin = hasDecoy) }
        }
    }

    private fun isMainPinAuthorized(
        store: PrivacyLockStore,
        currentPin: String?,
        biometricVerified: Boolean,
    ): Boolean {
        if (biometricVerified) return true
        val candidate = currentPin?.trim().orEmpty()
        return candidate.isNotEmpty() && store.verifyPin(candidate)
    }

    fun configureAppPin(
        pin: String,
        onResult: (Boolean) -> Unit,
        currentPin: String?,
        biometricVerified: Boolean,
    ): Boolean {
        val store = privacyLockStore ?: return reject("当前环境不支持 PIN 应用锁存储", onResult)
        if (!PrivacyLockStore.isValidPinFormat(pin)) {
            return reject("PIN 必须为 4 到 8 位数字", onResult)
        }
        scope.launch {
            try {
                val authorized = withContext(dispatchers.io) {
                    !store.hasPin() || isMainPinAuthorized(store, currentPin, biometricVerified)
                }
                if (!authorized) {
                    reject("当前主 PIN 校验未通过，无法修改解锁 PIN", onResult)
                    return@launch
                }
                val hasDecoyAfter = withContext(dispatchers.io) {
                    store.setPin(pin)
                    store.hasDecoyPin()
                }
                preferencesRepository.setAppLockEnabled(true)
                auxState.update {
                    it.copy(
                        hasAppPin = true,
                        hasDecoyPin = hasDecoyAfter,
                        feedbackMessage = "已设置应用锁 PIN 并开启锁定保护",
                    )
                }
                onResult(true)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                reject(e.message ?: "保存 PIN 失败", onResult)
            }
        }
        return true
    }

    fun clearAppPin(currentPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) {
        val store = privacyLockStore ?: run {
            reject("当前环境不支持 PIN 应用锁存储", onResult)
            return
        }
        scope.launch {
            val authorized = withContext(dispatchers.io) {
                !store.hasPin() || isMainPinAuthorized(store, currentPin, biometricVerified)
            }
            if (!authorized) {
                reject("清除应用锁 PIN 前请先验证当前主 PIN 或生物识别", onResult)
                return@launch
            }
            val cleared = withContext(dispatchers.io) { runCatching { store.clearPin() }.isSuccess }
            if (!cleared) {
                reject("清除应用锁 PIN 失败，请重试", onResult)
                return@launch
            }
            preferencesRepository.setAppLockEnabled(false)
            auxState.update {
                it.copy(hasAppPin = false, hasDecoyPin = false, feedbackMessage = "已关闭并清除应用锁 PIN")
            }
            onResult(true)
        }
    }

    fun setAppLockEnabled(enabled: Boolean, currentPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) {
        scope.launch {
            val store = privacyLockStore
            val hasPin = withContext(dispatchers.io) {
                runCatching { store?.hasPin() ?: false }.getOrDefault(false)
            }
            if (enabled && !hasPin) {
                auxState.update { it.copy(hasAppPin = false, feedbackMessage = "请先设置 4 到 8 位数字解锁 PIN") }
                onResult(false)
                return@launch
            }
            if (!enabled && hasPin && store != null) {
                val authorized = withContext(dispatchers.io) {
                    isMainPinAuthorized(store, currentPin, biometricVerified)
                }
                if (!authorized) {
                    reject("关闭应用锁前请先验证当前主 PIN 或生物识别", onResult)
                    return@launch
                }
            }
            preferencesRepository.setAppLockEnabled(enabled)
            onResult(true)
        }
    }

    fun configureDecoyPin(
        decoyPin: String,
        currentMainPin: String?,
        biometricVerified: Boolean,
        onResult: (Boolean) -> Unit,
    ): Boolean {
        val store = privacyLockStore ?: return reject("当前环境不支持访客 PIN 存储", onResult)
        if (!PrivacyLockStore.isValidPinFormat(decoyPin)) {
            return reject("访客 PIN 必须为 4 到 8 位数字", onResult)
        }
        scope.launch {
            try {
                val validationError = withContext(dispatchers.io) {
                    when {
                        !store.hasPin() -> "请先设置主解锁 PIN 后再配置访客 PIN"
                        !isMainPinAuthorized(store, currentMainPin, biometricVerified) ->
                            "当前主 PIN 校验未通过，无法配置访客 PIN"
                        store.verifyPin(decoyPin) -> "访客 PIN 不能与主 PIN 相同"
                        else -> {
                            store.setDecoyPin(decoyPin)
                            null
                        }
                    }
                }
                if (validationError != null) {
                    reject(validationError, onResult)
                    return@launch
                }
                auxState.update {
                    it.copy(hasDecoyPin = true, feedbackMessage = "已设置访客/伪装 PIN（不纳入加密备份）")
                }
                onResult(true)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                reject(e.message ?: "保存访客 PIN 失败", onResult)
            }
        }
        return true
    }

    fun clearDecoyPin(currentMainPin: String?, biometricVerified: Boolean, onResult: (Boolean) -> Unit) {
        val store = privacyLockStore ?: run {
            onResult(false)
            return
        }
        scope.launch {
            val authorized = withContext(dispatchers.io) {
                !store.hasPin() || isMainPinAuthorized(store, currentMainPin, biometricVerified)
            }
            if (!authorized) {
                reject("清除访客 PIN 前请先验证当前主 PIN 或生物识别", onResult)
                return@launch
            }
            val cleared = withContext(dispatchers.io) { runCatching { store.clearDecoyPin() }.isSuccess }
            if (!cleared) {
                reject("清除访客 PIN 失败，请重试", onResult)
                return@launch
            }
            auxState.update { it.copy(hasDecoyPin = false, feedbackMessage = "已清除访客/伪装 PIN") }
            onResult(true)
        }
    }

    private fun reject(message: String, onResult: (Boolean) -> Unit): Boolean {
        auxState.update { it.copy(feedbackMessage = message) }
        onResult(false)
        return false
    }
}
