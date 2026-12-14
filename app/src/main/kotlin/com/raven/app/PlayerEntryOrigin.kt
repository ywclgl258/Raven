package com.raven.app

import android.content.Context
import android.content.Intent
import com.raven.app.feature.player.PlayerLaunchArgs

// Only on the explicit, non-exported Activity hand-off. Never written by the generic Intent codec.
private const val WATCH_LATER_EPOCH = "com.raven.app.player.WATCH_LATER_EPOCH"

internal fun PlayerLaunchArgs.internalPlayerIntent(context: Context): Intent =
    toIntent(context, PlayerActivity::class.java).also { intent ->
        watchLaterEpoch?.let { intent.putExtra(WATCH_LATER_EPOCH, it) }
    }

internal fun Intent.consumePlayerArgs(): PlayerLaunchArgs? {
    val epoch = getLongExtra(WATCH_LATER_EPOCH, -1L)
    removeExtra(WATCH_LATER_EPOCH)
    val args = PlayerLaunchArgs.fromIntent(this) ?: return null
    return if (epoch >= 0 && component?.className == PlayerActivity::class.java.name) args.fromAccountWatchLater(epoch) else args
}
