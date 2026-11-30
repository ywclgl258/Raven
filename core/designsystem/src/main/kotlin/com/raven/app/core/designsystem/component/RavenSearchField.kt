package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RAVEN_AMBIENT_MICRO_TARGET_FPS
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.motion.ambientPingPong
import com.raven.app.core.designsystem.motion.rememberRavenAmbientTime
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes

/**
 * The SINGLE unified search input pill used across all screens in Raven
 * (Search, Cross-Site Search, Favorites, Downloads, Shelves, Subscriptions, Backup).
 *
 * Uses `Surface2` (`#1B1B22`) pill geometry with crisp focus hairline, `>= 48dp` interactive height,
 * and 200% font-scale resilience via [BasicTextField].
 */
@Composable
fun RavenSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "搜索作品、标签、作者…",
    onSearch: ((String) -> Unit)? = null,
    onClear: (() -> Unit)? = null,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    focusRequester: FocusRequester? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val feedback = LocalRavenFeedback.current
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val focusBreathTime = rememberRavenAmbientTime(
        enabled = focused && !motionReduced,
        targetFps = RAVEN_AMBIENT_MICRO_TARGET_FPS,
        staticTime = 1.2f,
    )
    var textFieldValueState by remember {
        mutableStateOf(
            TextFieldValue(
                text = query,
                selection = TextRange(query.length),
            ),
        )
    }
    val pendingDispatched = remember { ArrayDeque<String>() }
    var lastExternalQuery by remember { mutableStateOf(query) }

    SideEffect {
        if (query != lastExternalQuery) {
            lastExternalQuery = query
            val matchedIndex = pendingDispatched.indexOf(query)
            if (matchedIndex >= 0) {
                repeat(matchedIndex + 1) { pendingDispatched.removeFirst() }
            } else if (query != textFieldValueState.text) {
                pendingDispatched.clear()
                textFieldValueState = TextFieldValue(
                    text = query,
                    selection = TextRange(query.length),
                )
            }
        } else if (!focused && query != textFieldValueState.text && pendingDispatched.isEmpty()) {
            textFieldValueState = TextFieldValue(
                text = query,
                selection = TextRange(query.length),
            )
        }
    }

    val currentText = textFieldValueState.text

    val searchIconTint by animateColorAsState(
        targetValue = if (focused) colors.crimson else colors.inkSecondary,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(
                durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                easing = RavenMotion.HarmonyDecelerationEasing,
            )
        },
        label = "ravenSearchIconTint",
    )
    val capsuleBackground = remember(focused, colors.surface2, colors.surface1, reduceTransparency) {
        if (reduceTransparency) {
            SolidColor(colors.surface2)
        } else if (focused) {
            Brush.verticalGradient(colors = listOf(colors.surface2, colors.surface1.copy(alpha = 0.96f)))
        } else {
            Brush.verticalGradient(colors = listOf(colors.surface2.copy(alpha = 0.94f), colors.surface1.copy(alpha = 0.90f)))
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .graphicsLayer()
            .drawWithCache {
                val unfocusedBorderBrush = if (reduceTransparency) {
                    SolidColor(colors.outlineSubtle)
                } else {
                    Brush.verticalGradient(colors = listOf(colors.lightRimTop, colors.hairline))
                }
                onDrawWithContent {
                    if (focused && !reduceTransparency) {
                        val pulse = if (motionReduced) {
                            0.5f
                        } else {
                            ambientPingPong(focusBreathTime.value, 1.8f) { it }
                        }
                        val haloSpread = 2.5.dp.toPx()
                        drawRoundRect(
                            color = colors.accentGlow.copy(alpha = 0.16f + 0.12f * pulse),
                            topLeft = Offset(-haloSpread, -haloSpread),
                            size = Size(size.width + haloSpread * 2f, size.height + haloSpread * 2f),
                            cornerRadius = CornerRadius(
                                size.height * 0.5f + haloSpread,
                                size.height * 0.5f + haloSpread,
                            ),
                        )
                    }
                    drawContent()
                    val strokePx = if (focused) 1.25.dp.toPx() else 0.5.dp.toPx()
                    val inset = strokePx * 0.5f
                    val borderSize = Size(size.width - strokePx, size.height - strokePx)
                    val innerCorner = CornerRadius(borderSize.height * 0.5f, borderSize.height * 0.5f)
                    if (focused) {
                        val pulse = if (motionReduced) {
                            0.6f
                        } else {
                            ambientPingPong(focusBreathTime.value, 1.8f) { it }
                        }
                        drawRoundRect(
                            color = colors.crimson.copy(alpha = 0.72f + 0.23f * pulse),
                            topLeft = Offset(inset, inset),
                            size = borderSize,
                            cornerRadius = innerCorner,
                            style = Stroke(width = strokePx),
                        )
                    } else {
                        drawRoundRect(
                            brush = unfocusedBorderBrush,
                            topLeft = Offset(inset, inset),
                            size = borderSize,
                            cornerRadius = innerCorner,
                            style = Stroke(width = strokePx),
                        )
                    }
                }
            }
            .clip(RavenShapes.PillShape)
            .background(capsuleBackground)
            .padding(start = 14.dp, end = 4.dp)
            .testTag("raven_search_field"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenMorphIcon(
            glyph = if (focused) RavenMorphIcons.SearchActive else RavenMorphIcons.SearchOutline,
            tint = searchIconTint,
            size = 20.dp,
            strokeWidth = 1.9.dp,
            springPreset = MorphSpringPreset.SNAPPY,
        )

        Spacer(modifier = Modifier.width(10.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (currentText.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = textFieldValueState,
                onValueChange = { updated ->
                    val textChanged = updated.text != textFieldValueState.text
                    textFieldValueState = updated
                    if (textChanged) {
                        if (pendingDispatched.size >= 32) {
                            pendingDispatched.removeFirst()
                        }
                        pendingDispatched.addLast(updated.text)
                        onQueryChange(updated.text)
                    }
                },
                enabled = enabled,
                readOnly = readOnly,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.inkPrimary),
                cursorBrush = SolidColor(colors.crimson),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = { onSearch?.invoke(textFieldValueState.text) },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                    .onFocusChanged { state -> focused = state.isFocused }
                    .onPreviewKeyEvent { keyEvent ->
                        if (keyEvent.type == KeyEventType.KeyUp && keyEvent.key == Key.Escape) {
                            if (textFieldValueState.text.isNotEmpty()) {
                                textFieldValueState = TextFieldValue(text = "", selection = TextRange.Zero)
                                pendingDispatched.clear()
                                if (onClear != null) onClear() else onQueryChange("")
                            } else {
                                focusManager.clearFocus()
                            }
                            true
                        } else {
                            false
                        }
                    },
            )
        }

        AnimatedVisibility(
            visible = currentText.isNotEmpty() && enabled && !readOnly,
            enter = if (motionReduced) {
                fadeIn(snap())
            } else {
                fadeIn(
                    animationSpec = tween(
                        durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                        easing = RavenMotion.HarmonyDecelerationEasing,
                    ),
                ) + scaleIn(
                    initialScale = 0.8f,
                    animationSpec = tween(
                        durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                        easing = RavenMotion.HarmonyDecelerationEasing,
                    ),
                )
            },
            exit = if (motionReduced) {
                fadeOut(snap())
            } else {
                fadeOut(
                    animationSpec = tween(
                        durationMillis = 120,
                        easing = RavenMotion.HarmonyDecelerationEasing,
                    ),
                ) + scaleOut(
                    targetScale = 0.8f,
                    animationSpec = tween(
                        durationMillis = 120,
                        easing = RavenMotion.HarmonyDecelerationEasing,
                    ),
                )
            },
        ) {
            val clearInteraction = remember { MutableInteractionSource() }
            IconButton(
                onClick = {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    textFieldValueState = TextFieldValue(text = "", selection = TextRange.Zero)
                    pendingDispatched.clear()
                    if (lastExternalQuery.isNotEmpty()) {
                        pendingDispatched.addLast("")
                    }
                    if (onClear != null) {
                        onClear()
                    } else {
                        onQueryChange("")
                    }
                },
                interactionSource = clearInteraction,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .ravenSquashPress(interactionSource = clearInteraction)
                    .testTag("raven_search_clear"),
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(colors.surface3)
                        .border(0.5.dp, colors.hairline, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "清除搜索内容",
                        tint = colors.inkSecondary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }

        if (trailingContent != null) {
            trailingContent()
        }
    }
}
