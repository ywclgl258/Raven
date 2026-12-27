package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.R
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RAVEN_LONGFORM_MAX_WIDTH
import com.raven.app.core.designsystem.theme.RavenBodyParagraphStyle
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.model.WorkSection

private const val WorkCoverRatio = 0.75f

internal fun workCoverRatio(ratio: Float?): Float =
    ratio?.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.65f, 2f) ?: WorkCoverRatio

internal fun workCoverHeightLimit(windowHeight: Dp): Dp = (windowHeight * 0.4f).coerceIn(144.dp, 360.dp)

/** Common reading/listening order, independent of the source and its catalog. */
@Composable
fun RavenWorkOverview(
    title: String,
    description: String,
    cover: @Composable () -> Unit,
    metadata: @Composable () -> Unit,
    primaryAction: @Composable () -> Unit,
    actions: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    creators: @Composable () -> Unit = {},
    layout: WorkLayout = WorkLayout.Default,
    coverAspectRatio: Float? = null,
    hasCover: Boolean = true,
    tags: @Composable () -> Unit = {},
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RavenSpacing.Section)) {
        Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item)) {
            RavenWorkSummary(cover.takeIf { hasCover }, coverAspectRatio) {
                RavenDetailTitle(title)
                creators()
                metadata()
            }
            primaryAction()
            actions()
        }
        layout.sections(WorkSection.TAGS, WorkSection.DESCRIPTION).forEach { section ->
            key(section) {
                if (section == WorkSection.TAGS) tags()
                else if (description.isNotBlank()) {
                    RavenDetailDescription(remember(description) { AnnotatedString(description.trim()) })
                }
            }
        }
    }
}

@Composable
fun RavenWorkSummary(
    cover: (@Composable () -> Unit)?,
    coverAspectRatio: Float? = null,
    info: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        if (cover != null) {
            val ratio = workCoverRatio(coverAspectRatio)
            val maxHeight = workCoverHeightLimit(rememberRavenWindowSize().heightDp.dp)
            Box(Modifier.widthIn(max = maxHeight * ratio).fillMaxWidth().aspectRatio(ratio)) {
                cover()
            }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
            info()
        }
    }
}

@Composable
fun RavenWorkCover(
    url: String,
    siteId: SiteId,
    title: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    clickLabel: String? = null,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val feedback = LocalRavenFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val tap = if (onClick == null) Modifier else Modifier
        .ravenSpringPress(interactionSource = interaction)
        .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClickLabel = clickLabel) {
            feedback.perform(RavenFeedbackEffect.TAP)
            onClick()
        }
    Box(
        modifier.fillMaxSize()
            .semantics { contentDescription = title }
            .then(tap).ravenCardSurface(),
    ) {
        RavenImage(
            url = url,
            siteId = siteId,
            contentScale = contentScale,
            modifier = Modifier.fillMaxSize(),
        )
        overlay()
    }
}

@Composable
fun RavenDetailTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title.ifBlank { stringResource(R.string.raven_detail_unknown_title) },
        modifier = modifier.fillMaxWidth().semantics { heading() },
        style = MaterialTheme.typography.headlineSmall.copy(lineBreak = LineBreak.Heading),
        color = LocalRavenColors.current.inkPrimary,
    )
}

@Composable
fun RavenDetailCreators(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
fun RavenDetailAuthors(
    authors: List<AuthorRef>,
    onClick: ((AuthorRef) -> Unit)?,
    fallback: AuthorRef? = null,
    onLongClick: ((AuthorRef) -> Unit)? = null,
    requireId: Boolean = false,
) {
    val credits = authors.filter { it.name.isNotBlank() }
        .ifEmpty { listOfNotNull(fallback?.takeIf { it.name.isNotBlank() }) }
    if (credits.isEmpty()) return
    RavenDetailCreators {
        credits.forEach { author ->
            val canClick = onClick != null && (!requireId || author.id.isNotBlank())
            if (!canClick && onLongClick == null) {
                RavenTag(author.name)
            } else {
                RavenCompactTagPill(
                    label = author.name,
                    leadingIcon = RavenIcons.Outlined.Person,
                    onClick = { if (canClick) onClick(author) else onLongClick?.invoke(author) },
                    onLongClick = onLongClick?.let { callback -> { callback(author) } },
                )
            }
        }
    }
}

@Composable
fun RavenDetailDescription(description: AnnotatedString, modifier: Modifier = Modifier) {
    if (description.isBlank()) return
    var expanded by rememberSaveable(description.text) { mutableStateOf(false) }
    var overflow by remember(description.text) { mutableStateOf(false) }
    val motionReduced = LocalMotionReduced.current
    val action = stringResource(if (expanded) R.string.raven_detail_collapse else R.string.raven_detail_expand)
    val toggle: (() -> Unit)? = if (expanded || overflow) ({ expanded = !expanded }) else null
    Column(
        modifier.fillMaxWidth().animateContentSize(
            animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
        ),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
    ) {
        RavenSectionHeader(
            title = stringResource(R.string.raven_detail_description),
            actionLabel = action,
            onActionClick = toggle,
            showActionChevron = false,
            horizontalPadding = 0.dp,
        )
        Text(
            text = description,
            modifier = Modifier.widthIn(max = RAVEN_LONGFORM_MAX_WIDTH).then(
                if (toggle != null) Modifier.clickable(onClickLabel = action, onClick = toggle) else Modifier,
            ),
            style = RavenBodyParagraphStyle,
            color = LocalRavenColors.current.inkSecondary,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow },
        )
    }
}
