package com.raven.app

import android.app.PendingIntent
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.raven.app.core.common.log.RavenLog

internal const val PIP_ACTION_TOGGLE = "com.raven.app.action.PIP_TOGGLE_PLAY"
internal const val PIP_ACTION_REWIND = "com.raven.app.action.PIP_REWIND"
internal const val PIP_ACTION_FORWARD = "com.raven.app.action.PIP_FORWARD"
private const val PIP_SEEK_STEP_MS = 10_000L

/**
 * Registers the Picture-in-Picture RemoteAction receiver (API 26+; minSdk 24 stays on the
 * default PiP experience). The receiver is app-local and only reacts while playback is unlocked.
 */
internal fun PlayerActivity.registerPipActionReceiver() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || pipActionReceiver != null) return
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (!hasPlayer || appLockCoordinator.state.value.isLocked || !canAccessPlayback()) return
            when (action) {
                PIP_ACTION_TOGGLE -> playerViewModel.togglePlayPause()
                PIP_ACTION_REWIND -> playerViewModel.seekBy(-PIP_SEEK_STEP_MS)
                PIP_ACTION_FORWARD -> playerViewModel.seekBy(PIP_SEEK_STEP_MS)
            }
            updatePipParams()
        }
    }
    val filter = IntentFilter().apply {
        addAction(PIP_ACTION_TOGGLE)
        addAction(PIP_ACTION_REWIND)
        addAction(PIP_ACTION_FORWARD)
    }
    ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    pipActionReceiver = receiver
}

internal fun PlayerActivity.unregisterPipActionReceiver() {
    val receiver = pipActionReceiver ?: return
    pipActionReceiver = null
    runCatching { unregisterReceiver(receiver) }
        .onFailure { RavenLog.w("PlayerPip", "Unable to unregister PiP action receiver") }
}

/** Custom PiP actions (rewind / play-pause / forward), rebuilt whenever PiP params refresh. */
@RequiresApi(Build.VERSION_CODES.O)
internal fun PlayerActivity.buildPipActions(isPlaying: Boolean): List<RemoteAction> = listOf(
    pipAction(android.R.drawable.ic_media_rew, "快退 10 秒", PIP_ACTION_REWIND, 1),
    pipAction(
        if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
        if (isPlaying) "暂停" else "播放",
        PIP_ACTION_TOGGLE,
        2,
    ),
    pipAction(android.R.drawable.ic_media_ff, "快进 10 秒", PIP_ACTION_FORWARD, 3),
)

@RequiresApi(Build.VERSION_CODES.O)
private fun PlayerActivity.pipAction(iconRes: Int, label: String, action: String, requestCode: Int): RemoteAction {
    val intent = Intent(action).setPackage(packageName)
    val pendingIntent = PendingIntent.getBroadcast(
        this,
        requestCode,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    return RemoteAction(Icon.createWithResource(this, iconRes), label, label, pendingIntent)
}
