package com.raven.app.feature.browse

import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

private val SitePlugin.usesCredentials: Boolean
    get() = authProvider.mode != AuthMode.None || authProvider.requiresAuthGate || descriptor.sections.any { it.requiresAuth }

internal fun SiteSessionStore?.browseEpoch(plugin: SitePlugin?): Long =
    if (this != null && plugin?.usesCredentials == true) authEpoch(plugin.id) else 0L

internal fun SiteSessionStore?.browseEpochFlow(plugin: SitePlugin?): Flow<Long> =
    if (this != null && plugin?.usesCredentials == true) authEpochFlow(plugin.id) else flowOf(0L)
