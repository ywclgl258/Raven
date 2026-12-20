package com.raven.app.core.media.storage

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Guest cookies alone do not indicate a login. An unknown session must never be cached as public. */
suspend fun hasActiveAccountSession(
    plugin: SitePlugin?,
    sessionStore: SiteSessionStore?,
    ioDispatcher: CoroutineDispatcher,
): Boolean = withContext(ioDispatcher) {
    if (plugin == null) return@withContext true
    try {
        val accountId = plugin.id.accountId
        val provider = plugin.authProvider
        !sessionStore?.getBearerToken(accountId).isNullOrBlank() ||
            !sessionStore?.getUsername(accountId).isNullOrBlank() ||
            sessionStore?.sessionExpired(accountId) == true ||
            (provider.mode != AuthMode.None && provider.currentAuthState().let { it.isAuthenticated || it.sessionExpired })
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        RavenLog.w("SnapshotCache", "Skipping cache after auth lookup failed (${error.javaClass.simpleName})")
        true
    }
}

data class DetailCacheAccess(
    val authEpoch: Long,
    val pluginVersion: Long,
    val incognito: Boolean,
    val allowDisk: Boolean,
)

suspend fun resolveDetailCacheAccess(
    siteId: SiteId,
    mediaId: String,
    plugin: SitePlugin?,
    pluginVersion: Long,
    settings: AppSettings?,
    sessionStore: SiteSessionStore?,
    privateLibrary: PrivateLibraryAccess?,
    ioDispatcher: CoroutineDispatcher,
): DetailCacheAccess {
    val epoch = sessionStore?.authEpoch(siteId) ?: 0L
    val visibility = privateLibrary?.snapshot(includeUnlocked = false)
    val restricted = settings == null || settings.isIncognitoForSite(siteId) || siteId in settings.hiddenSiteIds ||
        (privateLibrary != null && visibility?.allowsMedia(siteId, mediaId) != true)
    val profile = plugin?.descriptor?.networkProfile
    val allowDisk = !restricted && profile != null && !profile.disableFeedSnapshot && !profile.requiresAuthGate &&
        !plugin.authProvider.requiresAuthGate && !hasActiveAccountSession(plugin, sessionStore, ioDispatcher)
    return DetailCacheAccess(epoch, pluginVersion, restricted, allowDisk)
}
