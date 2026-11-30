package com.raven.app

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Display

/**
 * Pure Kotlin representation of an Android [Display.Mode] for unit-testable high-refresh-rate
 * selection without Robolectric/Android framework mocks.
 */
data class DisplayModeCandidate(
    val modeId: Int,
    val physicalWidth: Int,
    val physicalHeight: Int,
    val refreshRate: Float,
)

/**
 * How the window participates in display refresh-rate selection.
 */
enum class RefreshRateStrategy {
    /** No window preference: battery saver, a 60Hz user peak, or video frame-rate matching. */
    SYSTEM_DEFAULT,

    /**
     * Android 16+ adaptive-refresh-rate (ARR / LTPO) panel. The window must not pin a display mode;
     * Compose layers vote `FrameRateCategory.High` only while motion is running, so the panel can
     * idle down between animations instead of burning 120Hz on static content.
     */
    ADAPTIVE_VOTING,

    /** Pre-ARR panels: pin the highest same-resolution mode inside the system peak cap. */
    LOCKED_PEAK,
}

/**
 * High-refresh-rate (90Hz / 120Hz / 144Hz) & LTPO adaptive display coordinator.
 *
 * - For UI windows (`allowVideoFrameRateMatching = false`) on pre-ARR panels, requests the highest
 *   mode that keeps the current physical resolution and stays inside the system peak-refresh cap.
 * - On Android 16+ panels with `Display.hasArrSupport()`, clears any pinned mode and relies on
 *   per-layer frame-rate votes (`Modifier.ravenFrameRate`) plus touch boost.
 * - Battery saver and a user peak at or below 60Hz release the window preference instead of locking 120Hz.
 * - Enables Android 15 (API 35+) touch frame-rate boost when available.
 * - For pure video playback (`allowVideoFrameRateMatching = true`), releases the forced mode lock
 *   so LTPO panels + Media3 seamless frame-rate matching can conserve battery.
 */
object DisplayRefreshRateController {

    internal const val HIGH_REFRESH_THRESHOLD_HZ: Float = 89.5f
    internal const val DEFAULT_MAX_PREFERRED_HZ: Float = 144f
    internal const val SYSTEM_PEAK_REFRESH_RATE = "peak_refresh_rate"

    fun isHighRefreshDisplay(refreshRateHz: Float): Boolean =
        refreshRateHz.isFinite() && refreshRateHz >= HIGH_REFRESH_THRESHOLD_HZ

    /**
     * Pure strategy resolution. ARR voting is only trusted on API 36+ where the platform reports
     * `Display.hasArrSupport()`; everything older keeps the proven pinned-mode behavior.
     */
    fun resolveStrategy(
        sdkInt: Int,
        hasArrSupport: Boolean,
        capHz: Float,
        allowVideoFrameRateMatching: Boolean,
    ): RefreshRateStrategy = when {
        allowVideoFrameRateMatching -> RefreshRateStrategy.SYSTEM_DEFAULT
        !capHz.isFinite() || capHz < 59f -> RefreshRateStrategy.SYSTEM_DEFAULT
        sdkInt >= Build.VERSION_CODES.BAKLAVA && hasArrSupport -> RefreshRateStrategy.ADAPTIVE_VOTING
        else -> RefreshRateStrategy.LOCKED_PEAK
    }

    /**
     * Highest same-resolution mode at or under [maxPreferredHz]. Never changes width/height.
     * A non-positive or non-finite cap means the caller must not force a mode.
     */
    fun selectOptimalHighRefreshMode(
        current: DisplayModeCandidate,
        supported: List<DisplayModeCandidate>,
        maxPreferredHz: Float = DEFAULT_MAX_PREFERRED_HZ,
    ): DisplayModeCandidate? {
        if (!maxPreferredHz.isFinite() || maxPreferredHz < 59f) return null
        val sameResolution = supported.filter { candidate ->
            candidate.physicalWidth == current.physicalWidth &&
                candidate.physicalHeight == current.physicalHeight &&
                candidate.refreshRate.isFinite() &&
                candidate.refreshRate >= 59f &&
                candidate.refreshRate <= maxPreferredHz + 0.5f
        }
        return sameResolution.maxWithOrNull(
            compareBy<DisplayModeCandidate> { it.refreshRate }
                .thenBy { it.modeId == current.modeId },
        )
    }

