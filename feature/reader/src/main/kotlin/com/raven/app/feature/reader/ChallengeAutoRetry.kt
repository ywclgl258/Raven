package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import org.koin.core.context.GlobalContext

/**
 * Reloads the failed gallery/reader page as soon as the user completes a visible challenge.
 * Only active while the screen is actually showing the challenge error, and debounced so several
 * concurrent 403s collapse into one retry.
 *
 * The session store resolves softly from the global Koin context so previews and screenshot tests
 * without a started Koin application remain no-ops.
 */
@Composable
internal fun ChallengeAutoRetry(
    siteId: SiteId?,
    target: String,
    challengeRequired: Boolean,
    onRetry: () -> Unit,
    sessionStore: SiteSessionStore? = GlobalContext.getOrNull()?.getOrNull(),
) {
    if (siteId == null || !challengeRequired || sessionStore == null) return
    val retry by rememberUpdatedState(onRetry)
    val owner = LocalLifecycleOwner.current
    val failedAt = rememberSaveable(siteId.value, target) { sessionStore.challengeEpoch(siteId) }
    LaunchedEffect(siteId, target, sessionStore, owner) {
        sessionStore.awaitChallengePass(siteId, failedAt)
        owner.lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
        if (sessionStore.getChallengeSession(siteId)?.isValid() == true) retry()
    }
}

@OptIn(FlowPreview::class)
internal suspend fun SiteSessionStore.awaitChallengePass(siteId: SiteId, failedAt: Long) {
    challengeEpochFlow(siteId).debounce(250L).first { epoch ->
        epoch != failedAt && getChallengeSession(siteId)?.isValid() == true
    }
}
