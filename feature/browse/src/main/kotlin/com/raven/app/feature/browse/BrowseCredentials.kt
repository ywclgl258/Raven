package com.raven.app.feature.browse

import com.raven.app.core.model.SiteCapability
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.scan

private val SitePlugin.usesCredentials: Boolean
    get() = authProvider.mode != AuthMode.None || authProvider.requiresAuthGate || descriptor.sections.any { it.requiresAuth }

private val SitePlugin.supportsChallenge: Boolean
    get() = descriptor.hasCapability(SiteCapability.CHALLENGE_VERIFICATION)

internal fun SiteSessionStore?.browseEpoch(plugin: SitePlugin?): Long =
    if (this != null && plugin?.usesCredentials == true) authEpoch(plugin.id) else 0L

internal fun SiteSessionStore?.browseEpochFlow(plugin: SitePlugin?): Flow<Long> {
    if (this == null || plugin == null) return flowOf(0L)
    val flows = buildList {
        if (plugin.usesCredentials) add(authEpochFlow(plugin.id))
        if (plugin.supportsChallenge) add(challengeEpochFlow(plugin.id))
    }
    return when (flows.size) {
        0 -> flowOf(0L)
        1 -> flows[0]
        // Two independent counters must not collide into one `Long`; fold every emission into a
        // monotonically increasing sequence so the load key always changes after verification.
        else -> merge(flows[0], flows[1]).drop(2).scan(0L) { acc, _ -> acc + 1 }
    }
}
