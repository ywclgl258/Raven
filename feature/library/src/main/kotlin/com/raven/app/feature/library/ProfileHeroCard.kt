package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ambientHeroGlow
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular

@Composable
internal fun BoxScope.ProfileHeroActions(
    hero: ProfileHeroItem,
    onContinueClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RavenStatusPill(
                text = hero.statusBadge,
                tone = if (hero.source == ProfileHeroSource.CONTINUE_ACTIVITY) {
                    RavenStatusTone.ACCENT
                } else {
                    RavenStatusTone.NEUTRAL
                },
            )
            RavenStatusPill(
                text = hero.siteLabel,
                tone = RavenStatusTone.NEUTRAL,
            )
        }

        Text(
            text = hero.title,
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            color = colors.inkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        Text(
            text = hero.resumeCaption,
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RavenPrimaryButton(
                text = hero.ctaLabel,
                onClick = onContinueClick,
                modifier = Modifier.testTag("profile_hero_cta"),
                variant = RavenPrimaryButtonVariant.Cta,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                leadingIcon = RavenIcons.Filled.PlayArrow,
            )
        }
    }
}

@Composable
internal fun ProfileHeroFeatureCard(
    hero: ProfileHeroItem,
    onContinueClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(248.dp)
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onContinueClick,
            )
            .testTag("profile_hero_card"),
    ) {
        RavenImage(
            url = hero.coverUrl,
            siteId = hero.siteId,
            contentDescription = hero.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .ambientHeroGlow(tint = colors.crimson, alpha = 0.14f)
                .background(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to colors.canvas.copy(alpha = 0.25f),
                            0.45f to colors.canvas.copy(alpha = 0.58f),
                            0.85f to colors.canvas.copy(alpha = 0.90f),
                            1.0f to colors.scrimBottom,
                        ),
                    ),
                ),
        )

        ProfileHeroActions(hero, onContinueClick)

        if (hero.progressFraction != null && hero.progressFraction > 0f) {
            RavenCrimsonProgressBar(
                fraction = hero.progressFraction,
                trackHeight = 3.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            )
        }
    }
}
