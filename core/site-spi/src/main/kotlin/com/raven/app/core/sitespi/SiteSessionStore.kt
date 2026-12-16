package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Isolated non-account anti-bot challenge session (Strategy C1).
 *
 * Stored separately from account cookies/tokens in encrypted storage and NEVER exported to backups.
 * Only the single non-identity [COOKIE_NAME] (`cf_clearance`) cookie and matching WebView [userAgent]
 * may be attached to sites declaring `SiteCapability.CHALLENGE_VERIFICATION`.
 *
 * [issuingOrigin] is the canonical HTTPS origin of the WebView page that supplied the cookie.
 * Legacy records decode with a null origin and require fresh verification. WebView exposes the
 * cookie value without its expiry, so Raven also caps the saved session's lifetime locally.
 */
data class ChallengeSession(
    val clearanceCookie: String,
    val userAgent: String,
    val updatedAt: Long = System.currentTimeMillis(),
    val issuingOrigin: String? = null,
    val secChUa: String? = null,
    val secChUaMobile: String? = null,
    val secChUaPlatform: String? = null,
) {
    fun isValid(nowMs: Long = System.currentTimeMillis()): Boolean =
        clearanceCookie.isNotBlank() && userAgent.isNotBlank() && !issuingOrigin.isNullOrBlank() &&
            updatedAt in 1..nowMs && nowMs - updatedAt < MAX_AGE_MS

    companion object {
        const val COOKIE_NAME: String = "cf_clearance"

        /**
         * Cloudflare's default Challenge Passage is 30 minutes and WebView does not expose the
         * cookie's own expiry, so the local cap mirrors that window. A longer cap advertised a
         * session the server had already rejected; a rejected request still clears it immediately.
         */
        private const val MAX_AGE_MS = 30L * 60L * 1_000L
    }
}

/**
 * Per-site encrypted credential & session store contract.
 * Implemented by `:core:security`'s `SessionVault` (AndroidKeyStore AES-256-GCM) in production
 * and by [InMemorySiteSessionStore] in pure-JVM tests.
 *
 * Identity rules (non-negotiable):
 * - Data is keyed by **[SiteId.accountId]**, never by the raw host identity. E-Hentai and ExHentai
 *   are one login (same `ipb_member_id` / `ipb_pass_hash` / `igneous`), so every method below resolves
 *   `siteId.accountId` internally: reading, writing, clearing and bumping the epoch for `exhentai`
 *   affects exactly the `ehentai` bucket. That keeps a single shared [authEpoch] across both hosts,
 *   which is what in-flight request epoch guards compare against.
 * - [authEpoch] increments monotonically on every credential *mutation* (login/logout/import/cookie
 *   value change). Pure expiry renewal of an unchanged cookie value is NOT a mutation and must not
 *   increment the epoch (see [updateSessionSnapshotWithoutEpochBump]) — otherwise every routine
 *   `Set-Cookie` refresh would cancel authenticated requests that are already in flight.
 */
interface SiteSessionStore {
    /** Returns all stored cookie key/value pairs for [siteId] (account identity). */
    fun getCookies(siteId: SiteId): Map<String, String>

    /** Merges [cookies] into the stored cookie bucket for [siteId] and increments [authEpoch]. */
    fun saveCookies(siteId: SiteId, cookies: Map<String, String>)

    /** Removes cookies whose keys are in [names] for [siteId] and increments [authEpoch] if any were removed. */
    fun removeCookies(siteId: SiteId, names: Set<String>)

    /** Atomically replaces the cookie set for [siteId] with [cookies]. */
    fun replaceCookies(siteId: SiteId, cookies: Map<String, String>) {
        val obsolete = getCookies(siteId).keys - cookies.keys
        if (obsolete.isNotEmpty()) removeCookies(siteId, obsolete)
        if (cookies.isNotEmpty()) saveCookies(siteId, cookies)
    }

    fun getBearerToken(siteId: SiteId): String?

    /** Replace the whole candidate login in one write, only while its initiating session is current. */
    fun commitSiteLogin(siteId: SiteId, epoch: Long, result: SiteLoginResult): Boolean = false

    fun saveBearerToken(siteId: SiteId, token: String, username: String? = null)

    fun getUsername(siteId: SiteId): String?

    fun saveUsername(siteId: SiteId, username: String?)

    fun getSecret(siteId: SiteId, key: String): String?

    fun saveSecret(siteId: SiteId, key: String, value: String?)

