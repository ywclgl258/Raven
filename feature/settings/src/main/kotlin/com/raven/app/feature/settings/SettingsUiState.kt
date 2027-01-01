package com.raven.app.feature.settings

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.TagDictionaryStats
import com.raven.app.core.media.storage.StorageStatus
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.DohPreset
import com.raven.app.core.network.DohProbeResult
import com.raven.app.core.network.NetworkDiagnosticReport
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.HostRouterDiagnostics
import java.io.File

data class ReadingCacheSummary(
    val totalPages: Int = 0,
    val totalBytes: Long = 0L,
    val isRefreshing: Boolean = false,
    val isClearing: Boolean = false,
)

data class MediaCacheSummary(
    val streamBytes: Long = 0L,
    val seekBytes: Long = 0L,
    val imageBytes: Long = 0L,
    val isRefreshing: Boolean = false,
    val isClearing: Boolean = false,
) {
    val totalBytes: Long
        get() = streamBytes + seekBytes + imageBytes
}

data class AuthSiteAccountItem(
    val descriptor: SiteDescriptor,
    val authMode: AuthMode,
    val authState: AuthState = AuthState(isAuthenticated = false),
)

data class NetworkDiagnosticsUiState(
    val selectedSiteId: SiteId? = null,
    val report: NetworkDiagnosticReport? = null,
    val hostDiagnostics: HostRouterDiagnostics? = null,
    val isProbing: Boolean = false,
    val dohPreset: DohPreset = DohPreset.OFF,
    val dohProbeResult: DohProbeResult? = null,
    val isProbingDoh: Boolean = false,
    val isBenchmarkingMirrors: Boolean = false,
    val mirrorBenchmark: com.raven.app.core.network.MirrorBenchmarkResult? = null,
)

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class UpToDate(val latestTag: String) : UpdateUiState
    data class DebugSkipped(val message: String) : UpdateUiState
    data class Available(
        val release: RavenReleaseInfo,
        val isDownloading: Boolean = false,
        val downloadProgress: UpdateDownloadProgress? = null,
        val readyApk: File? = release.cachedApk,
        val downloadError: String? = null,
    ) : UpdateUiState
    data class Error(val message: String) : UpdateUiState
}

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val activeSite: SiteDescriptor? = null,
    val activeSiteSupportsAuth: Boolean = false,
    val tagDictionaryStats: TagDictionaryStats = TagDictionaryStats(
        builtInCount = TagDictionary.default.builtInSize,
        communityCount = 0,
        customCount = 0,
    ),
    val authSites: List<AuthSiteAccountItem> = emptyList(),
    val allSites: List<SiteDescriptor> = emptyList(),
    val readingCache: ReadingCacheSummary = ReadingCacheSummary(),
    val mediaCache: MediaCacheSummary = MediaCacheSummary(),
    val hasAppPin: Boolean = false,
    val hasDecoyPin: Boolean = false,
    val safeCoverMode: Boolean = false,
    val isDecoySession: Boolean = false,
    val storageStatus: StorageStatus? = null,
    val isMeteredNetwork: Boolean = false,
    val isConnectedNetwork: Boolean = true,
    val routeEpoch: Long = 0L,
    val copyDirectEnabled: Boolean = false,
    val backupMediaCdnEnabled: Boolean = false,
    val diagnostics: NetworkDiagnosticsUiState = NetworkDiagnosticsUiState(),
    val updateState: UpdateUiState = UpdateUiState.Idle,
    val appInfo: RavenAppInfo = RavenAppInfo(
        versionName = "0.1.0",
        versionCode = 1L,
        isDebug = false,
        packageName = RavenAppInfo.DEFAULT_PACKAGE_NAME,
    ),
    val feedbackMessage: String? = null,
) {
    val totalCacheBytes: Long
        get() = readingCache.totalBytes + mediaCache.totalBytes
}

internal data class SettingsFeedback(val id: Long, val message: String)

internal data class SettingsAuxState(
    val authSites: List<AuthSiteAccountItem> = emptyList(),
    val readingCache: ReadingCacheSummary = ReadingCacheSummary(),
    val mediaCache: MediaCacheSummary = MediaCacheSummary(),
    val hasAppPin: Boolean = false,
    val hasDecoyPin: Boolean = false,
    val storageStatus: StorageStatus? = null,
    val diagnostics: NetworkDiagnosticsUiState = NetworkDiagnosticsUiState(),
    val updateState: UpdateUiState = UpdateUiState.Idle,
    val pendingFeedback: List<SettingsFeedback> = emptyList(),
    private val lastFeedbackId: Long = 0L,
) {
    fun withFeedback(message: String?): SettingsAuxState {
        if (message == null) return this
        val id = lastFeedbackId + 1
        return copy(pendingFeedback = pendingFeedback + SettingsFeedback(id, message), lastFeedbackId = id)
    }
}
