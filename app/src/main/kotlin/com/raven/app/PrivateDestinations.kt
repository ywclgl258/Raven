package com.raven.app

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.RavenRoute
import kotlin.reflect.KType

internal inline fun <reified T : RavenRoute> NavGraphBuilder.privateDestination(
    navController: NavHostController,
    visibility: State<PrivateLibraryVisibility?>,
    typeMap: Map<KType, NavType<*>> = emptyMap(),
    crossinline content: @Composable AnimatedVisibilityScope.(T) -> Unit,
) {
    composable<T>(typeMap = typeMap) { entry ->
        val policy = visibility.value ?: return@composable
        val route = entry.toRoute<T>()
        if (policy.allows(route)) content(route) else PrivateDestinationUnlock(navController)
    }
}

@Composable
private fun PrivateDestinationUnlock(navController: NavHostController) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        RavenTopBar(
            title = "隐私保护",
            navigationIcon = {
                RavenIconButton(
                    icon = RavenIcons.AutoMirrored.ArrowBack,
                    contentDescription = "返回",
                    onClick = { navController.popBackStack() },
                )
            },
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            RavenEmptyState(
                icon = RavenIcons.Outlined.Lock,
                title = "内容已隐藏",
                message = "当前内容受隐私空间保护，解锁后可继续查看",
                actionLabel = "前往隐私设置",
                onActionClick = {
                    navController.navigate(RavenRoute.Settings(section = "privacy")) {
                        launchSingleTop = true
                    }
                },
            )
        }
    }
}