    /**
     * System peak is an upper bound, never a reason to raise the app default.
     * Battery saver or a standard-refresh peak leaves mode selection to the system.
     */
    fun resolvePreferredRefreshCapHz(
        batterySaver: Boolean,
        systemPeakHz: Float,
        appMaxHz: Float = DEFAULT_MAX_PREFERRED_HZ,
    ): Float {
        if (batterySaver) return 0f
        val userCappedToStandard = systemPeakHz.isFinite() &&
            systemPeakHz > 0f &&
            systemPeakHz <= 60.5f
        if (userCappedToStandard) return 0f
        val peakBound = if (systemPeakHz.isFinite() && systemPeakHz >= 59f) systemPeakHz else appMaxHz
        return minOf(appMaxHz, peakBound)
    }

    fun applyHighRefreshRate(
        activity: Activity,
        allowVideoFrameRateMatching: Boolean = false,
    ): RefreshRateStrategy {
        val window = activity.window ?: return RefreshRateStrategy.SYSTEM_DEFAULT
        val attrs = window.attributes
        val display = resolveActivityDisplay(activity)

        val capHz = if (allowVideoFrameRateMatching) 0f else readSystemRefreshCapHz(activity)
        val strategy = resolveStrategy(
            sdkInt = Build.VERSION.SDK_INT,
            hasArrSupport = display?.let(::hasArrSupport) == true,
            capHz = capHz,
            allowVideoFrameRateMatching = allowVideoFrameRateMatching,
        )

        var nextModeId = 0
        var nextRate = 0f
        if (strategy == RefreshRateStrategy.LOCKED_PEAK && display != null) {
            val best = selectOptimalHighRefreshMode(
                current = display.mode.toCandidate(),
                supported = display.supportedModes.map { it.toCandidate() },
                maxPreferredHz = capHz,
            )
            nextModeId = best?.modeId ?: 0
            nextRate = best?.refreshRate ?: 0f
        }
        if (attrs.preferredDisplayModeId != nextModeId || attrs.preferredRefreshRate != nextRate) {
            attrs.preferredDisplayModeId = nextModeId
            attrs.preferredRefreshRate = nextRate
            window.attributes = attrs
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            if (!window.frameRateBoostOnTouchEnabled) {
                window.setFrameRateBoostOnTouchEnabled(true)
            }
        }
        return strategy
    }

    private fun hasArrSupport(display: Display): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
            runCatching { display.hasArrSupport() }.getOrDefault(false)

    fun isSystemMotionReduced(context: Context): Boolean = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }.getOrDefault(false)

    private fun readSystemRefreshCapHz(context: Context): Float =
        resolvePreferredRefreshCapHz(
            batterySaver = isBatterySaverEnabled(context),
            systemPeakHz = readFloatSetting(context, SYSTEM_PEAK_REFRESH_RATE),
        )

    private fun isBatterySaverEnabled(context: Context): Boolean = runCatching {
        context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
    }.getOrDefault(false)

    private fun readFloatSetting(context: Context, key: String): Float = runCatching {
        Settings.System.getFloat(context.contentResolver, key)
    }.getOrDefault(Float.NaN)

    private fun resolveActivityDisplay(activity: Activity): Display? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager?.defaultDisplay
        }

    private fun Display.Mode.toCandidate(): DisplayModeCandidate = DisplayModeCandidate(
        modeId = modeId,
        physicalWidth = physicalWidth,
        physicalHeight = physicalHeight,
        refreshRate = refreshRate,
    )
}
