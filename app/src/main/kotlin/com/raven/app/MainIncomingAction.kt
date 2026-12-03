package com.raven.app

import android.content.Intent
import com.raven.app.core.media.download.VideoDownloadService
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.sitespi.SiteRegistry

internal data class PendingActions(
    val route: RavenRoute? = null,
    val share: SharedLinkPrompt? = null,
    val audio: Boolean = false,
) {
    fun toSnapshot() = PendingHostState(route, share?.rawText, audio)
}

internal class MainIncomingAction(
    val proof: ByteArray,
    val update: (PendingActions) -> PendingActions,
    val consume: () -> Unit = {},
)

internal fun mainIncomingAction(intent: Intent, expected: ByteArray?, registry: SiteRegistry): MainIncomingAction? {
    if (intent.getBooleanExtra(VideoDownloadService.EXTRA_OPEN_DOWNLOADS, false)) {
        return MainIncomingAction(mainLaunchProof("downloads"), { it.copy(route = RavenRoute.Downloads()) }) {
            intent.removeExtra(VideoDownloadService.EXTRA_OPEN_DOWNLOADS)
        }
    }
    if (intent.getBooleanExtra(AudioPlaybackController.EXTRA_OPEN_ACTIVE_AUDIO_WORK, false)) {
        return MainIncomingAction(mainLaunchProof("audio"), { it.copy(audio = true) }) {
            intent.removeExtra(AudioPlaybackController.EXTRA_OPEN_ACTIVE_AUDIO_WORK)
        }
    }
    if (intent.action == RavenUpdateNotifications.ACTION_OPEN_INBOX) {
        return MainIncomingAction(mainLaunchProof("inbox"), { it.copy(route = RavenRoute.GlobalInbox) }) {
            intent.action = null
        }
    }
    val route = if (expected == null) MainActivityIntentContract.parseNavigateRoute(intent)
        else MainActivityIntentContract.recoverAuthorizedRoute(intent, expected)
    if (route != null) {
        val proof = MainActivityIntentContract.navigationRecoveryProof(intent) ?: return null
        return MainIncomingAction(proof, { it.copy(route = route) }) {
            intent.removeExtra(MainActivityIntentContract.EXTRA_NAVIGATE_ROUTE)
        }
    }
    val share = MainActivityIntentContract.extractSharedText(intent) ?: return null
    val prompt = registry.sharedLinkPrompt(share)
    return MainIncomingAction(mainLaunchProof("share", share), { it.copy(share = prompt) })
}
