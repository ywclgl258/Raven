package com.raven.app.core.security

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Encrypted, non-account challenge-session bucket owned by [SessionVault].
 *
 * Callers must pass the vault's shared monitor so challenge reads/writes, [SessionVault.clearAll]
 * and [SessionVault.evictMemoryCache] stay mutually consistent. `synchronized` is reentrant, so
 * the bucket can lock the same monitor without deadlocking.
 *
 * Challenge epochs are independent of `authEpoch`: bumping them must never cancel in-flight
 * authenticated requests.
 */
internal class ChallengeSessionStore(
    private val storage: VaultStorage,
    private val json: Json,
    private val seal: (plaintext: String, associatedData: String) -> String,
    private val open: (sealed: String, associatedData: String) -> String,
    private val lock: Any,
) {
    @Serializable
    private data class Record(
        val clearanceCookie: String = "",
        val userAgent: String = "",
        val updatedAt: Long = 0L,
        val issuingOrigin: String? = null,
        val secChUa: String? = null,
        val secChUaMobile: String? = null,
        val secChUaPlatform: String? = null,
    ) {
        fun toSession(): ChallengeSession? = ChallengeSession(
            clearanceCookie = clearanceCookie,
            userAgent = userAgent,
            updatedAt = updatedAt,
            issuingOrigin = issuingOrigin,
            secChUa = secChUa,
            secChUaMobile = secChUaMobile,
            secChUaPlatform = secChUaPlatform,
        ).takeIf { it.isValid() }
    }

    private val cache = HashMap<SiteId, ChallengeSession?>()
    private val epochFlows = HashMap<SiteId, MutableStateFlow<Long>>()

    fun get(siteId: SiteId): ChallengeSession? = synchronized(lock) {
        if (cache.containsKey(siteId)) return@synchronized cache[siteId]?.takeIf { it.isValid() }
        val encoded = storage.getString(SessionVault.challengeStorageKey(siteId))
        if (encoded == null) {
            cache[siteId] = null
            return@synchronized null
        }
        val decoded = runCatching {
            val plaintext = open(encoded, SessionVault.challengeAadFor(siteId))
            json.decodeFromString<Record>(plaintext).toSession()
        }.getOrNull()
        cache[siteId] = decoded
        decoded
    }

    fun save(siteId: SiteId, session: ChallengeSession) {
        if (!session.isValid()) {
            clear(siteId)
            return
        }
        synchronized(lock) {
            val payload = json.encodeToString(
                Record(
                    clearanceCookie = session.clearanceCookie,
                    userAgent = session.userAgent,
                    updatedAt = session.updatedAt,
                    issuingOrigin = session.issuingOrigin,
                    secChUa = session.secChUa,
                    secChUaMobile = session.secChUaMobile,
                    secChUaPlatform = session.secChUaPlatform,
                ),
            )
            storage.putString(
                SessionVault.challengeStorageKey(siteId),
                seal(payload, SessionVault.challengeAadFor(siteId)),
            )
            cache[siteId] = session
            bumpEpochLocked(siteId)
        }
    }

    fun clear(siteId: SiteId) {
        synchronized(lock) {
            cache.remove(siteId)
            storage.remove(SessionVault.challengeStorageKey(siteId))
            bumpEpochLocked(siteId)
        }
    }

    fun clearIfUnchanged(
        siteId: SiteId,
        expectedUpdatedAt: Long,
        expectedClearanceCookie: String,
    ): Boolean = synchronized(lock) {
        val current = get(siteId) ?: return@synchronized false
        if (current.updatedAt != expectedUpdatedAt || current.clearanceCookie != expectedClearanceCookie) {
            return@synchronized false
        }
        cache.remove(siteId)
        storage.remove(SessionVault.challengeStorageKey(siteId))
        bumpEpochLocked(siteId)
        true
    }

    fun listActive(): Set<SiteId> = synchronized(lock) {
        val result = LinkedHashSet<SiteId>()
        for (key in storage.keysWithPrefix(CHALLENGE_KEY_PREFIX)) {
            val rawId = key.removePrefix(CHALLENGE_KEY_PREFIX)
            if (rawId.isBlank()) continue
            val siteId = runCatching { SiteId.of(rawId) }.getOrNull() ?: continue
            if (get(siteId) != null) result.add(siteId)
        }
        for ((siteId, session) in cache) {
            if (session?.isValid() == true) result.add(siteId)
        }
        result
    }

    fun epoch(siteId: SiteId): Long = synchronized(lock) {
        epochFlows[siteId]?.value ?: 0L
    }

    fun epochFlow(siteId: SiteId): StateFlow<Long> = synchronized(lock) {
        epochFlowLocked(siteId).asStateFlow()
    }

    fun evict() {
        synchronized(lock) { cache.clear() }
    }

    /** Clears cached records before [SessionVault.clearAll] wipes the backing storage. */
    fun clearAll() {
        synchronized(lock) {
            val siteIds = LinkedHashSet<SiteId>()
            siteIds.addAll(cache.keys)
            for (key in storage.keysWithPrefix(CHALLENGE_KEY_PREFIX)) {
                val rawId = key.removePrefix(CHALLENGE_KEY_PREFIX)
                if (rawId.isNotBlank()) runCatching { SiteId.of(rawId) }.getOrNull()?.let(siteIds::add)
            }
            cache.clear()
            for (siteId in siteIds) bumpEpochLocked(siteId)
        }
    }

    private fun epochFlowLocked(siteId: SiteId): MutableStateFlow<Long> =
        epochFlows.getOrPut(siteId) { MutableStateFlow(0L) }

    private fun bumpEpochLocked(siteId: SiteId) {
        epochFlowLocked(siteId).value += 1L
    }

    private companion object {
        const val CHALLENGE_KEY_PREFIX: String = "challenge:v1:"
    }
}
