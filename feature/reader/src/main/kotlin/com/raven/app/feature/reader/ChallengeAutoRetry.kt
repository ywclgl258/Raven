package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import org.koin.core.context.GlobalContext

/**
 * Reloads the failed gallery/reader page as soon as the user completes a visible challenge.
 * Only active while the screen is actually showing the challenge error, and debounced so several
 * concurrent 403s collapse into one retry.
 *
 * The session store resolves softly from the global Koin context so previews and screenshot tests
 * without a started Koin application remain no-ops.
 */
@OptIn(FlowPreview::class)
@Composable
internal fun ChallengeAutoRetry(
    siteId: SiteId?,
    challengeRequired: Boolean,
    onRetry: () -> Unit,
    sessionStore: SiteSessionStore? = GlobalContext.getOrNull()?.getOrNull(),
) {
    val retry by rememberUpdatedState(onRetry)
    LaunchedEffect(siteId, challengeRequired, sessionStore) {
        if (siteId == null || !challengeRequired || sessionStore == null) return@LaunchedEffect
        sessionStore.challengeEpochFlow(siteId)
            .drop(1)
            .debounce(250L)
            .collect { retry() }
    }
}
