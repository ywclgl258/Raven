package com.raven.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Re-applies the window refresh-rate preference while the Activity is visible whenever an input
 * of [DisplayRefreshRateController.resolvePreferredRefreshCapHz] changes: battery saver toggled
 * from Quick Settings, or the system peak refresh rate changed. Neither path guarantees an
 * `onResume`, so without this the window could keep pinning 120Hz in battery saver (or stay at
 * 60Hz after it ends) until the next navigation.
 *
 * Registered only between `onStart` and `onStop`; `onStart` also re-applies once to catch changes
 * that happened while the Activity was hidden.
 */
internal class RefreshRateEnvironmentObserver(
    private val context: Context,
    private val reapply: () -> Unit,
) : DefaultLifecycleObserver {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var registered = false

    private val powerSaveReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) reapply()
        }
    }

    private val peakRefreshObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) = reapply()
    }

    override fun onStart(owner: LifecycleOwner) {
        if (!registered) {
            registered = true
            runCatching {
                ContextCompat.registerReceiver(
                    context,
                    powerSaveReceiver,
                    IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            }
            runCatching {
                Settings.System.getUriFor(DisplayRefreshRateController.SYSTEM_PEAK_REFRESH_RATE)?.let { uri ->
                    context.contentResolver.registerContentObserver(uri, false, peakRefreshObserver)
                }
            }
        }
        reapply()
    }

    override fun onStop(owner: LifecycleOwner) {
        if (!registered) return
        registered = false
        runCatching { context.unregisterReceiver(powerSaveReceiver) }
        runCatching { context.contentResolver.unregisterContentObserver(peakRefreshObserver) }
    }
}
