package com.raven.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class RustCoreStartupVerifierTest {
    @Test
    fun skipsVerificationWhenBothRustFlagsAreDisabled() {
        RustCoreStartupVerifier.requireReady(
            requirePlugins = false,
            requireSqlite = false,
            loadLibrary = { error("Unexpected library load") },
            readContractVersion = { error("Unexpected contract check") },
        )
    }

    @Test
    fun failsFastWhenNativeLibraryIsMissingOrUnloadable() {
        val failure = assertThrows(RustCoreStartupException::class.java) {
            RustCoreStartupVerifier.requireReady(
                requirePlugins = false,
                requireSqlite = true,
                loadLibrary = { false },
                readContractVersion = { error("Cannot check contract after failed load") },
            )
        }
        assertEquals(FailureReason.MISSING_OR_UNLOADABLE_LIBRARY, failure.reason)
        assertTrue(failure.message.orEmpty().contains(System.mapLibraryName("raven_parsers")))
    }

    @Test
    fun failsFastWhenAbiOrNativeSymbolLinkFails() {
        for (failOnLoad in listOf(true, false)) {
            val linkError = UnsatisfiedLinkError(if (failOnLoad) "Wrong ABI" else "Missing JNI symbol")
            val failure = assertThrows(RustCoreStartupException::class.java) {
                RustCoreStartupVerifier.requireReady(
                    requirePlugins = true,
                    loadLibrary = { if (failOnLoad) throw linkError else true },
                    readContractVersion = { throw linkError },
                )
            }
            assertEquals(FailureReason.ABI_OR_LINK_ERROR, failure.reason)
            assertSame(linkError, failure.cause)
            assertEquals(linkError.message, failure.cause?.message)
        }
    }

    @Test
    fun failsFastWhenProtocolVersionDoesNotMatchOrIsNull() {
        val expected = RustParsers.CONTRACT_VERSION + 10
        for (actual in listOf(null, expected + 1)) {
            val failure = assertThrows(RustCoreStartupException::class.java) {
                RustCoreStartupVerifier.requireReady(
                    requirePlugins = true,
                    loadLibrary = { true },
                    readContractVersion = { actual },
                    expectedVersion = expected,
                )
            }
            assertEquals(FailureReason.PROTOCOL_VERSION_MISMATCH, failure.reason)
            assertEquals("Rust native contract version mismatch: expected $expected, actual $actual", failure.message)
        }
    }

    @Test
    fun succeedsWhenLibraryLoadsAndProtocolMatches() {
        for ((plugins, sqlite) in listOf(true to false, false to true)) {
            val calls = mutableListOf<String>()
            RustCoreStartupVerifier.requireReady(
                requirePlugins = plugins,
                requireSqlite = sqlite,
                loadLibrary = {
                    calls.add("load")
                    true
                },
                readContractVersion = {
                    calls.add("version")
                    RustParsers.CONTRACT_VERSION
                },
            )
            assertEquals(listOf("load", "version"), calls)
        }
    }

    @Test
    fun liveNativeLibraryPassesStartupVerificationWhenAvailable() {
        assumeTrue(RustParsers.load())
        RustCoreStartupVerifier.requireReady(requirePlugins = true, requireSqlite = true)

        val expected = RustParsers.CONTRACT_VERSION + 1
        val failure = assertThrows(RustCoreStartupException::class.java) {
            RustCoreStartupVerifier.requireReady(
                requirePlugins = true,
                requireSqlite = true,
                expectedVersion = expected,
            )
        }
        assertEquals(FailureReason.PROTOCOL_VERSION_MISMATCH, failure.reason)
        assertEquals(
            "Rust native contract version mismatch: expected $expected, actual ${RustParsers.CONTRACT_VERSION}",
            failure.message,
        )
    }
}
