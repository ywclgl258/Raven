package com.raven.app.feature.settings

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.security.BackupValidator
import com.raven.app.core.security.InMemoryVaultStorage
import com.raven.app.core.security.LanSyncTrustStore
import com.raven.app.core.security.VaultCipher
import com.raven.app.feature.settings.lansync.DiscoveredLanPeer
import com.raven.app.feature.settings.lansync.LanDiscoverySource
import com.raven.app.feature.settings.lansync.LanSyncClient
import com.raven.app.feature.settings.lansync.LanSyncDiscoveryBridge
import com.raven.app.feature.settings.lansync.LanSyncQrCodec
import com.raven.app.feature.settings.lansync.LanSyncQrPayload
import com.raven.app.feature.settings.lansync.LanSyncServer
import com.raven.app.feature.settings.lansync.LanSyncViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LanSyncQrCodecTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `encode and decode round-trip strictly whitelisted LAN QR URI with zero credentials`() {
        val payload = LanSyncQrPayload(
            host = "192.168.1.42",
            port = 45874,
            pin = "482910",
            fingerprint = "A1B2-C3D4-E5F6",
        )
        val uri = LanSyncQrCodec.encode(payload)
        assertTrue(uri.startsWith("raven-lan://v1?"))

        // Security assertion: QR URI must contain ONLY ephemeral LAN pairing metadata, never credentials
        val lower = uri.lowercase()
        listOf("cookie", "token", "password", "passphrase", "secret", "session", "bearer", "decoy").forEach { forbidden ->
            assertFalse("QR URI must never contain '$forbidden': $uri", lower.contains(forbidden))
        }

        val decoded = LanSyncQrCodec.decode(uri)
        assertEquals(payload, decoded)
    }

    @Test
    fun `decode rejects public IPs, invalid PINs, unknown or credential query parameters, and bad schemes`() {
        // Public IPv4 rejected
        assertNull(LanSyncQrCodec.decode("raven-lan://v1?host=8.8.8.8&port=45874&pin=123456&fp=ABCD-1234"))
        // Wrong scheme rejected
        assertNull(LanSyncQrCodec.decode("https://v1?host=192.168.1.10&port=45874&pin=123456&fp=ABCD-1234"))
        // Short PIN rejected
        assertNull(LanSyncQrCodec.decode("raven-lan://v1?host=192.168.1.10&port=45874&pin=1234&fp=ABCD-1234"))
        // Extra credential/cookie query parameter strictly rejected
        assertNull(LanSyncQrCodec.decode("raven-lan://v1?host=192.168.1.10&port=45874&pin=123456&fp=ABCD-1234&cookie=abc"))
        assertNull(LanSyncQrCodec.decode("raven-lan://v1?host=192.168.1.10&port=45874&pin=123456&fp=ABCD-1234&token=xyz"))
        // Out-of-range port rejected
        assertNull(LanSyncQrCodec.decode("raven-lan://v1?host=192.168.1.10&port=80&pin=123456&fp=ABCD-1234"))
    }

    @Test
    fun `ZXing offline QR matrix encoding round-trips cleanly through ARGB pixel decoding`() {
        val original = LanSyncQrPayload(
            host = "10.0.0.15",
            port = 45874,
            pin = "739201",
            fingerprint = "DE12-AD34-BE56",
        )
        val uri = LanSyncQrCodec.encode(original)
        val matrix = LanSyncQrCodec.encodeToMatrix(uri, preferredSize = 256)
        assertNotNull(matrix)
        matrix!!

        val pixels = IntArray(matrix.size * matrix.size) { index ->
            if (matrix.modules[index]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val decodedUri = LanSyncQrCodec.decodeFromArgbPixels(pixels, matrix.size, matrix.size)
        assertEquals(uri, decodedUri)
        assertEquals(original, LanSyncQrCodec.decode(decodedUri!!))
    }

    @Test
    fun `LanSyncViewModel rejects malformed QR URI and mismatched discovered peer fingerprint`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val trustStore = LanSyncTrustStore(
            cipher = object : VaultCipher {
                override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray = plaintext.copyOf()
                override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray = ciphertext.copyOf()
            },
            storage = InMemoryVaultStorage(),
        )
        val peersFlow = MutableStateFlow(
            listOf(
                DiscoveredLanPeer(
                    deviceId = "peer-device-1",
                    deviceName = "Tablet",
                    host = "192.168.1.50",
                    port = 45874,
                    appVersion = "1.0.0",
                    fingerprint = "1111-2222-3333",
                    source = LanDiscoverySource.NSD,
                    lastSeenAtMs = 1_000L,
                ),
            ),
        )
        val fakeDiscovery = object : LanSyncDiscoveryBridge {
            override val peers: StateFlow<List<DiscoveredLanPeer>> = peersFlow
            override val localAddresses: StateFlow<List<String>> = MutableStateFlow(listOf("192.168.1.10"))
            override fun start(scope: CoroutineScope, localDeviceId: String, localDeviceName: String, appVersion: String, tcpPort: Int) = Unit
            override fun refreshNow() = Unit
            override fun stop() = Unit
        }
        val appInfo = RavenAppInfo("1.0.0", 1L, isDebug = false, packageName = "com.raven.app")
        val ioDispatchers = CustomAppDispatchers(
            main = mainDispatcherRule.appDispatchers.main,
            io = Dispatchers.IO,
            default = Dispatchers.Default,
        )
        val server = LanSyncServer(db.backupDataRepository, validator, trustStore, appInfo.versionName, ioDispatchers)
        val client = LanSyncClient(db.backupDataRepository, validator, trustStore, appInfo.versionName, ioDispatchers)
        val vm = LanSyncViewModel(
            server = server,
            client = client,
            discoveryBridge = fakeDiscovery,
            trustStore = trustStore,
            appInfo = appInfo,
            dispatchers = ioDispatchers,
        )
        try {
            vm.startSession()
            advanceUntilIdle()

            // Invalid QR rejected cleanly
            assertFalse(vm.syncWithQrPairingUri("https://evil.example/?cookie=stolen"))
            assertNotNull(vm.uiState.value.errorMessage)

            // Mismatched fingerprint against discovered peer on same host:port is rejected
            val spoofedUri = LanSyncQrCodec.encode(
                LanSyncQrPayload(
                    host = "192.168.1.50",
                    port = 45874,
                    pin = "123456",
                    fingerprint = "9999-8888-7777",
                ),
            )
            assertFalse(vm.syncWithQrPairingUri(spoofedUri))
            assertTrue(vm.uiState.value.errorMessage.orEmpty().contains("指纹"))
        } finally {
            vm.stopSession()
            advanceUntilIdle()
        }
    }
}
