package com.raven.app.core.media.download

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.datastore.SettingsDataStore
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Caches persisted lock and privacy posture for non-suspending notification emitters. */
class DownloadNotificationPrivacy(
    settingsDataStore: SettingsDataStore,
    scope: CoroutineScope,
    private val privateLibrary: PrivateLibraryAccess? = null,
) {
    private val sensitive = MutableStateFlow(true)

    init {
        scope.launch {
            try {
                settingsDataStore.settings.collect { settings ->
                    sensitive.value = settings.appLockEnabled || settings.privacyScreenSecure || settings.incognitoMode
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                sensitive.value = true
                RavenLog.w("DownloadNotifications", "Unable to observe download notification privacy", failure)
            }
        }
    }

    fun isSensitive(): Boolean {
        if (sensitive.value) return true
        val policy = privateLibrary?.snapshot(includeUnlocked = false)
        return privateLibrary != null && (policy == null || policy.restoring || policy.hasPrivateData)
    }
}

internal object DownloadLauncherDisguise {
    private const val LAUNCHER_DEFAULT_CLASS_NAME = "com.raven.app.LauncherDefault"
    private val lookupFailed = AtomicBoolean(false)

    fun isEnabled(context: Context?): Boolean {
        val appContext = context?.applicationContext ?: return false
        return try {
            val launcher = ComponentName(appContext.packageName, LAUNCHER_DEFAULT_CLASS_NAME)
            val state = appContext.packageManager.getComponentEnabledSetting(launcher)
            lookupFailed.set(false)
            state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (lookupFailed.compareAndSet(false, true)) {
                RavenLog.w("DownloadNotifications", "Unable to read launcher disguise state", failure)
            }
            false
        }
    }
}
