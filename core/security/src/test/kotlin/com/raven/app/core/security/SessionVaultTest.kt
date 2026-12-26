package com.raven.app.core.security

import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionVaultTest {
    @Test fun expiryIsAtomicAcrossAliasesAndNeverClearsANewerLogin() {
        val (vault, _) = newVault()
        val id = SiteId.MANGACOPY
        vault.saveBearerToken(id, "first", "A")
        val old = vault.authEpoch(id)
        vault.saveBearerToken(id, "second", "B")
        assertFalse(vault.clearIfCurrent(SiteId.COPYNOVEL, old, expired = true))
        assertEquals("second", vault.getBearerToken(id))
        assertTrue(vault.clearIfCurrent(SiteId.COPYNOVEL, vault.authEpoch(id), expired = true))
        assertTrue(vault.sessionExpired(id))
        assertFalse(vault.hasSession(id))
        assertNull(vault.getUsername(id))
        vault.saveBearerToken(id, "renewed", "B")
        assertFalse(vault.sessionExpired(SiteId.COPYNOVEL))
    }

    @Test fun pluginLoginCommitsOnceAndRejectsLogoutRace() {
        val (vault, _) = newVault()
        val id = SiteId.IWARA
        val start = vault.authEpoch(id)
        val login = com.raven.app.core.sitespi.SiteLoginResult("fixture-user", "fixture-token")
        assertTrue(vault.commitSiteLogin(id, start, login))
        assertEquals(start + 1, vault.authEpoch(id))
        assertEquals("fixture-token", vault.getBearerToken(id))
        assertEquals("fixture-user", vault.getUsername(id))
        vault.clearSite(id)
        assertFalse(vault.commitSiteLogin(id, start, login))
        assertNull(vault.getBearerToken(id))
    }

    private fun newVault(
        cipher: VaultCipher = SoftwareAesGcmVaultCipher(),
        storage: InMemoryVaultStorage = InMemoryVaultStorage(),
    ): Pair<SessionVault, InMemoryVaultStorage> = SessionVault(cipher, storage) to storage

    @Test
    fun `encrypts cookies tokens usernames and secrets across all 5 auth-capable sites with zero plaintext`() {
        val (vault, storage) = newVault()

        vault.saveCookies(SiteId.R34V, mapOf("PHPSESSID" to "r34-sess-secret-999"))
        vault.saveUsername(SiteId.R34V, "r34_user_secret")

        vault.saveCookies(SiteId.HANIME1, mapOf("laravel_session" to "hanime-sess-secret-888"))
        vault.saveUsername(SiteId.HANIME1, "hanime_user_secret")

        vault.saveBearerToken(SiteId.IWARA, token = "eyJhbGciOiJIUzI1NiJ9.iwara-jwt-payload", username = "iwara_user_secret")
        vault.saveSecret(SiteId.IWARA, "refreshToken", "iwara-refresh-secret-777")

        vault.saveCookies(SiteId.EHENTAI, mapOf("ipb_member_id" to "123456", "ipb_pass_hash" to "eh-passhash-secret-666"))
        // E-Hentai and ExHentai are ONE login, so this writes into the same encrypted account record.
        // A cookie set on either hostname must stay visible from both, and the shared record is stored
        // exactly once (no per-host duplicate ciphertext).
        vault.saveCookies(
            SiteId.EXHENTAI,
            mapOf(
                "ipb_member_id" to "654321",
                "ipb_pass_hash" to "ex-passhash-secret-555",
                "igneous" to "ex-igneous-secret-444",
            ),
        )

        // Verify raw persisted storage contains ZERO plaintext secrets, usernames, or cookie names/values
        // 5 auth-capable sites -> 4 encrypted records: EH and EX share the `ehentai` account record.
        val rawDump = storage.snapshotRawEntries().values.joinToString("\n")
        assertEquals(4, storage.snapshotRawEntries().size)
        assertNull(storage.getString(VaultKeys.storageKey(SiteId.EXHENTAI))?.takeIf { it.isNotBlank() })
        val sensitiveLiterals = listOf(
            "PHPSESSID",
            "r34-sess-secret-999",
            "r34_user_secret",
            "laravel_session",
            "hanime-sess-secret-888",
            "hanime_user_secret",
            "iwara-jwt-payload",
            "iwara_user_secret",
            "iwara-refresh-secret-777",
            "eh-passhash-secret-666",
            "ex-passhash-secret-555",
            "ex-igneous-secret-444",
        )
        for (secret in sensitiveLiterals) {
            assertFalse("Raw vault storage must not contain plaintext '$secret'", rawDump.contains(secret))
        }

        // Evict in-memory cache to force real AES-256-GCM decryption from storage
        vault.evictMemoryCache()

        assertEquals("r34-sess-secret-999", vault.getCookies(SiteId.R34V)["PHPSESSID"])
        assertEquals("r34_user_secret", vault.getUsername(SiteId.R34V))
        assertEquals("hanime-sess-secret-888", vault.getCookies(SiteId.HANIME1)["laravel_session"])
        assertEquals("hanime_user_secret", vault.getUsername(SiteId.HANIME1))
        assertEquals("eyJhbGciOiJIUzI1NiJ9.iwara-jwt-payload", vault.getBearerToken(SiteId.IWARA))
        assertEquals("iwara_user_secret", vault.getUsername(SiteId.IWARA))
        assertEquals("iwara-refresh-secret-777", vault.getSecret(SiteId.IWARA, "refreshToken"))
        // Shared EH/EX account bucket: the later write wins for overwritten names, and every name
        // (including `igneous`, only ever written via the EX host) is readable through BOTH ids.
        assertEquals("ex-passhash-secret-555", vault.getCookies(SiteId.EHENTAI)["ipb_pass_hash"])
        assertEquals("ex-igneous-secret-444", vault.getCookies(SiteId.EXHENTAI)["igneous"])
        assertEquals("ex-igneous-secret-444", vault.getCookies(SiteId.EHENTAI)["igneous"])
        assertEquals("654321", vault.getCookies(SiteId.EXHENTAI)["ipb_member_id"])
    }

    @Test
    fun `every encryption uses a fresh random 12-byte IV`() {
        val (vault, _) = newVault()
        val first = vault.seal("identical-secret-payload", associatedData = "site:r34v")
        val second = vault.seal("identical-secret-payload", associatedData = "site:r34v")
        assertNotEquals(first, second)
        assertEquals("identical-secret-payload", vault.open(first, associatedData = "site:r34v"))
        assertEquals("identical-secret-payload", vault.open(second, associatedData = "site:r34v"))
    }

    @Test
    fun `rejects tampered IV ciphertext tag wrong AAD and wrong key with zero plaintext fallback`() {
        val cipher1 = SoftwareAesGcmVaultCipher()
        val cipher2 = SoftwareAesGcmVaultCipher()
        val storage = InMemoryVaultStorage()
        val vault1 = SessionVault(cipher1, storage)

        vault1.saveBearerToken(SiteId.IWARA, "top-secret-jwt", "alice")
        val storageKey = VaultKeys.storageKey(SiteId.IWARA)
        val originalEncoded = storage.getString(storageKey)!!
        val originalBytes = Base64Codec.decode(originalEncoded)
        assertTrue(originalBytes.size > VaultCipher.MIN_CIPHERTEXT_BYTES)

        // 1. Flip bit in GCM authentication tag (last byte)
        val tagTampered = originalBytes.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 0x01).toByte() }
        storage.putString(storageKey, Base64Codec.encode(tagTampered))
        vault1.evictMemoryCache()
        assertThrows(SessionVaultException::class.java) { vault1.getBearerToken(SiteId.IWARA) }

        // 2. Flip bit in 12-byte IV (byte 0)
        val ivTampered = originalBytes.copyOf().also { it[0] = (it[0].toInt() xor 0x80).toByte() }
        storage.putString(storageKey, Base64Codec.encode(ivTampered))
        vault1.evictMemoryCache()
        assertThrows(SessionVaultException::class.java) { vault1.getBearerToken(SiteId.IWARA) }

        // 3. Cross-site ciphertext transplantation (AAD mismatch!)
        storage.putString(storageKey, originalEncoded)
        storage.putString(VaultKeys.storageKey(SiteId.R34V), originalEncoded)
        vault1.evictMemoryCache()
        assertEquals("top-secret-jwt", vault1.getBearerToken(SiteId.IWARA))
        assertThrows(SessionVaultException::class.java) { vault1.getBearerToken(SiteId.R34V) }

        // 4. Wrong AES-256 key
        val vaultWrongKey = SessionVault(cipher2, storage)
        assertThrows(SessionVaultException::class.java) { vaultWrongKey.getBearerToken(SiteId.IWARA) }

        // 5. Raw plaintext injected directly into storage is NEVER returned as fallback
        storage.putString(VaultKeys.storageKey(SiteId.HANIME1), """{"bearerToken":"injected"}""")
        vault1.evictMemoryCache()
        assertThrows(SessionVaultException::class.java) { vault1.getBearerToken(SiteId.HANIME1) }
    }

    @Test
    fun `isolates sites and increments authEpoch monotonically on mutations and clearSite`() {
        val (vault, _) = newVault()
        assertEquals(0L, vault.authEpoch(SiteId.IWARA))
        assertEquals(0L, vault.authEpoch(SiteId.EXHENTAI))
        assertEquals(0L, vault.authEpochFlow(SiteId.IWARA).value)

        vault.saveCookies(SiteId.EXHENTAI, mapOf("ipb_member_id" to "100", "ipb_pass_hash" to "hash-abc"))
        val exEpoch1 = vault.authEpoch(SiteId.EXHENTAI)
        assertTrue(exEpoch1 > 0L)
        assertEquals(0L, vault.authEpoch(SiteId.IWARA))

        vault.saveBearerToken(SiteId.IWARA, "jwt-1", "bob")
        val iwEpoch1 = vault.authEpoch(SiteId.IWARA)
        assertEquals(1L, iwEpoch1)
        assertEquals(1L, vault.authEpochFlow(SiteId.IWARA).value)

        vault.removeCookies(SiteId.EXHENTAI, setOf("ipb_pass_hash"))
        assertEquals(mapOf("ipb_member_id" to "100"), vault.getCookies(SiteId.EXHENTAI))
        assertTrue(vault.authEpoch(SiteId.EXHENTAI) > exEpoch1)

        vault.replaceCookies(SiteId.EXHENTAI, mapOf("ipb_member_id" to "200", "igneous" to "new-ig"))
        assertEquals(mapOf("ipb_member_id" to "200", "igneous" to "new-ig"), vault.getCookies(SiteId.EXHENTAI))

        // Clearing Iwara only affects Iwara; ExHentai stays untouched
        vault.clearSite(SiteId.IWARA)
        assertTrue(vault.authEpoch(SiteId.IWARA) > iwEpoch1)
        assertNull(vault.getBearerToken(SiteId.IWARA))
        assertNull(vault.getUsername(SiteId.IWARA))
        assertFalse(vault.hasSession(SiteId.IWARA))
        assertTrue(vault.hasSession(SiteId.EXHENTAI))
        assertEquals("new-ig", vault.getCookies(SiteId.EXHENTAI)["igneous"])
    }

    @Test
    fun `persisted encrypted records survive across new SessionVault instance`() {
        val cipher = SoftwareAesGcmVaultCipher()
        val storage = InMemoryVaultStorage()

        val firstInstance = SessionVault(cipher, storage)
        firstInstance.saveCookies(SiteId.R34V, mapOf("PHPSESSID" to "persisted-sess"))
        firstInstance.saveSecret(SiteId.IWARA, "salt", "dynamic-salt-v2")

        val restartedInstance = SessionVault(cipher, storage)
        assertEquals("persisted-sess", restartedInstance.getCookies(SiteId.R34V)["PHPSESSID"])
        assertEquals("dynamic-salt-v2", restartedInstance.getSecret(SiteId.IWARA, "salt"))
    }

    @Test
    fun `EH and EX share one encrypted record one epoch and one cleared state`() {
        val (vault, storage) = newVault()
        vault.saveCookies(SiteId.EXHENTAI, mapOf("ipb_member_id" to "4242", "igneous" to "ig"))
        // Written through EX, readable through both, and only ONE sealed record exists for the account.
        assertEquals("4242", vault.getCookies(SiteId.EHENTAI)["ipb_member_id"])
        assertEquals(vault.authEpoch(SiteId.EHENTAI), vault.authEpoch(SiteId.EXHENTAI))
        assertEquals(1, storage.snapshotRawEntries().size)

        vault.evictMemoryCache()
        assertEquals("ig", vault.getCookies(SiteId.EHENTAI)["igneous"])

        vault.clearSite(SiteId.EXHENTAI)
        assertTrue(vault.getCookies(SiteId.EHENTAI).isEmpty())
        assertTrue(vault.getCookies(SiteId.EXHENTAI).isEmpty())
    }

    @Test
    fun copyNovelAndMangaLogoutInvalidateBothSidesOfSharedTokenBucket() {
        val (vault, _) = newVault()
        val sites = listOf(SiteId.COPYNOVEL, SiteId.MANGACOPY)
        for (logoutSite in sites) {
            val other = sites.single { it != logoutSite }
            vault.saveBearerToken(other, "fixture", "first")
            val epoch = vault.authEpoch(other)
            assertEquals("fixture", vault.getBearerToken(logoutSite))
            assertEquals(epoch, vault.authEpoch(logoutSite))
            vault.clearSite(logoutSite)
            vault.evictMemoryCache()
            assertTrue(vault.authEpoch(other) > epoch)
            assertEquals(vault.authEpoch(other), vault.authEpoch(logoutSite))
            assertNull(vault.getBearerToken(other))
            assertNull(vault.getUsername(logoutSite))
            assertFalse(vault.storeSessionSnapshotIfEpoch(other, epoch, cookies = mapOf("sid" to "stale"), secrets = emptyMap()))
        }
    }

    @Test
    fun `compare-and-write refuses a stale snapshot after logout so a cleared session cannot be restored`() {
        val (vault, _) = newVault()
        vault.saveCookies(SiteId.IWARA, mapOf("sid" to "logged-in"))
        val dispatchEpoch = vault.authEpoch(SiteId.IWARA)

        // Logout lands while the response is in flight.
        vault.clearSite(SiteId.IWARA)
        val epochAfterLogout = vault.authEpoch(SiteId.IWARA)
        assertTrue(epochAfterLogout > dispatchEpoch)

        // The late Set-Cookie is applied with the epoch captured at dispatch -> must be refused.
        val written = vault.storeSessionSnapshotIfEpoch(
            siteId = SiteId.IWARA,
            expectedEpoch = dispatchEpoch,
            cookies = mapOf("sid" to "resurrected"),
            secrets = mapOf("jar" to "stale"),
        )
        assertFalse(written)
        assertTrue(vault.getCookies(SiteId.IWARA).isEmpty())
        assertNull(vault.getSecret(SiteId.IWARA, "jar"))
        assertEquals(epochAfterLogout, vault.authEpoch(SiteId.IWARA))
    }

    @Test
    fun `compare-and-write succeeds for the current epoch and does not bump unless asked`() {
        val (vault, _) = newVault()
        vault.saveCookies(SiteId.IWARA, mapOf("sid" to "v1"))
        val epoch = vault.authEpoch(SiteId.IWARA)
        assertTrue(
            vault.storeSessionSnapshotIfEpoch(
                siteId = SiteId.IWARA,
                expectedEpoch = epoch,
                cookies = mapOf("sid" to "v2"),
                secrets = mapOf("jar" to "encoded"),
            ),
        )
        // Credential refresh is not an auth mutation: the epoch must stay stable for in-flight calls.
        assertEquals(epoch, vault.authEpoch(SiteId.IWARA))
        assertEquals("v2", vault.getCookies(SiteId.IWARA)["sid"])
        assertEquals("encoded", vault.getSecret(SiteId.IWARA, "jar"))
    }

    @Test
    fun `identical cookie renewal is a no-op and does not bump the epoch`() {
        val (vault, _) = newVault()
        vault.saveCookies(SiteId.IWARA, mapOf("sid" to "same", "other" to "x"))
        val epoch = vault.authEpoch(SiteId.IWARA)
        vault.saveCookies(SiteId.IWARA, mapOf("sid" to "same"))
        assertEquals(epoch, vault.authEpoch(SiteId.IWARA))
        // A genuine value change still bumps.
        vault.saveCookies(SiteId.IWARA, mapOf("sid" to "changed"))
        assertTrue(vault.authEpoch(SiteId.IWARA) > epoch)
    }

    @Test
    fun `identical secret write is a no-op and does not persist or bump the epoch`() {
        val backing = InMemoryVaultStorage()
        var putCount = 0
        var removeCount = 0
        val countingStorage = object : VaultStorage by backing {
            override fun putString(key: String, value: String) {
                putCount += 1
                backing.putString(key, value)
            }

            override fun remove(key: String) {
                removeCount += 1
                backing.remove(key)
            }
        }
        val vault = SessionVault(SoftwareAesGcmVaultCipher(), countingStorage)

        vault.saveSecret(SiteId.IWARA, "refreshToken", "same-secret")
        val epochAfterInitial = vault.authEpoch(SiteId.IWARA)
        assertTrue(epochAfterInitial > 0L)
        assertEquals(1, putCount)
        assertEquals(0, removeCount)

        // Writing the exact same value must not re-encrypt/persist or bump authEpoch.
        vault.saveSecret(SiteId.IWARA, "refreshToken", "same-secret")
        assertEquals(epochAfterInitial, vault.authEpoch(SiteId.IWARA))
        assertEquals(1, putCount)
        assertEquals(0, removeCount)

        // Removing a missing key is a no-op.
        vault.saveSecret(SiteId.IWARA, "missingKey", null)
        assertEquals(epochAfterInitial, vault.authEpoch(SiteId.IWARA))
        assertEquals(1, putCount)
        assertEquals(0, removeCount)

        // Changing the value persists and bumps authEpoch.
        vault.saveSecret(SiteId.IWARA, "refreshToken", "updated-secret")
        val epochAfterChange = vault.authEpoch(SiteId.IWARA)
        assertTrue(epochAfterChange > epochAfterInitial)
        assertEquals(2, putCount)
        assertEquals(0, removeCount)
        assertEquals("updated-secret", vault.getSecret(SiteId.IWARA, "refreshToken"))

        // Removing an existing key persists (removing the now-empty record) and bumps authEpoch.
        vault.saveSecret(SiteId.IWARA, "refreshToken", null)
        assertTrue(vault.authEpoch(SiteId.IWARA) > epochAfterChange)
        assertEquals(2, putCount)
        assertTrue(removeCount >= 1)
        assertNull(vault.getSecret(SiteId.IWARA, "refreshToken"))
    }

    @Test
    fun `legacy per-host ExHentai record is absorbed into and migrated out of the shared account record`() {
        val cipher = SoftwareAesGcmVaultCipher()
        val storage = InMemoryVaultStorage()
        val vault = SessionVault(cipher, storage)

        // Simulate a build that wrote an EX-only record under its own id.
        val legacy = SessionVault(cipher, storage)
        // Write the record with EX-only storage key by using an EX id that is not an alias of EH.
        val exOnlyCipher = cipher
        val legacyPayload = legacy.seal(
            """{"cookies":{"ipb_member_id":"9001"},"secrets":{}}""",
            associatedData = VaultKeys.aadFor(SiteId.EXHENTAI),
        )
        storage.putString(VaultKeys.storageKey(SiteId.EXHENTAI), legacyPayload)

        // Reading through EH finds the legacy EX record, then writes it under the account key
        // and removes the leftover per-host ciphertext.
        assertEquals("9001", vault.getCookies(SiteId.EHENTAI)["ipb_member_id"])
        vault.saveCookies(SiteId.EHENTAI, mapOf("igneous" to "fresh"))
        assertNull(storage.getString(VaultKeys.storageKey(SiteId.EXHENTAI)))
        assertNotNull(storage.getString(VaultKeys.storageKey(SiteId.EHENTAI)))
    }

    @Test
    fun `negative cache avoids repeated storage reads for empty accounts without polluting cachedAccountIds`() {
        val backing = InMemoryVaultStorage()
        var readCount = 0
        val countingStorage = object : VaultStorage by backing {
            override fun getString(key: String): String? {
                readCount += 1
                return backing.getString(key)
            }
        }
        val cipher = SoftwareAesGcmVaultCipher()
        val records = SessionVaultRecords(
            storage = countingStorage,
            seal = { plaintext, aad ->
                Base64Codec.encode(cipher.encrypt(plaintext.toByteArray(Charsets.UTF_8), aad.toByteArray(Charsets.UTF_8)))
            },
            open = { sealed, aad ->
                String(cipher.decrypt(Base64Codec.decode(sealed), aad.toByteArray(Charsets.UTF_8)), Charsets.UTF_8)
            },
        )

        // First read probes storage; subsequent reads hit negative cache and never pollute cachedAccountIds.
        assertTrue(records.read(SiteId.IWARA).isEmpty)
        val afterFirstRead = readCount
        assertTrue(afterFirstRead > 0)
        assertTrue(records.read(SiteId.IWARA).isEmpty)
        assertFalse(records.hasAny(SiteId.IWARA))
        assertEquals(afterFirstRead, readCount)
        assertTrue(records.cachedAccountIds().isEmpty())

        // Writing a non-empty record clears the negative cache and populates cachedAccountIds.
        records.write(SiteId.IWARA, SiteVaultRecord(bearerToken = "tok"))
        assertEquals("tok", records.read(SiteId.IWARA).bearerToken)
        assertEquals(setOf(SiteId.IWARA.accountId), records.cachedAccountIds())
        assertEquals(afterFirstRead, readCount)

        // Durable removal puts the account back into the negative cache without extra storage reads.
        records.removeAllDurably(SiteId.IWARA)
        assertTrue(records.cachedAccountIds().isEmpty())
        assertTrue(records.read(SiteId.IWARA).isEmpty)
        assertEquals(afterFirstRead, readCount)

        // Writing an empty record also maintains the negative cache.
        records.write(SiteId.R34V, SiteVaultRecord())
        assertTrue(records.read(SiteId.R34V).isEmpty)
        assertEquals(afterFirstRead, readCount)
        assertTrue(records.cachedAccountIds().isEmpty())

        // Evicting clears the negative cache so newly persisted storage entries become visible.
        val seeded = Base64Codec.encode(
            cipher.encrypt(
                """{"bearerToken":"reloaded"}""".toByteArray(Charsets.UTF_8),
                VaultKeys.aadFor(SiteId.IWARA).toByteArray(Charsets.UTF_8),
            ),
        )
        backing.putString(VaultKeys.storageKey(SiteId.IWARA), seeded)
        assertTrue(records.read(SiteId.IWARA).isEmpty)
        records.evict()
        assertEquals("reloaded", records.read(SiteId.IWARA).bearerToken)
        assertTrue(readCount > afterFirstRead)
    }
}
