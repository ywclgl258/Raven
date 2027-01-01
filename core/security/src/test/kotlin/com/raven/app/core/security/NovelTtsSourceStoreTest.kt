package com.raven.app.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelTtsSourceStoreTest {

    @Test
    fun `normalize trims url and removes query fragment`() {
        val normalized = NovelTtsSourceStore.normalize(
            NovelTtsSourceConfig(
                endpointUrl = " https://api.example.com/v1/audio/speech?x=1#frag ",
                voiceIds = listOf(" alloy ", "", "alloy", "nova"),
                selectedVoiceId = " nova ",
            ),
        )
        assertEquals("https://api.example.com/v1/audio/speech", normalized.endpointUrl)
        assertEquals(listOf("alloy", "nova"), normalized.voiceIds)
        assertEquals("nova", normalized.selectedVoiceId)
    }

    @Test
    fun `normalize rejects http url and mismatched voice`() {
        assertThrows(IllegalArgumentException::class.java) {
            NovelTtsSourceStore.normalize(NovelTtsSourceConfig(endpointUrl = "http://api.example.com"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            NovelTtsSourceStore.normalize(
                NovelTtsSourceConfig(
                    endpointUrl = "https://api.example.com",
                    voiceIds = listOf("alloy"),
                    selectedVoiceId = "missing",
                ),
            )
        }
    }

    @Test
    fun `isConfigured requires https key and voice`() {
        assertFalse(NovelTtsSourceConfig().isConfigured)
        assertFalse(NovelTtsSourceConfig(endpointUrl = "https://a.com", sealedApiKey = "k", selectedVoiceId = "v").isConfigured.not())
        assertTrue(NovelTtsSourceConfig(endpointUrl = "https://a.com", sealedApiKey = "sealed", selectedVoiceId = "v").isConfigured)
    }

    @Test
    fun `unconfigured store load returns null`() {
        val store = NovelTtsSourceStore(cipher = SoftwareAesGcmVaultCipher(), storage = InMemoryVaultStorage())
        assertNull(store.load())
        assertNull(store.apiKey())
        assertFalse(store.hasConfig())
    }

    @Test
    fun `save and roundtrip api key through sealed storage`() {
        val store = NovelTtsSourceStore(SoftwareAesGcmVaultCipher(), InMemoryVaultStorage())
        store.save(
            NovelTtsSourceConfig(
                kind = NovelTtsSourceKind.FISH_AUDIO,
                endpointUrl = "https://api.fish.audio/v1/tts",
                voiceIds = listOf("ref-1", "ref-2"),
                selectedVoiceId = "ref-1",
            ),
            apiKey = "sk-test-12345678",
        )
        assertTrue(store.hasConfig())
        val loaded = store.load()!!
        assertEquals(NovelTtsSourceKind.FISH_AUDIO, loaded.kind)
        assertEquals("ref-1", loaded.selectedVoiceId)
        assertTrue(loaded.sealedApiKey.isNotBlank())
        assertEquals("sk-test-12345678", store.apiKey())
        // 第二次保存不传 Key：保留原 Key
        store.save(loaded.copy(selectedVoiceId = "ref-2"), apiKey = null)
        assertEquals("sk-test-12345678", store.apiKey())
        assertEquals("ref-2", store.load()?.selectedVoiceId)
    }

    @Test
    fun `save rejects short api key`() {
        val store = NovelTtsSourceStore(SoftwareAesGcmVaultCipher(), InMemoryVaultStorage())
        assertThrows(IllegalArgumentException::class.java) {
            store.save(
                NovelTtsSourceConfig(endpointUrl = "https://a.com", voiceIds = listOf("v"), selectedVoiceId = "v"),
                apiKey = "short",
            )
        }
    }

    @Test
    fun `clear removes config`() {
        val store = NovelTtsSourceStore(SoftwareAesGcmVaultCipher(), InMemoryVaultStorage())
        store.save(
            NovelTtsSourceConfig(endpointUrl = "https://a.com", voiceIds = listOf("v"), selectedVoiceId = "v"),
            apiKey = "sk-test-12345678",
        )
        store.clear()
        assertFalse(store.hasConfig())
        assertNull(store.load())
    }

    @Test
    fun `edge tts saves and loads configured without url or api key`() {
        val store = NovelTtsSourceStore(SoftwareAesGcmVaultCipher(), InMemoryVaultStorage())
        val saved = store.save(
            NovelTtsSourceConfig(kind = NovelTtsSourceKind.EDGE_TTS),
            apiKey = null,
        )
        assertTrue(saved.isConfigured)
        assertEquals("", saved.endpointUrl)
        assertEquals("", saved.sealedApiKey)
        assertEquals(NovelTtsSourceStore.DEFAULT_EDGE_VOICE_ID, saved.selectedVoiceId)
        assertTrue(saved.voiceIds.isNotEmpty())
        val loaded = store.load()!!
        assertEquals(NovelTtsSourceKind.EDGE_TTS, loaded.kind)
        assertTrue(loaded.isConfigured)
        assertNull(store.apiKey())
    }
}
