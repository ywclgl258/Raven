package com.raven.app.core.designsystem.component

import android.os.Build
import android.view.View
import android.view.ViewParent
import android.view.Window
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import java.util.function.Consumer
import kotlin.math.roundToInt

/** Minimum Android SDK supporting cross-window blur (Android 12 / API 31). */
const val RAVEN_WINDOW_BLUR_MIN_SDK: Int = Build.VERSION_CODES.S

/** Upper bound for window blur radius in pixels to keep GPU compositor cost bounded. */
const val RAVEN_WINDOW_BLUR_MAX_RADIUS_PX: Int = 120

/** Default behind-window blur radius for [RavenDialog] and centered modal panels. */
val RAVEN_DIALOG_BLUR_BEHIND_RADIUS: Dp = 20.dp

/** Default window background blur radius for [RavenDialog] and centered modal panels. */
val RAVEN_DIALOG_BACKGROUND_BLUR_RADIUS: Dp = 24.dp

/** Default behind-window blur radius for [RavenBottomSheet]. */
val RAVEN_SHEET_BLUR_BEHIND_RADIUS: Dp = 18.dp

/** Default window background blur radius for [RavenBottomSheet]. */
val RAVEN_SHEET_BACKGROUND_BLUR_RADIUS: Dp = 20.dp

/** Modal sheet scrim opacity when native cross-window blur is active behind the sheet. */
const val RAVEN_SHEET_SCRIM_ALPHA_BLURRED: Float = 0.48f

/** Modal sheet scrim opacity on API < 31 or when transparency/blur is disabled. */
const val RAVEN_SHEET_SCRIM_ALPHA_FALLBACK: Float = 0.62f

/**
 * Configuration for Android 12+ cross-window blur applied to modal [Window] surfaces
 * ([RavenDialog], [RavenBottomSheet]).
 */
@Immutable
data class RavenWindowBlurConfig(
    val blurBehindRadius: Dp = RAVEN_DIALOG_BLUR_BEHIND_RADIUS,
    val backgroundBlurRadius: Dp = RAVEN_DIALOG_BACKGROUND_BLUR_RADIUS,
    val dimAmountWhenBlurred: Float? = null,
) {
    companion object {
        // Compose Dialog / ModalBottomSheet windows have transparent full-screen window frames
        // while the rounded Obsidian surface is drawn inside Compose; apply FLAG_BLUR_BEHIND only
        // instead of double-blurring the transparent window frame via setBackgroundBlurRadius.
        val Dialog: RavenWindowBlurConfig = RavenWindowBlurConfig(
            blurBehindRadius = RAVEN_DIALOG_BLUR_BEHIND_RADIUS,
            backgroundBlurRadius = 0.dp,
            dimAmountWhenBlurred = 0.50f,
        )

        val BottomSheet: RavenWindowBlurConfig = RavenWindowBlurConfig(
            blurBehindRadius = RAVEN_SHEET_BLUR_BEHIND_RADIUS,
            backgroundBlurRadius = 0.dp,
            dimAmountWhenBlurred = null,
        )

        val None: RavenWindowBlurConfig = RavenWindowBlurConfig(
            blurBehindRadius = 0.dp,
            backgroundBlurRadius = 0.dp,
            dimAmountWhenBlurred = null,
        )
    }
}

/** Deterministic pixel-level window blur decision computed from SDK, user, and system state. */
@Immutable
data class RavenResolvedWindowBlur(
    val enabled: Boolean,
    val blurBehindRadiusPx: Int,
    val backgroundBlurRadiusPx: Int,
    val dimAmount: Float?,
)

/**
 * Returns `true` when Android 12+ (API 31+) cross-window blur is both supported by the platform
 * and permitted by the user (`!reduceTransparency`) and system (`systemCrossWindowBlurEnabled`).
 */
fun supportsCrossWindowBlur(
    sdkInt: Int = Build.VERSION.SDK_INT,
    reduceTransparency: Boolean = false,
    systemCrossWindowBlurEnabled: Boolean = true,
): Boolean = !reduceTransparency &&
    systemCrossWindowBlurEnabled &&
    sdkInt >= RAVEN_WINDOW_BLUR_MIN_SDK

