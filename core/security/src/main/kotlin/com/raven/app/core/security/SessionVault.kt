package com.raven.app.core.security

import android.content.Context
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.SiteLoginResult
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json

internal object VaultKeys {
    const val DEFAULT_PREFS_NAME: String = "raven_session_vault_v1"
    const val KEY_PREFIX: String = "vault:v1:"
    private const val AAD_PREFIX: String = "raven-session-vault:v1:"
    private const val CHALLENGE_KEY_PREFIX: String = "challenge:v1:"
    private const val CHALLENGE_AAD_PREFIX: String = "raven-challenge-session:v1:"

    fun storageKey(siteId: SiteId): String = "$KEY_PREFIX${siteId.value}"
    fun aadFor(siteId: SiteId): String = "$AAD_PREFIX${siteId.value}"
    fun challengeStorageKey(siteId: SiteId): String = "$CHALLENGE_KEY_PREFIX${siteId.value}"
    fun challengeAadFor(siteId: SiteId): String = "$CHALLENGE_AAD_PREFIX${siteId.value}"
}

private class VaultPayloadCodec(private val cipher: VaultCipher) {
    fun seal(plaintext: String, associatedData: String): String =
        encodeVaultPayload(cipher, plaintext, associatedData)

    fun open(sealed: String, associatedData: String): String =
        decodeVaultPayload(cipher, sealed, associatedData)
}

private fun evictVaultCaches(lock: Any, credentials: SessionCredentialStore, challengeStore: ChallengeSessionStore) {
    synchronized(lock) {
        credentials.evictRecords()
        challengeStore.evict()
    }
}

private fun clearAllVaultData(
    lock: Any,
    storage: VaultStorage,
    credentials: SessionCredentialStore,
    challengeStore: ChallengeSessionStore,
) {
    synchronized(lock) { challengeStore.clearAll() }
    credentials.clearAll(storage)
}

private fun encodeVaultPayload(cipher: VaultCipher, plaintext: String, associatedData: String): String {
    val plainBytes = plaintext.toByteArray(Charsets.UTF_8)
    val aadBytes = associatedData.toByteArray(Charsets.UTF_8)
    return try {
        Base64Codec.encode(cipher.encrypt(plainBytes, aadBytes))
    } finally {
        plainBytes.fill(0)
    }
}

