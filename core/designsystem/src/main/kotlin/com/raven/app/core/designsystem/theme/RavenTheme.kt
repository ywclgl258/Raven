package com.raven.app.core.designsystem.theme

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.ViewTreeObserver
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import com.raven.app.core.model.ThemeMode

/**
 * Boss Key ("一键封面模糊 / 安全封面模式") switch consumed by [com.raven.app.core.designsystem.component.RavenImage].
 * When enabled, covers with `allowPrivacyBlur = true` are blurred (API 31+) or masked with an
 * opaque Dark Obsidian veil (API 24–30).
 */
val LocalSafeCoverMode = compositionLocalOf { false }

/** Root Material 3 theme for Raven. Dark Obsidian is the default appearance. */
@Composable
fun RavenTheme(
    reduceTransparency: Boolean = false,
    uiSoundEffectsEnabled: Boolean = true,
    safeCoverMode: Boolean = false,
    themeMode: ThemeMode = ThemeMode.DARK,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val darkTheme = resolveRavenDarkTheme(themeMode)
    val colorScheme = ravenColorScheme(darkTheme, dynamicColor)
    val extendedColors = remember(colorScheme, darkTheme) { colorScheme.toRavenColors(darkTheme) }
    val motionReduced = rememberSystemMotionReduced()
    val feedbackController = rememberRavenFeedbackController(uiSoundEffectsEnabled)

    CompositionLocalProvider(
        LocalRavenColors provides extendedColors,
        LocalRavenDarkTheme provides darkTheme,
        LocalReduceTransparency provides reduceTransparency,
        LocalMotionReduced provides motionReduced,
        LocalSafeCoverMode provides safeCoverMode,
        LocalRavenFeedback provides feedbackController,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = RavenTypography,
            shapes = RavenShapes.MaterialShapes,
        ) {
            CompositionLocalProvider(LocalContentColor provides extendedColors.inkPrimary, content = content)
        }
    }
}

@Composable
private fun rememberRavenFeedbackController(uiSoundEffectsEnabled: Boolean): AndroidRavenFeedbackController {
    val context = LocalContext.current.applicationContext
    val currentHaptic by rememberUpdatedState(LocalHapticFeedback.current)
    val currentSoundEnabled by rememberUpdatedState(uiSoundEffectsEnabled)
    val controller = remember(context) {
        AndroidRavenFeedbackController(
            context = context,
            hapticProvider = { currentHaptic },
            soundEnabledProvider = { currentSoundEnabled },
        )
    }
    DisposableEffect(controller) {
        onDispose { controller.release() }
    }
    return controller
}

@Composable
private fun rememberSystemMotionReduced(): Boolean {
    val context = LocalContext.current
    val view = LocalView.current
    var motionReduced by remember(context) { mutableStateOf(isSystemMotionReduced(context)) }

    DisposableEffect(context, view) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                motionReduced = isSystemMotionReduced(context)
            }
        }
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) {
                motionReduced = isSystemMotionReduced(context)
            }
        }
        runCatching {
            val scaleUri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
            if (scaleUri != null) {
                resolver.registerContentObserver(scaleUri, false, observer)
            }
        }
        runCatching {
            view.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
        }
        onDispose {
            runCatching { resolver.unregisterContentObserver(observer) }
            runCatching {
                if (view.viewTreeObserver.isAlive) {
                    view.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
                }
            }
        }
    }
    return motionReduced
}

/**
 * Ergonomic accessors for Raven theme tokens inside `@Composable` scopes.
 */
object RavenTheme {
    val colors: RavenExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalRavenColors.current

    val shapes: RavenShapes
        get() = RavenShapes

    val reduceTransparency: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalReduceTransparency.current

    val motionReduced: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalMotionReduced.current

    val safeCoverMode: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalSafeCoverMode.current
}

private fun isSystemMotionReduced(context: Context): Boolean = runCatching {
    val scale = Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    )
    scale <= 0f
}.getOrDefault(false)