/** Clamps a pixel blur radius into `0..RAVEN_WINDOW_BLUR_MAX_RADIUS_PX`. */
fun clampWindowBlurRadiusPx(radiusPx: Int): Int =
    radiusPx.coerceIn(0, RAVEN_WINDOW_BLUR_MAX_RADIUS_PX)

/**
 * Computes the effective cross-window blur parameters. Always degrades cleanly to zero blur when
 * API < 31, `reduceTransparency == true`, or system cross-window blur is disabled (e.g. battery
 * saver or developer toggle).
 */
fun resolveWindowBlur(
    blurBehindRadiusPx: Int,
    backgroundBlurRadiusPx: Int,
    dimAmountWhenBlurred: Float? = null,
    sdkInt: Int = Build.VERSION.SDK_INT,
    reduceTransparency: Boolean = false,
    systemCrossWindowBlurEnabled: Boolean = true,
): RavenResolvedWindowBlur {
    if (!supportsCrossWindowBlur(sdkInt, reduceTransparency, systemCrossWindowBlurEnabled)) {
        return RavenResolvedWindowBlur(
            enabled = false,
            blurBehindRadiusPx = 0,
            backgroundBlurRadiusPx = 0,
            dimAmount = null,
        )
    }
    val clampedBehind = clampWindowBlurRadiusPx(blurBehindRadiusPx)
    val clampedBackground = clampWindowBlurRadiusPx(backgroundBlurRadiusPx)
    val active = clampedBehind > 0 || clampedBackground > 0
    val clampedDim = dimAmountWhenBlurred
        ?.takeIf { active && it.isFinite() }
        ?.coerceIn(0f, 1f)
    return RavenResolvedWindowBlur(
        enabled = active,
        blurBehindRadiusPx = clampedBehind,
        backgroundBlurRadiusPx = clampedBackground,
        dimAmount = clampedDim,
    )
}

/** Returns the bottom-sheet scrim alpha paired with [blurActive]. */
fun resolveSheetScrimAlpha(blurActive: Boolean): Float =
    if (blurActive) RAVEN_SHEET_SCRIM_ALPHA_BLURRED else RAVEN_SHEET_SCRIM_ALPHA_FALLBACK

/**
 * Observes whether system cross-window blur is currently active (API 31+, `!reduceTransparency`,
 * and [WindowManager.isCrossWindowBlurEnabled] is `true`). Automatically tracks runtime changes
 * such as Battery Saver or accessibility blur toggles.
 */
@Composable
fun rememberCrossWindowBlurAvailable(
    reduceTransparency: Boolean = LocalReduceTransparency.current,
): Boolean {
    if (reduceTransparency || Build.VERSION.SDK_INT < RAVEN_WINDOW_BLUR_MIN_SDK) {
        return false
    }
    val context = LocalContext.current
    val windowManager = remember(context) {
        runCatching { context.getSystemService(WindowManager::class.java) }.getOrNull()
    }
    var systemEnabled by remember(windowManager) {
        mutableStateOf(Api31WindowBlurBridge.isCrossWindowBlurEnabled(windowManager))
    }

    DisposableEffect(windowManager) {
        if (windowManager == null) {
            return@DisposableEffect onDispose {}
        }
        val listener = Consumer<Boolean> { enabled ->
            systemEnabled = enabled
        }
        val registered = Api31WindowBlurBridge.addListener(windowManager, listener)
        systemEnabled = Api31WindowBlurBridge.isCrossWindowBlurEnabled(windowManager)
        onDispose {
            if (registered) {
                Api31WindowBlurBridge.removeListener(windowManager, listener)
            }
        }
    }

    return supportsCrossWindowBlur(
        sdkInt = Build.VERSION.SDK_INT,
        reduceTransparency = reduceTransparency,
        systemCrossWindowBlurEnabled = systemEnabled,
    )
}

/**
 * Applies Android 12+ (API 31+) cross-window blur (`Window.setBackgroundBlurRadius` +
 * `FLAG_BLUR_BEHIND` / `blurBehindRadius`) to the enclosing Compose dialog or bottom-sheet
 * [Window]. Safe no-op below API 31, when [LocalReduceTransparency] is enabled, or when the
 * system disables cross-window blur.
 */
