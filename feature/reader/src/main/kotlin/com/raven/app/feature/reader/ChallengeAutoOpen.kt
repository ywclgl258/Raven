package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeAutoOpenGate
import com.raven.app.core.sitespi.SiteSessionStore
import org.koin.core.context.GlobalContext

/**
 * Opens the visible verification page once when a challenge blocks the reader and no session exists.
 *
 * The page stays a real browser visit: the user completes it (or Cloudflare's own non-interactive
 * check does), the verification activity saves `cf_clearance`, and [ChallengeAutoRetry] reloads the
 * failed page. This only removes the manual "open verification" step; it never solves a challenge.
 */
@Composable
internal fun ChallengeAutoOpen(
    siteId: SiteId?,
    challengeRequired: Boolean,
    onOpen: (SiteId) -> Unit,
    sessionStore: SiteSessionStore? = GlobalContext.getOrNull()?.getOrNull(),
    gate: ChallengeAutoOpenGate = ChallengeAutoOpenGate.shared,
) {
    val open by rememberUpdatedState(onOpen)
    LaunchedEffect(siteId, challengeRequired, sessionStore, gate) {
        val id = siteId ?: return@LaunchedEffect
        if (!challengeRequired || sessionStore == null) return@LaunchedEffect
        if (sessionStore.getChallengeSession(id)?.isValid() == true) return@LaunchedEffect
        // Concurrent failures share one challenge state, so only the first caller may open the page.
        if (!gate.tryAcquire(id, System.currentTimeMillis())) return@LaunchedEffect
        open(id)
    }
}
