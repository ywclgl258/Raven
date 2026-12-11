package com.raven.app.feature.library

import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ImageFavorite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

@Composable
internal fun ImageAlbumSlide(
    media: ImageFavoritesAlbumMedia,
    onDismiss: () -> Unit,
    favorite: ImageFavorite,
) {
    val slideColors = LocalRavenColors.current
    var bitmap by remember(favorite) { mutableStateOf<ImageBitmap?>(null) }
    var loading by remember(favorite) { mutableStateOf(true) }
    LaunchedEffect(media, favorite) {
        loading = true
        bitmap = try {
            media.loadSlide(favorite).asImageBitmap()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            RavenLog.w("ImageAlbumSlideshow", "cover load failed (${error.javaClass.simpleName})")
            null
        } finally {
            loading = false
        }
    }
    Box(
        modifier = Modifier.fillMaxSize().clickable(onClickLabel = "关闭幻灯片", onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = bitmap
        when {
            loaded != null -> Image(
                bitmap = loaded,
                contentDescription = "${favorite.mediaTitle} · 第 ${favorite.pageIndex.coerceAtLeast(1)} 页",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
            loading -> RavenCircularProgress(color = slideColors.crimson)
            else -> Text(
                text = "无法加载图片（点击退出）",
                style = MaterialTheme.typography.bodyMedium,
                color = slideColors.inkSecondary,
            )
        }
    }
}

@Composable
internal fun ImageFavoritesSlideshow(
    slides: ImageFavoritesSlides,
    media: ImageFavoritesAlbumMedia,
    onDismiss: () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val motionReduced = LocalMotionReduced.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            securePolicy = SecureFlagPolicy.Inherit,
        ),
    ) {
        val view = LocalView.current
        DisposableEffect(view) {
            // The dialog owns the immersive flags, so closing it restores the host window's policy.
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(WindowInsetsCompat.Type.systemBars())
                }
            }
            onDispose { }
        }
        val pager = rememberPagerState(initialPage = slides.startPage) { slides.images.size }
        val settledPage = pager.settledPage
        LaunchedEffect(lifecycle, settledPage, motionReduced) {
            if (slides.images.size < 2) return@LaunchedEffect
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                do {
                    delay(SLIDE_DURATION_MS)
                } while (pager.isScrollInProgress)
                val next = (settledPage + 1) % slides.images.size
                if (motionReduced || next == 0) pager.scrollToPage(next) else pager.animateScrollToPage(next)
            }
        }
        val slideColors = LocalRavenColors.current
        HorizontalPager(
            state = pager,
            key = { slides.images[it].id },
            modifier = Modifier.fillMaxSize().background(slideColors.canvas).testTag("image_favorites_slideshow"),
        ) { index ->
            val favorite = slides.images[index]
            ImageAlbumSlide(media, onDismiss, favorite)
        }
    }
}

internal const val SLIDE_DURATION_MS = 5_000L