@Composable
fun RavenWindowBlurEffect(
    config: RavenWindowBlurConfig = RavenWindowBlurConfig.Dialog,
    enabled: Boolean = true,
) {
    val reduceTransparency = LocalReduceTransparency.current
    if (!enabled || reduceTransparency || Build.VERSION.SDK_INT < RAVEN_WINDOW_BLUR_MIN_SDK) {
        return
    }
    val view = LocalView.current
    val density = LocalDensity.current
    val blurAvailable = rememberCrossWindowBlurAvailable(reduceTransparency = reduceTransparency)

    val resolved = remember(config, density, blurAvailable, reduceTransparency) {
        val behindPx = with(density) { config.blurBehindRadius.toPx().roundToInt() }
        val backgroundPx = with(density) { config.backgroundBlurRadius.toPx().roundToInt() }
        resolveWindowBlur(
            blurBehindRadiusPx = behindPx,
            backgroundBlurRadiusPx = backgroundPx,
            dimAmountWhenBlurred = config.dimAmountWhenBlurred,
            sdkInt = Build.VERSION.SDK_INT,
            reduceTransparency = reduceTransparency,
            systemCrossWindowBlurEnabled = blurAvailable,
        )
    }

    val dialogWindow = remember(view) { findDialogWindow(view) }

    DisposableEffect(dialogWindow, resolved) {
        val window = dialogWindow ?: return@DisposableEffect onDispose {}
        val previousDim = Api31WindowBlurBridge.apply(window, resolved)
        onDispose {
            Api31WindowBlurBridge.clear(window, restoreDimAmount = previousDim)
        }
    }
}

internal fun findDialogWindow(view: View): Window? {
    var parent: ViewParent? = view.parent
    while (parent != null) {
        if (parent is DialogWindowProvider) {
            return parent.window
        }
        parent = parent.parent
    }
    return null
}

@RequiresApi(Build.VERSION_CODES.S)
private object Api31WindowBlurBridge {
    fun isCrossWindowBlurEnabled(windowManager: WindowManager?): Boolean =
        runCatching { windowManager?.isCrossWindowBlurEnabled == true }.getOrDefault(false)

    fun addListener(
        windowManager: WindowManager,
        listener: Consumer<Boolean>,
    ): Boolean = runCatching {
        windowManager.addCrossWindowBlurEnabledListener(listener)
        true
    }.getOrDefault(false)

    fun removeListener(
        windowManager: WindowManager,
        listener: Consumer<Boolean>,
    ) {
        runCatching {
            windowManager.removeCrossWindowBlurEnabledListener(listener)
        }
    }

    /**
     * Applies [resolved] blur settings to [window]. Returns the prior `dimAmount` if overridden so
     * it can be restored cleanly on dispose.
     */
    fun apply(window: Window, resolved: RavenResolvedWindowBlur): Float? = runCatching {
        val attrs = window.attributes
        val previousDim = if (resolved.dimAmount != null) attrs.dimAmount else null
        if (resolved.enabled && resolved.blurBehindRadiusPx > 0) {
            attrs.flags = attrs.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            attrs.blurBehindRadius = resolved.blurBehindRadiusPx
        } else {
            attrs.flags = attrs.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
            attrs.blurBehindRadius = 0
        }
        resolved.dimAmount?.let { dim ->
            attrs.dimAmount = dim
        }
        window.attributes = attrs
        if (resolved.enabled && resolved.backgroundBlurRadiusPx > 0) {
            window.setBackgroundBlurRadius(resolved.backgroundBlurRadiusPx)
        } else {
            window.setBackgroundBlurRadius(0)
        }
        previousDim
    }.getOrNull()

    fun clear(window: Window, restoreDimAmount: Float?) {
        runCatching {
            val attrs = window.attributes
            attrs.flags = attrs.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
            attrs.blurBehindRadius = 0
            if (restoreDimAmount != null && restoreDimAmount.isFinite()) {
                attrs.dimAmount = restoreDimAmount
            }
            window.attributes = attrs
            window.setBackgroundBlurRadius(0)
        }
    }
}