    /**
     * Compare-and-write credential snapshot: writes [cookies]/[secrets] only if [authEpoch] is still
     * exactly [expectedEpoch], evaluated atomically with the write. Returns true when written.
     *
     * This is the ONLY correct way to apply a `Set-Cookie` that was observed by an in-flight request:
     * the epoch must have been captured BEFORE the request left (dispatch/hop), and the comparison must
     * happen under the same lock as [clearSite] / [saveBearerToken]. Otherwise a response that arrives
     * after a logout would read the *new* epoch, compare equal, and restore the cleared session.
     */
    fun storeSessionSnapshotIfEpoch(
        siteId: SiteId,
        expectedEpoch: Long,
        cookies: Map<String, String>,
        secrets: Map<String, String?>,
        bumpEpoch: Boolean = false,
    ): Boolean {
        if (authEpoch(siteId) != expectedEpoch) return false
        storeSessionSnapshot(siteId, cookies, secrets, bumpEpoch)
        return true
    }

    /**
     * Writes the plain cookie summary plus [secrets] (null value = delete) in ONE record write.
     *
     * [bumpEpoch] MUST be false when the cookie-name -> value summary is unchanged (expiry-only
     * renewal of a `Set-Cookie`) and true for a real credential mutation. Implementations SHOULD
     * override this as a single locked write; the default falls back to the mutating primitives.
     */
    fun storeSessionSnapshot(
        siteId: SiteId,
        cookies: Map<String, String>,
        secrets: Map<String, String?> = emptyMap(),
        bumpEpoch: Boolean = true,
    ) {
        if (!bumpEpoch) updateSessionSnapshotWithoutEpochBump(siteId, cookies, secrets)
        else {
            replaceCookies(siteId, cookies)
            for ((key, value) in secrets) saveSecret(siteId, key, value)
        }
    }

    /**
     * Writes the plain cookie summary plus [secrets] (null value = delete) in ONE atomic record
     * write **without** incrementing [authEpoch].
     *
     * Only valid when the cookie-name -> value summary is unchanged (expiry-only renewal of a
     * `Set-Cookie`); implementations SHOULD override this as a single locked write.
     */
    fun updateSessionSnapshotWithoutEpochBump(
        siteId: SiteId,
        cookies: Map<String, String>,
        secrets: Map<String, String?>,
    ) {
        replaceCookies(siteId, cookies)
        for ((key, value) in secrets) saveSecret(siteId, key, value)
    }

    /** Removes all cookies, tokens, usernames, and secrets belonging to [siteId] and increments [authEpoch]. */
    fun clearSite(siteId: SiteId)

    /** A rejection from an old request must never log out the replacement account. */
    fun clearIfCurrent(siteId: SiteId, expectedEpoch: Long, expired: Boolean = false): Boolean = false
    fun sessionExpired(siteId: SiteId): Boolean = false

    /** Monotonically increasing per-site auth mutation counter (shared by EH/EX via [SiteId.accountId]). */
    fun authEpoch(siteId: SiteId): Long

    /** Emits the current credential version and subsequent account mutations. */
    fun authEpochFlow(siteId: SiteId): Flow<Long>

    /** True when [siteId] holds any cookie or bearer token, i.e. requests may be user-specific. */
    fun hasSession(siteId: SiteId): Boolean =
        getCookies(siteId).isNotEmpty() || !getBearerToken(siteId).isNullOrBlank()

    /** Returns the encrypted non-account challenge session for [siteId], if any. */
    fun getChallengeSession(siteId: SiteId): ChallengeSession? = null

    /** Persists an isolated non-account [ChallengeSession] for [siteId]. */
    fun saveChallengeSession(siteId: SiteId, session: ChallengeSession) {}

    /** Removes any stored [ChallengeSession] for [siteId] without affecting account credentials. */
    fun clearChallengeSession(siteId: SiteId) {}

    /** Lists all [SiteId]s that currently hold an active [ChallengeSession]. */
    fun listChallengeSiteIds(): Set<SiteId> = emptySet()

    /** Monotonically increasing per-site challenge-session counter (independent of [authEpoch]). */
    fun challengeEpoch(siteId: SiteId): Long = 0L

    /** Emits the current challenge-session version and subsequent challenge mutations. */
    fun challengeEpochFlow(siteId: SiteId): Flow<Long> = flowOf(0L)

    /**
     * Compare-and-clear: removes the challenge session only when the stored record still matches
     * [expectedUpdatedAt] and [expectedClearanceCookie]. Returns true when a record was removed.
     */
    fun clearChallengeSessionIfUnchanged(
        siteId: SiteId,
        expectedUpdatedAt: Long,
        expectedClearanceCookie: String,
    ): Boolean = false
}
