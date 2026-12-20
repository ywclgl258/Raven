package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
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
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.model.WorkSection

private const val WorkCoverRatio = 0.75f

internal fun stackWorkCover(width: Dp, fontScale: Float) = width < 520.dp || fontScale >= 1.5f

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
    val viewport = rememberRavenWindowSize()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = stackWorkCover(maxWidth, LocalDensity.current.fontScale)
        val ratio = coverAspectRatio?.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.65f, 2f) ?: WorkCoverRatio
        val heightLimit = (viewport.heightDp.dp * 0.48f).coerceIn(256.dp, 360.dp)
        val width = if (stack) maxWidth * (ratio * 0.96f).coerceIn(0.68f, 1f) else maxWidth * 0.43f
        val poster = @Composable {
            Box(Modifier.width(minOf(width, heightLimit * ratio, 460.dp)).aspectRatio(ratio)) { cover?.invoke() }
        }
        val text = @Composable {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
                info()
            }
        }
        if (cover == null) {
            text()
        } else if (stack) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
            ) {
                poster()
                text()
            }
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(RavenSpacing.GridRow),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                poster()
                Box(Modifier.weight(1f)) { text() }
            }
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
    val label = title.ifBlank { stringResource(R.string.raven_detail_unknown_title) }
    var expanded by rememberSaveable(label) { mutableStateOf(false) }
    var overflow by remember(label) { mutableStateOf(false) }
    val toggle = if (expanded || overflow) {
        val action = if (expanded) R.string.raven_detail_title_collapse else R.string.raven_detail_title_expand
        Modifier.clickable(onClickLabel = stringResource(action)) { expanded = !expanded }
    } else Modifier
    Text(
        text = label,
        modifier = modifier.semantics { heading() }.then(toggle),
        style = MaterialTheme.typography.headlineLarge,
        color = LocalRavenColors.current.inkPrimary,
        maxLines = if (expanded) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow },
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
            if (onClick == null || (requireId && author.id.isBlank())) {
                RavenTag(author.name)
            } else {
                RavenCompactTagPill(
                    label = author.name,
                    leadingIcon = RavenIcons.Outlined.Person,
                    onClick = { onClick(author) },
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

@Composable
fun RavenWorkLoading(
    layout: RavenWorkDetailLayout,
    placeholderItem: MediaItem? = null,
    coverAspectRatio: Float? = null,
    coverContentScale: ContentScale = ContentScale.Crop,
) {
    Row(Modifier.fillMaxWidth()) {
        WorkSummarySkeleton(
            modifier = if (layout.twoPane) Modifier.width(layout.overviewWidth) else Modifier.fillMaxWidth(),
            placeholderItem = placeholderItem,
            coverAspectRatio = coverAspectRatio ?: placeholderItem?.coverAspectRatio,
            coverContentScale = coverContentScale,
        )
        if (layout.twoPane) RavenLoadingSkeleton(modifier = Modifier.weight(1f))
    }
}

@Composable
private fun WorkSummarySkeleton(
    modifier: Modifier,
    placeholderItem: MediaItem?,
    coverAspectRatio: Float?,
    coverContentScale: ContentScale,
) {
    val progress = rememberRavenShimmerProgress()
    val hasCover = !placeholderItem?.coverUrl.isNullOrBlank()
    val hasTitle = !placeholderItem?.title.isNullOrBlank()
    Column(
        modifier.padding(horizontal = RavenSpacing.ScreenHorizontal).padding(top = RavenSpacing.GridRow),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        RavenWorkSummary(
            cover = {
                if (hasCover && placeholderItem != null) {
                    RavenWorkCover(
                        url = placeholderItem.coverUrl,
                        siteId = placeholderItem.siteId,
                        title = placeholderItem.title,
                        contentScale = coverContentScale,
                        onClick = null,
                    )
                } else {
                    RavenSkeletonBox(Modifier.fillMaxSize(), RavenShapes.CardShape, progress = progress)
                }
            },
            coverAspectRatio = coverAspectRatio,
        ) {
            if (hasTitle && placeholderItem != null) {
                RavenDetailTitle(placeholderItem.title)
            } else {
                RavenSkeletonBox(Modifier.fillMaxWidth().height(28.dp), progress = progress)
            }
            RavenSkeletonBox(Modifier.fillMaxWidth(0.58f).height(20.dp), progress = progress)
            RavenSkeletonBox(Modifier.fillMaxWidth(0.82f).height(16.dp), progress = progress)
        }
        RavenSkeletonBox(Modifier.fillMaxWidth().height(52.dp), RavenShapes.ButtonShape, progress = progress)
        RavenSkeletonBox(Modifier.fillMaxWidth().height(60.dp), RavenShapes.CardShape, progress = progress)
    }
}
