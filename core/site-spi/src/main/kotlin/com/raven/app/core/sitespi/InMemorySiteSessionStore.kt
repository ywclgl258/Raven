package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Thread-safe pure-JVM implementation of [SiteSessionStore] for unit tests and offline fixtures.
 */
class InMemorySiteSessionStore : SiteSessionStore {
    private class SiteBucket {
        val cookies = LinkedHashMap<String, String>()
        var expiredEpoch: Long? = null
        var bearerToken: String? = null
        var username: String? = null
        val secrets = LinkedHashMap<String, String>()
        val epochFlow = MutableStateFlow(0L)
        var epoch: Long
            get() = epochFlow.value
            set(value) { epochFlow.value = value }
    }

    private val lock = Any()
    private val buckets = HashMap<SiteId, SiteBucket>()
    private val challengeSessions = HashMap<SiteId, ChallengeSession>()
    private val challengeEpochFlows = HashMap<SiteId, MutableStateFlow<Long>>()

    // All keys normalize to accountId so EH/EX share one bucket and one epoch, exactly like SessionVault.
    fun loginResult(siteId: SiteId): SiteLoginResult = synchronized(lock) {
        val account = bucket(siteId)
        SiteLoginResult(account.username, account.bearerToken, account.cookies.toMap(), account.secrets.toMap())
    }

    private fun bucket(siteId: SiteId): SiteBucket = buckets.getOrPut(siteId.accountId) { SiteBucket() }

    override fun getCookies(siteId: SiteId): Map<String, String> = synchronized(lock) {
        buckets[siteId.accountId]?.cookies?.toMap().orEmpty()
    }

    override fun saveCookies(siteId: SiteId, cookies: Map<String, String>) {
        synchronized(lock) {
            if (cookies.isEmpty()) return
            val b = bucket(siteId)
            b.cookies.putAll(cookies)
            b.epoch++
        }
    }

    override fun removeCookies(siteId: SiteId, names: Set<String>) {
        synchronized(lock) {
            if (names.isEmpty()) return
            val b = buckets[siteId.accountId] ?: return
            var removedAny = false
            for (name in names) {
                if (b.cookies.remove(name) != null) removedAny = true
            }
            if (removedAny) b.epoch++
        }
    }

    override fun getBearerToken(siteId: SiteId): String? = synchronized(lock) {
        buckets[siteId.accountId]?.bearerToken
    }

    override fun commitSiteLogin(siteId: SiteId, epoch: Long, result: SiteLoginResult): Boolean = synchronized(lock) {
        val account = bucket(siteId)
        if (account.epoch != epoch) return false
        require(result.cookies.isNotEmpty() || !result.bearerToken.isNullOrBlank())
        account.cookies.clear()
        account.cookies.putAll(result.cookies)
        account.secrets.clear()
        account.secrets.putAll(result.secrets)
        account.username = result.username
        account.bearerToken = result.bearerToken
        account.epoch++
        true
    }

    override fun saveBearerToken(siteId: SiteId, token: String, username: String?) {
        synchronized(lock) {
            val b = bucket(siteId)
            b.bearerToken = token
            if (username != null) b.username = username
            b.epoch++
        }
    }

    override fun getUsername(siteId: SiteId): String? = synchronized(lock) {
        buckets[siteId.accountId]?.username
    }

    override fun saveUsername(siteId: SiteId, username: String?) {
        synchronized(lock) {
            val b = bucket(siteId)
            b.username = username
        }
    }

    override fun getSecret(siteId: SiteId, key: String): String? = synchronized(lock) {
        buckets[siteId.accountId]?.secrets?.get(key)
    }

    override fun saveSecret(siteId: SiteId, key: String, value: String?) {
        synchronized(lock) {
            val b = bucket(siteId)
            if (value == null) {
                if (b.secrets.remove(key) != null) b.epoch++
            } else {
                b.secrets[key] = value
                b.epoch++
            }
        }
    }

    override fun clearSite(siteId: SiteId) {
        synchronized(lock) {
            val b = bucket(siteId)
            b.cookies.clear()
            b.bearerToken = null
            b.username = null
            b.secrets.clear()
            b.epoch++
        }
    }

    override fun clearIfCurrent(siteId: SiteId, expectedEpoch: Long, expired: Boolean): Boolean = synchronized(lock) {
        val account = bucket(siteId)
        if (account.epoch != expectedEpoch) return false
        account.expiredEpoch = (expectedEpoch + 1).takeIf { expired }
        clearSite(siteId)
        true
    }

    override fun sessionExpired(siteId: SiteId): Boolean = synchronized(lock) {
        bucket(siteId).run { expiredEpoch == epoch }
    }

    override fun authEpoch(siteId: SiteId): Long = synchronized(lock) {
        buckets[siteId.accountId]?.epoch ?: 0L
    }

    override fun authEpochFlow(siteId: SiteId): StateFlow<Long> = synchronized(lock) {
        bucket(siteId).epochFlow.asStateFlow()
    }

    override fun getChallengeSession(siteId: SiteId): ChallengeSession? = synchronized(lock) {
        challengeSessions[siteId]?.takeIf { it.isValid() }
    }

    override fun saveChallengeSession(siteId: SiteId, session: ChallengeSession) {
        synchronized(lock) {
            if (session.isValid()) {
                challengeSessions[siteId] = session
            } else {
                challengeSessions.remove(siteId)
            }
            bumpChallengeEpochLocked(siteId)
        }
    }

    override fun clearChallengeSession(siteId: SiteId) {
        synchronized(lock) {
            challengeSessions.remove(siteId)
            bumpChallengeEpochLocked(siteId)
        }
    }

    override fun listChallengeSiteIds(): Set<SiteId> = synchronized(lock) {
        challengeSessions.filterValues { it.isValid() }.keys.toSet()
    }

    override fun challengeEpoch(siteId: SiteId): Long = synchronized(lock) {
        challengeEpochFlows[siteId]?.value ?: 0L
    }

    override fun challengeEpochFlow(siteId: SiteId): StateFlow<Long> = synchronized(lock) {
        challengeEpochFlowLocked(siteId).asStateFlow()
    }

    override fun clearChallengeSessionIfUnchanged(
        siteId: SiteId,
        expectedUpdatedAt: Long,
        expectedClearanceCookie: String,
    ): Boolean = synchronized(lock) {
        val current = challengeSessions[siteId] ?: return@synchronized false
        if (current.updatedAt != expectedUpdatedAt || current.clearanceCookie != expectedClearanceCookie) {
            return@synchronized false
        }
        challengeSessions.remove(siteId)
        bumpChallengeEpochLocked(siteId)
        true
    }

    private fun challengeEpochFlowLocked(siteId: SiteId): MutableStateFlow<Long> =
        challengeEpochFlows.getOrPut(siteId) { MutableStateFlow(0L) }

    private fun bumpChallengeEpochLocked(siteId: SiteId) {
        val flow = challengeEpochFlowLocked(siteId)
        flow.value += 1L
    }

    /**
     * Single locked write: cookie summary + secrets refresh with NO epoch increment.
     * The caller guarantees the summary is value-identical (expiry-only renewal).
     */
    override fun updateSessionSnapshotWithoutEpochBump(
        siteId: SiteId,
        cookies: Map<String, String>,
        secrets: Map<String, String?>,
    ) {
        synchronized(lock) {
            val b = bucket(siteId)
            if (cookies != b.cookies) {
                b.cookies.clear()
                b.cookies.putAll(cookies)
            }
            for ((key, value) in secrets) {
                if (value == null) b.secrets.remove(key) else b.secrets[key] = value
            }
        }
    }
}

