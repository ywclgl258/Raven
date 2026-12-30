package com.raven.app.v2

import com.raven.app.RavenApplication
import com.raven.app.SiteBootstrap
import com.raven.app.SiteStartup
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.SiteCookieJar
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.feature.settings.AppLockSessionCoordinator
import com.raven.app.feature.settings.AppLockSessionState
import com.raven.app.shared.bridge.HostAccount
import kotlinx.coroutines.flow.first
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.koin.android.ext.android.getKoin

/** Only the encrypted Android jar can resolve expiry, path and account scope. No cookie cache. */
internal class AndroidPageAccounts(private val app: RavenApplication) {
    private val graph = app.getKoin()
    private val store by lazy { graph.get<SiteSessionStore>() }
    private val jar by lazy { graph.get<SiteCookieJar>() }
    private val lock by lazy { graph.get<AppLockSessionCoordinator>() }
    private val sites by lazy { graph.get<SiteBootstrap>() }

    suspend fun prepare(site: SiteId) {
        val state = lock.state.value
        if (!state.allowsOwnerAccess || state.safeCoverMode || store.getCookies(site.accountId).isEmpty()) return
        val epoch = store.authEpoch(site.accountId)
        app.requestPlatformSites()
        check(sites.state.first { it != SiteStartup.LOADING } == SiteStartup.READY) { "站点会话暂不可用" }
        check(state == lock.state.value && epoch == store.authEpoch(site.accountId)) { "站点会话已切换" }
    }

    private data class Snapshot(val lock: AppLockSessionState, val epoch: Long, val generation: Long)
    private val versions = mutableMapOf<SiteId, Snapshot>()

    @Synchronized
    private fun generation(account: SiteId, state: AppLockSessionState, epoch: Long): Long {
        val current = versions[account]
        if (current != null && current.lock == state && current.epoch == epoch) return current.generation
        val next = (current?.generation ?: 0L) + 1L
        versions[account] = Snapshot(state, epoch, next)
        return next
    }

    fun read(siteId: String, pageUrl: String, api: Boolean): HostAccount {
        val site = SiteId(siteId)
        val account = site.accountId
        val state = lock.state.value
        if (!state.allowsOwnerAccess || state.safeCoverMode) return HostAccount(0L)
        val epoch = store.authEpoch(account)
        val token = if (api) store.getBearerToken(account)?.takeIf(String::isNotBlank) else null
        val values = if (!api && store.getCookies(account).isNotEmpty()) {
            check(sites.state.value == SiteStartup.READY) { "站点会话未就绪" }
            jar.loadForAccount(site, pageUrl.toHttpUrl(), epoch).associate { it.name to it.value }
        } else {
            emptyMap()
        }
        check(state == lock.state.value && epoch == store.authEpoch(account)) { "站点会话已切换" }
        return HostAccount(generation(account, state, epoch), values, token)
    }
}
