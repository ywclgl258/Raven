package com.raven.app.feature.browse

import com.raven.app.core.model.SiteCapability
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf

private val SitePlugin.usesCredentials: Boolean
    get() = authProvider.mode != AuthMode.None || authProvider.requiresAuthGate || descriptor.sections.any { it.requiresAuth }

private val SitePlugin.supportsChallenge: Boolean
    get() = descriptor.hasCapability(SiteCapability.CHALLENGE_VERIFICATION)

internal fun SiteSessionStore?.browseEpoch(plugin: SitePlugin?): Long {
    if (this == null || plugin == null) return 0L
    val auth = if (plugin.usesCredentials) authEpoch(plugin.id) else 0L
    val challenge = if (plugin.supportsChallenge) challengeEpoch(plugin.id) else 0L
    return auth + challenge
}

internal fun SiteSessionStore?.browseEpochFlow(plugin: SitePlugin?): Flow<Long> {
    if (this == null || plugin == null) return flowOf(0L)
    val usesAuth = plugin.usesCredentials
    val usesChallenge = plugin.supportsChallenge
    return when {
        !usesAuth && !usesChallenge -> flowOf(0L)
        usesAuth && !usesChallenge -> authEpochFlow(plugin.id)
        !usesAuth && usesChallenge -> challengeEpochFlow(plugin.id)
        // Both counters are monotonically non-decreasing from 0L, so their sum matches browseEpoch()
        // deterministically and advances strictly whenever either session changes.
        else -> combine(authEpochFlow(plugin.id), challengeEpochFlow(plugin.id)) { auth, challenge ->
            auth + challenge
        }.distinctUntilChanged()
    }
}
