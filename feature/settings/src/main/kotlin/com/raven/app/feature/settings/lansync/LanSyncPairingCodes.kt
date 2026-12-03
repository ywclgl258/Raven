package com.raven.app.feature.settings.lansync

import com.raven.app.core.security.LanSyncCrypto
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import java.security.SecureRandom

/** Keeps invitation lifetime, reservations, and the rolling attempt budget under one lock. */
internal class LanSyncPairingCodes(
    private val random: SecureRandom,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    class Code(val pin: String, val expiresAtMs: Long)
    class Reservation internal constructor(val code: Code)

    private val lock = Any()
    private var session: Any? = null
    private var lastPin: String? = null
    private var reservation: Reservation? = null
    private val attempts = ArrayDeque<Long>()
    private val activeCode = MutableStateFlow<Code?>(null)

    fun open(owner: Any): Unit = synchronized(lock) {
        session = owner
        reservation = null
        issueCode()
    }

    fun close(owner: Any): Unit = synchronized(lock) {
        if (session === owner) {
            session = null
            reservation = null
            activeCode.value = null
        }
    }

    fun currentPin(): String = synchronized(lock) {
        usableCode(clockMs())?.pin.orEmpty()
    }

    fun rotate(): Unit = synchronized(lock) {
        if (session != null) issueCode()
    }

    suspend fun observePin(onPin: (String) -> Unit): Unit = activeCode.collectLatest { code ->
        val remainingMs = code?.let { it.expiresAtMs - clockMs() } ?: 0L
        if (code == null || remainingMs <= 0) {
            onPin("")
        } else {
            onPin(code.pin)
            delay(remainingMs)
            onPin("")
        }
    }

    fun reserve(owner: Any): Reservation = synchronized(lock) {
        val now = clockMs()
        val code = usableCode(now)
        if (session !== owner || code == null) throw expiredCode()
        while (attempts.isNotEmpty() && now - attempts.first() >= ATTEMPT_WINDOW_MS) {
            attempts.removeFirst()
        }
        if (attempts.size >= MAX_ATTEMPTS) {
            throw LanSyncException(LanSyncErrorCode.RATE_LIMITED, "配对请求过多，请稍后重试")
        }
        if (reservation != null) {
            throw LanSyncException(LanSyncErrorCode.RATE_LIMITED, "本机正在处理一次配对，请稍后重试")
        }
        // Charge at admission, including exchanges which time out or disconnect before confirmation.
        attempts.addLast(now)
        Reservation(code).also { reservation = it }
    }

    fun consume(attempt: Reservation): Unit = synchronized(lock) {
        if (reservation !== attempt || usableCode(clockMs()) !== attempt.code) throw expiredCode()
        activeCode.value = null
    }

    fun release(attempt: Reservation): Unit = synchronized(lock) {
        if (reservation === attempt) reservation = null
    }

    private fun usableCode(now: Long): Code? = activeCode.value?.takeIf { now < it.expiresAtMs }

    private fun issueCode() {
        var pin: String
        do {
            pin = LanSyncCrypto.generatePairingPin(random)
        } while (pin == lastPin)
        lastPin = pin
        activeCode.value = Code(pin, clockMs() + PIN_VALIDITY_MS)
    }

    private fun expiredCode() = LanSyncException(
        LanSyncErrorCode.PAIRING_CODE_EXPIRED,
        "配对码已使用或过期，请在对端生成新的配对码",
    )

    companion object {
        const val PIN_VALIDITY_MS = 5 * 60_000L
        const val MAX_ATTEMPTS = 5
        const val ATTEMPT_WINDOW_MS = 60_000L
    }
}