private fun decodeVaultPayload(cipher: VaultCipher, sealed: String, associatedData: String): String {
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

/**
 * Encrypted credential and challenge-session vault for all auth-capable sites.
 *
 * Shares one lock and payload codec across credential and challenge storage so AES-256-GCM
 * payloads (12-byte IV, 128-bit auth tag, per-site AAD binding, no plaintext fallback) stay
 * consistent with a single per-site auth epoch. Implements [SiteSessionStore] by delegating
 * every session operation to [VaultSiteSessionDelegate].
 */
class SessionVault private constructor(
    cipher: VaultCipher,
    private val storage: VaultStorage,
    runtime: VaultRuntime,
) : SiteSessionStore by VaultSiteSessionDelegate(runtime.credentials, runtime.challengeStore) {

    private val lock: Any = runtime.lock
    private val payloadCodec: VaultPayloadCodec = runtime.payloadCodec
    private val credentials: SessionCredentialStore = runtime.credentials
    private val challengeStore: ChallengeSessionStore = runtime.challengeStore

    // Keeps the concrete StateFlow return types previously exposed by SessionVault on its public API.
    override fun authEpochFlow(siteId: SiteId): StateFlow<Long> = credentials.epochFlow(siteId)

    override fun challengeEpochFlow(siteId: SiteId): StateFlow<Long> = challengeStore.epochFlow(siteId)

    constructor(
        cipher: VaultCipher,
        storage: VaultStorage,
    ) : this(
        cipher = cipher,
        storage = storage,
        runtime = VaultRuntime.create(cipher, storage),
    )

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

    /**
     * Encrypts [plaintext] directly with AES-256-GCM and optional [associatedData], returning Base64.
     * Never falls back to plaintext.
     */
    fun seal(plaintext: String, associatedData: String = ""): String = payloadCodec.seal(plaintext, associatedData)

    /**
     * Authenticates and decrypts a Base64-encoded AES-256-GCM payload produced by [seal].
     * Throws [SessionVaultException] on tampering, truncation, key mismatch, or AAD mismatch.
     */
    fun open(sealed: String, associatedData: String = ""): String = payloadCodec.open(sealed, associatedData)

    /** Clears in-memory cache so the next read decrypts fresh ciphertext from [storage]. */
    fun evictMemoryCache() = evictVaultCaches(lock, credentials, challengeStore)

    /** Logout-all: clear challenge records, then durably wipe credentials and notify listeners. */
    fun clearAll() = clearAllVaultData(lock, storage, credentials, challengeStore)

    /**
     * Registers a callback invoked whenever [siteId]'s auth epoch moves, so account-derived caches
     * (signed media URLs, URL-keyed HTTP response bodies) can be dropped. Registered by
     * `:core:network` at wiring time; kept here so every plugin login/import/logout path is covered
     * without each plugin knowing about the network layer.
     */
    fun addAccountChangeListener(listener: (SiteId) -> Unit) = credentials.addListener(listener)

    companion object {
        const val DEFAULT_PREFS_NAME: String = VaultKeys.DEFAULT_PREFS_NAME
        internal const val KEY_PREFIX: String = VaultKeys.KEY_PREFIX

        /** All 5 auth-capable live sites protected by [SessionVault]. */
        val AUTH_CAPABLE_SITES: Set<SiteId> = setOf(
            SiteId.R34V,
            SiteId.HANIME1,
            SiteId.IWARA,
            SiteId.EHENTAI,
            SiteId.EXHENTAI,
        )
    }
}

private class VaultRuntime(
    val lock: Any,
    val payloadCodec: VaultPayloadCodec,
    val credentials: SessionCredentialStore,
    val challengeStore: ChallengeSessionStore,
) {
    companion object {
        fun create(cipher: VaultCipher, storage: VaultStorage): VaultRuntime {
            val lock = Any()
            val payloadCodec = VaultPayloadCodec(cipher)
            return VaultRuntime(
                lock = lock,
                payloadCodec = payloadCodec,
                credentials = SessionCredentialStore(storage, payloadCodec::seal, payloadCodec::open, lock),
                challengeStore = ChallengeSessionStore(
                    storage = storage,
                    json = Json { ignoreUnknownKeys = true },
                    seal = payloadCodec::seal,
                    open = payloadCodec::open,
                    lock = lock,
                ),
            )
        }
    }
}

private class VaultSiteSessionDelegate(
    private val credentials: SessionCredentialStore,
    private val challengeStore: ChallengeSessionStore,
) : SiteSessionStore {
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

    override fun authEpochFlow(siteId: SiteId): Flow<Long> = credentials.epochFlow(siteId)

    override fun hasSession(siteId: SiteId): Boolean = credentials.hasAnySession(siteId)

    override fun getChallengeSession(siteId: SiteId): ChallengeSession? = challengeStore.get(siteId)

    override fun saveChallengeSession(siteId: SiteId, session: ChallengeSession) =
        challengeStore.save(siteId, session)

    override fun clearChallengeSession(siteId: SiteId) = challengeStore.clear(siteId)

    override fun listChallengeSiteIds(): Set<SiteId> = challengeStore.listActive()

    override fun challengeEpoch(siteId: SiteId): Long = challengeStore.epoch(siteId)

    override fun challengeEpochFlow(siteId: SiteId): Flow<Long> = challengeStore.epochFlow(siteId)

    override fun clearChallengeSessionIfUnchanged(
        siteId: SiteId,
        expectedUpdatedAt: Long,
        expectedClearanceCookie: String,
    ): Boolean = challengeStore.clearIfUnchanged(siteId, expectedUpdatedAt, expectedClearanceCookie)
}
