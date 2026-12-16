package com.raven.app.core.security

import android.content.Context
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteLoginResult
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json

/**
 * Unified per-site encrypted credential & session vault implementing [SiteSessionStore].
 *
 * Encrypts ALL site cookies, Bearer JWTs, usernames, and secrets across ALL auth-capable sites
 * (`r34v`, `hanime1`, `iwara`, `ehentai`, `exhentai`, and any future plugin) with AES-256-GCM
 * (12-byte IV, 128-bit auth tag, per-site AAD binding) and **zero plaintext fallback**.
 *
 * Maintains a monotonically increasing per-site [authEpoch] so in-flight authenticated requests
 * can cancel or reject stale responses whenever login/logout/cookie state changes. Credential
 * storage lives in [SessionCredentialStore]; challenge sessions in [ChallengeSessionStore].
 */
class SessionVault(
    private val cipher: VaultCipher,
    private val storage: VaultStorage,
) : SiteSessionStore {

    constructor(
        context: Context,
        prefsName: String = DEFAULT_PREFS_NAME,
        keyAlias: String = AndroidKeyStoreVaultCipher.DEFAULT_KEY_ALIAS,
    ) : this(
        cipher = AndroidKeyStoreVaultCipher(keyAlias),
        storage = SharedPreferencesVaultStorage(
            context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE),
        ),
    )

    private val lock = Any()
    private val credentials = SessionCredentialStore(storage, ::seal, ::open, lock)
    private val challengeStore = ChallengeSessionStore(
        storage = storage,
        json = Json { ignoreUnknownKeys = true },
        seal = { plaintext, associatedData -> seal(plaintext, associatedData) },
        open = { sealed, associatedData -> open(sealed, associatedData) },
        lock = lock,
    )

    /**
     * Encrypts [plaintext] directly with AES-256-GCM and optional [associatedData], returning Base64.
     * Never falls back to plaintext.
     */
    fun seal(plaintext: String, associatedData: String = ""): String {
        val plainBytes = plaintext.toByteArray(Charsets.UTF_8)
        val aadBytes = associatedData.toByteArray(Charsets.UTF_8)
        return try {
            Base64Codec.encode(cipher.encrypt(plainBytes, aadBytes))
        } finally {
            plainBytes.fill(0)
        }
    }

    /**
     * Authenticates and decrypts a Base64-encoded AES-256-GCM payload produced by [seal].
     * Throws [SessionVaultException] on tampering, truncation, key mismatch, or AAD mismatch.
     */
    fun open(sealed: String, associatedData: String = ""): String {
        val raw = try {
            Base64Codec.decode(sealed)
        } catch (e: IllegalArgumentException) {
            throw SessionVaultException("Vault payload is not valid Base64", e)
        }
        val aadBytes = associatedData.toByteArray(Charsets.UTF_8)
        val decrypted = cipher.decrypt(raw, aadBytes)
        return try {
            String(decrypted, Charsets.UTF_8)
        } finally {
            decrypted.fill(0)
        }
    }

    override fun commitSiteLogin(siteId: SiteId, epoch: Long, result: SiteLoginResult): Boolean =
        credentials.commitSiteLogin(siteId, epoch, result)

    override fun getCookies(siteId: SiteId): Map<String, String> = credentials.getCookies(siteId)

    override fun saveCookies(siteId: SiteId, cookies: Map<String, String>) =
        credentials.saveCookies(siteId, cookies)

    override fun removeCookies(siteId: SiteId, names: Set<String>) = credentials.removeCookies(siteId, names)

    override fun replaceCookies(siteId: SiteId, cookies: Map<String, String>) =
        credentials.replaceCookies(siteId, cookies)

    override fun getBearerToken(siteId: SiteId): String? = credentials.getBearerToken(siteId)

    override fun saveBearerToken(siteId: SiteId, token: String, username: String?) =
        credentials.saveBearerToken(siteId, token, username)

    override fun getUsername(siteId: SiteId): String? = credentials.getUsername(siteId)

    override fun saveUsername(siteId: SiteId, username: String?) = credentials.saveUsername(siteId, username)

    override fun getSecret(siteId: SiteId, key: String): String? = credentials.getSecret(siteId, key)

    override fun saveSecret(siteId: SiteId, key: String, value: String?) =
        credentials.saveSecret(siteId, key, value)

    override fun storeSessionSnapshotIfEpoch(
        siteId: SiteId,
        expectedEpoch: Long,
        cookies: Map<String, String>,
        secrets: Map<String, String?>,
        bumpEpoch: Boolean,
    ): Boolean = credentials.storeSessionSnapshotIfEpoch(siteId, expectedEpoch, cookies, secrets, bumpEpoch)

    override fun updateSessionSnapshotWithoutEpochBump(
        siteId: SiteId,
        cookies: Map<String, String>,
        secrets: Map<String, String?>,
    ) {
        storeSessionSnapshot(siteId, cookies, secrets, bumpEpoch = false)
    }

    override fun storeSessionSnapshot(
        siteId: SiteId,
        cookies: Map<String, String>,
        secrets: Map<String, String?>,
        bumpEpoch: Boolean,
    ) {
        credentials.storeSessionSnapshot(siteId, cookies, secrets, bumpEpoch)
    }

    override fun clearSite(siteId: SiteId) { credentials.clearSite(siteId) }

    override fun clearIfCurrent(siteId: SiteId, expectedEpoch: Long, expired: Boolean) =
        credentials.clearSite(siteId, expectedEpoch, expired)

    override fun sessionExpired(siteId: SiteId) = credentials.sessionExpired(siteId)

    override fun authEpoch(siteId: SiteId): Long = credentials.epoch(siteId)

    override fun authEpochFlow(siteId: SiteId): StateFlow<Long> = credentials.epochFlow(siteId)

    override fun hasSession(siteId: SiteId): Boolean = credentials.hasAnySession(siteId)

    override fun getChallengeSession(siteId: SiteId): ChallengeSession? = challengeStore.get(siteId)

    override fun saveChallengeSession(siteId: SiteId, session: ChallengeSession) =
        challengeStore.save(siteId, session)

    override fun clearChallengeSession(siteId: SiteId) = challengeStore.clear(siteId)

    override fun listChallengeSiteIds(): Set<SiteId> = challengeStore.listActive()

    override fun challengeEpoch(siteId: SiteId): Long = challengeStore.epoch(siteId)

    override fun challengeEpochFlow(siteId: SiteId): StateFlow<Long> = challengeStore.epochFlow(siteId)

    override fun clearChallengeSessionIfUnchanged(
        siteId: SiteId,
        expectedUpdatedAt: Long,
        expectedClearanceCookie: String,
    ): Boolean = challengeStore.clearIfUnchanged(siteId, expectedUpdatedAt, expectedClearanceCookie)

    /** Clears in-memory cache so the next read decrypts fresh ciphertext from [storage]. */
    fun evictMemoryCache() {
        synchronized(lock) {
            credentials.evictRecords()
            challengeStore.evict()
        }
    }

    /** Logout-all: clear challenge records, then durably wipe credentials and notify listeners. */
    fun clearAll() {
        synchronized(lock) { challengeStore.clearAll() }
        credentials.clearAll(storage)
    }

    /**
     * Registers a callback invoked whenever [siteId]'s auth epoch moves, so account-derived caches
     * (signed media URLs, URL-keyed HTTP response bodies) can be dropped. Registered by
     * `:core:network` at wiring time; kept here so every plugin login/import/logout path is covered
     * without each plugin knowing about the network layer.
     */
    fun addAccountChangeListener(listener: (SiteId) -> Unit) = credentials.addListener(listener)

    companion object {
        const val DEFAULT_PREFS_NAME: String = "raven_session_vault_v1"
        internal const val KEY_PREFIX: String = "vault:v1:"
        private const val AAD_PREFIX: String = "raven-session-vault:v1:"
        private const val CHALLENGE_KEY_PREFIX: String = "challenge:v1:"
        private const val CHALLENGE_AAD_PREFIX: String = "raven-challenge-session:v1:"

        /** All 5 auth-capable live sites protected by [SessionVault]. */
        val AUTH_CAPABLE_SITES: Set<SiteId> = setOf(
            SiteId.R34V,
            SiteId.HANIME1,
            SiteId.IWARA,
            SiteId.EHENTAI,
            SiteId.EXHENTAI,
        )

        internal fun storageKey(siteId: SiteId): String = "$KEY_PREFIX${siteId.value}"
        internal fun aadFor(siteId: SiteId): String = "$AAD_PREFIX${siteId.value}"
        internal fun challengeStorageKey(siteId: SiteId): String = "$CHALLENGE_KEY_PREFIX${siteId.value}"
        internal fun challengeAadFor(siteId: SiteId): String = "$CHALLENGE_AAD_PREFIX${siteId.value}"
    }
}
