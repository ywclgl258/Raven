package com.raven.app.feature.browse

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil3.compose.LocalPlatformContext
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.raven.app.core.designsystem.component.LocalRavenImageRequestDecorator
import com.raven.app.core.designsystem.component.RavenHeroBanner
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.extractAmbientCoverColor
import com.raven.app.core.model.SiteDescriptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun cinemaHeroAmbientTint(
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    safeCoverMode: Boolean,
    activeHeroIndex: MutableIntState,
): Color {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val platformContext = LocalPlatformContext.current
    val imageDecorator = LocalRavenImageRequestDecorator.current
    val activeHero = uiState.heroItems.getOrNull(activeHeroIndex.intValue) ?: uiState.heroItems.firstOrNull()
    var sampledAmbientColor by remember(activeSite.id) { mutableStateOf(colors.crimson) }
    LaunchedEffect(activeHero?.coverUrl, activeSite.id, motionReduced, safeCoverMode) {
        val coverUrl = activeHero?.coverUrl.orEmpty()
        if (coverUrl.isBlank() || motionReduced || safeCoverMode) {
            sampledAmbientColor = colors.crimson
            return@LaunchedEffect
        }
        val extracted = withContext(Dispatchers.Default) {
            runCatching {
                val request = imageDecorator(
                    ImageRequest.Builder(platformContext)
                        .data(coverUrl)
                        .size(64, 64)
                        .allowHardware(false),
                    activeSite.id,
                ).build()
                val result = platformContext.imageLoader.execute(request) as? SuccessResult
                val bitmap = result?.image?.toBitmap()
                extractAmbientCoverColor(bitmap, fallback = colors.crimson)
            }.getOrElse { failure ->
                if (failure is CancellationException) throw failure
                colors.crimson
            }
        }
        sampledAmbientColor = extracted
    }
    val heroAmbientTint by animateColorAsState(
        targetValue = sampledAmbientColor,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(durationMillis = RavenMotion.CONTENT_REVEAL_MS)
        },
        label = "heroAmbientTint",
    )
    return heroAmbientTint
}

internal fun LazyListScope.cinemaHero(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    navigator: BrowseNavigator,
    activeHeroIndex: MutableIntState,
    isAudioSite: Boolean,
    heroAmbientTint: Color,
    hasHero: Boolean,
) {
    if (hasHero) {
        item(key = "cinema_hero_banner") {
            RavenHeroBanner(
                items = uiState.heroItems,
                onPlayClick = { navigator.openMedia(it) },
                onWatchLaterClick = actions.onToggleWatchLater,
                onItemClick = { navigator.openMedia(it) },
                isInWatchLater = { it.compositeKey in uiState.watchLaterKeys },
                primaryActionLabel = if (isAudioSite) "立即收听" else "播放",
                ambientTint = heroAmbientTint,
                ambientGlowAlpha = RavenMotion.clampAmbientGlowAlpha(0.15f),
                onCurrentPageChanged = { page -> activeHeroIndex.intValue = page },
                modifier = Modifier.testTag("hero_play_button"),
            )
        }
    } else {
        item(key = "cinema_top_spacer") {
            Spacer(
                modifier = Modifier
                    .statusBarsPadding()
                    .height(64.dp),
            )
        }
    }
}
