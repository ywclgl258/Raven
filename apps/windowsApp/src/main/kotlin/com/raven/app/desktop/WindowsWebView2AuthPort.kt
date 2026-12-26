package com.raven.app.desktop

import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.bridge.port.AuthBrowserPhase
import com.raven.app.shared.bridge.port.AuthBrowserPort
import com.raven.app.shared.bridge.port.AuthBrowserRequest
import com.raven.app.shared.bridge.port.AuthBrowserResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/**
 * Isolated per-session temporary WebView2 / Edge `UserDataFolder`.
 * Calling [close] recursively deletes the entire directory so zero cookies or tokens linger on disk.
 */
class IsolatedAuthProfile(
    val userDataDir: Path,
) : Closeable {
    override fun close() {
        val root = userDataDir.toFile()
        if (root.exists()) {
            root.deleteRecursively()
        }
    }

    companion object {
        fun create(baseTempDir: Path = Path.of(System.getProperty("java.io.tmpdir"), "raven-auth")): IsolatedAuthProfile {
            Files.createDirectories(baseTempDir)
            val sessionDir = baseTempDir.resolve("session-${UUID.randomUUID()}")
            Files.createDirectories(sessionDir)
            return IsolatedAuthProfile(sessionDir)
        }
    }
}

/** Injectable interactive handler driving cookie capture against [WindowsSiteAuthFsm]. */
fun interface IsolatedAuthSessionHandler {
    suspend fun runSession(
        profile: IsolatedAuthProfile,
        fsm: WindowsSiteAuthFsm,
        request: AuthBrowserRequest,
    ): AuthBrowserResult
}

/**
 * Windows WebView2 / Edge isolated [AuthBrowserPort]:
 * - Allocates a fresh temp `UserDataFolder` per session and unconditionally wipes it in `finally`.
 * - Seals verified cookies through `RavenCoreBridge.vaultSealUtf8` (DPAPI-backed, zero plaintext).
 */
class WindowsWebView2AuthPort(
    private val bridge: RavenCoreBridge,
    private val tempBaseDir: Path = Path.of(System.getProperty("java.io.tmpdir"), "raven-auth"),
    private val sessionHandler: IsolatedAuthSessionHandler = IsolatedAuthSessionHandler { profile, fsm, request ->
        launchIsolatedEdgePreview(profile, fsm, request)
    },
) : AuthBrowserPort {
    override suspend fun authenticate(request: AuthBrowserRequest): AuthBrowserResult =
        withContext(Dispatchers.IO) {
            val fsm = WindowsSiteAuthFsm(WindowsSiteAuthPolicy(request))
            val profile = IsolatedAuthProfile.create(tempBaseDir)
            try {
                fsm.markResetComplete()
                val result = sessionHandler.runSession(profile, fsm, request)
                if (result is AuthBrowserResult.Succeeded) {
                    val filtered = fsm.policy.extractAllowedCookies(
                        listOf(result.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }),
                    )
                    val issues = fsm.policy.missingOrInvalidRequiredCookies(filtered)
                    if (issues.isNotEmpty()) {
                        return@withContext AuthBrowserResult.Failed(
                            phase = AuthBrowserPhase.VERIFYING,
                            reason = issues.joinToString("；"),
                        )
                    }
                    sealSessionCookies(bridge, request.siteId, filtered)
                    AuthBrowserResult.Succeeded(cookies = filtered, finalUrl = result.finalUrl)
                } else {
                    result
                }
            } finally {
                profile.close()
            }
        }

    companion object {
        fun findEdgeExecutable(): File? {
            val candidates = listOfNotNull(
                System.getenv("ProgramFiles(x86)")?.let { File(it, "Microsoft/Edge/Application/msedge.exe") },
                System.getenv("ProgramFiles")?.let { File(it, "Microsoft/Edge/Application/msedge.exe") },
                System.getenv("LOCALAPPDATA")?.let { File(it, "Microsoft/Edge/Application/msedge.exe") },
            )
            return candidates.firstOrNull { it.isFile }
        }

        fun sealSessionCookies(
            bridge: RavenCoreBridge,
            siteId: String,
            cookies: Map<String, String>,
        ): String {
            val json = cookies.entries.joinToString(prefix = "{", postfix = "}") { (k, v) ->
                "\"${escapeJson(k)}\":\"${escapeJson(v)}\""
            }
            val aad = "raven_session_vault_v1:$siteId"
            val sealed = bridge.vaultSealUtf8(json, aad)
            bridge.settingPutString("session_vault_$siteId", sealed)
            return sealed
        }

        private fun escapeJson(value: String): String =
            value.replace("\\", "\\\\").replace("\"", "\\\"")

        private fun launchIsolatedEdgePreview(
            profile: IsolatedAuthProfile,
            fsm: WindowsSiteAuthFsm,
            request: AuthBrowserRequest,
        ): AuthBrowserResult {
            val edge = findEdgeExecutable()
                ?: return AuthBrowserResult.Failed(
                    phase = fsm.phase,
                    reason = "未检测到 Microsoft Edge / WebView2 运行时",
                )
            val proc = ProcessBuilder(
                edge.absolutePath,
                "--user-data-dir=${profile.userDataDir.toAbsolutePath()}",
                "--inprivate",
                "--no-first-run",
                "--no-default-browser-check",
                "--app=${request.loginUrl}",
            ).start()
            proc.waitFor()
            return AuthBrowserResult.Cancelled
        }
    }
}
