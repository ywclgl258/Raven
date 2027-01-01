package com.raven.app.core.network

import com.raven.app.core.model.SiteId
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Observed HTTPS redirect from one site host to another during normal page browsing. */
data class ObservedHostRotation(
    val siteId: SiteId,
    val fromHost: String,
    val toHost: String,
    val observedAtMs: Long,
    val isKnownMirror: Boolean,
)

/**
 * Passively records HTTPS host changes observed after following redirects on successful page loads.
 * Issues zero extra network traffic.
 */
class SiteRotationMonitor(
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val _rotations = MutableStateFlow<Map<SiteId, ObservedHostRotation>>(emptyMap())
    val rotations: StateFlow<Map<SiteId, ObservedHostRotation>> = _rotations.asStateFlow()

    fun observe(
        siteId: SiteId,
        requestHost: String,
        finalUrl: String,
        knownHosts: Collection<String>,
    ): ObservedHostRotation? {
        val finalParsed = finalUrl.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return null
        val from = requestHost.trim().lowercase(Locale.ROOT)
        val to = finalParsed.host.lowercase(Locale.ROOT)
        if (from.isEmpty() || to.isEmpty() || from == to) return null
        if (from.removePrefix("www.") == to.removePrefix("www.")) return null
        val isKnown = knownHosts.any { it.trim().equals(to, ignoreCase = true) }
        val entry = ObservedHostRotation(
            siteId = siteId,
            fromHost = from,
            toHost = to,
            observedAtMs = clockMs(),
            isKnownMirror = isKnown,
        )
        _rotations.update { current -> current + (siteId to entry) }
        return entry
    }

    fun rotationFor(siteId: SiteId): ObservedHostRotation? = _rotations.value[siteId]

    fun clear(siteId: SiteId) {
        _rotations.update { current -> current - siteId }
    }

    fun clearAll() {
        _rotations.value = emptyMap()
    }
}
