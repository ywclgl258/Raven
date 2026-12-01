package com.raven.app.feature.library

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.theme.LocalMotionReduced

// animateItem is scoped to a lazy item.
@Suppress("ModifierFactoryExtensionFunction")
@Composable
internal fun LazyItemScope.libraryItemMotion(): Modifier =
    if (LocalMotionReduced.current) Modifier else Modifier.animateItem(fadeInSpec = null)
