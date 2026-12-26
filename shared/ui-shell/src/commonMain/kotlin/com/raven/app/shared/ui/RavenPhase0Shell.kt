package com.raven.app.shared.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.raven.app.shared.bridge.CoreHealthSnapshot
import com.raven.app.shared.bridge.PluginSummaryModel
import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.designsystem.component.LocalRavenBreakpointSpec
import com.raven.app.shared.designsystem.component.RavenPrimaryButton
import com.raven.app.shared.designsystem.component.RavenResponsiveContainer
import com.raven.app.shared.designsystem.component.RavenSecondaryButton
import com.raven.app.shared.designsystem.component.RavenSurfaceCard
import com.raven.app.shared.designsystem.component.RavenTextField
import com.raven.app.shared.designsystem.theme.HARMONYOS_SANS_ATTRIBUTION
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.RavenTheme
import com.raven.app.shared.designsystem.theme.RavenThemeMode
import com.raven.app.shared.designsystem.theme.tabular
import kotlinx.coroutines.launch

@Composable
fun RavenPhase0Shell(
    bridge: RavenCoreBridge,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var themeMode by remember { mutableStateOf(RavenThemeMode.DARK) }
    var health by remember { mutableStateOf<CoreHealthSnapshot?>(null) }
    var plugins by remember { mutableStateOf<List<PluginSummaryModel>>(emptyList()) }
    var kvValue by remember { mutableStateOf<String?>(null) }
    var pingInput by remember { mutableStateOf("https://Example.COM/raven#p0") }
    var pingOutput by remember { mutableStateOf("Ready") }
    var errorText by remember { mutableStateOf<String?>(null) }

    fun refreshCoreState() {
        runCatching {
            health = bridge.healthCheck()
            plugins = bridge.listPlugins()
            bridge.kvPut("last_phase0_check", "ok")
            kvValue = bridge.kvGet("last_phase0_check")
        }.onFailure { errorText = it.message ?: it.toString() }
    }

    LaunchedEffect(bridge) { refreshCoreState() }

    RavenTheme(themeMode = themeMode) {
        val colors = LocalRavenColors.current
        RavenResponsiveContainer(modifier = modifier) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = RavenSpacing.GridRow),
                verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
            ) {
                ShellHeader(
                    themeMode = themeMode,
                    onToggleTheme = {
                        themeMode = if (themeMode == RavenThemeMode.DARK) RavenThemeMode.LIGHT else RavenThemeMode.DARK
                    },
                )
                HealthCard(health = health, kvValue = kvValue, plugins = plugins)
                PluginPingCard(
                    input = pingInput,
                    output = pingOutput,
                    canPing = plugins.isNotEmpty(),
                    onInputChange = { pingInput = it },
                    onRefresh = ::refreshCoreState,
                    onPing = {
                        val target = plugins.firstOrNull() ?: return@PluginPingCard
                        scope.launch {
                            runCatching { bridge.pingPlugin(target.id, pingInput) }
                                .onSuccess { pingOutput = it; errorText = null }
                                .onFailure { errorText = it.message ?: it.toString() }
                        }
                    },
                )
                errorText?.let {
                    Text(text = it, color = colors.error, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = HARMONYOS_SANS_ATTRIBUTION,
                    color = colors.inkTertiary,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun ShellHeader(
    themeMode: RavenThemeMode,
    onToggleTheme: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val spec = LocalRavenBreakpointSpec.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.TextTight)) {
            Text(
                text = "Raven v2 · HarmonyOS v5.0",
                style = MaterialTheme.typography.headlineSmall,
                color = colors.inkPrimary,
            )
            Text(
                text = "${spec.widthClass} · ${spec.columns} cols · margin=${spec.marginDp} · KMP + Rust + WASM",
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
            )
        }
        RavenSecondaryButton(
            text = if (themeMode == RavenThemeMode.DARK) "浅色" else "深色",
            onClick = onToggleTheme,
        )
    }
}

@Composable
private fun HealthCard(
    health: CoreHealthSnapshot?,
    kvValue: String?,
    plugins: List<PluginSummaryModel>,
) {
    val colors = LocalRavenColors.current
    RavenSurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Tight)) {
            Text("Rust Core & SQLite", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
            Text(
                text = health?.let {
                    "core=${it.coreVersion}  arch=${it.targetArch}  sqlite=${it.sqliteVersion}  user_version=${it.dbUserVersion}"
                } ?: "Loading...",
                color = colors.inkSecondary,
                style = MaterialTheme.typography.bodySmall.tabular(),
            )
            Text(
                text = "kv[last_phase0_check]=${kvValue ?: "<none>"}  loaded_plugins=${plugins.size}",
                color = colors.inkSecondary,
                style = MaterialTheme.typography.bodySmall.tabular(),
            )
            plugins.forEach { plugin ->
                Text(
                    text = "• ${plugin.id} (${plugin.primaryKind}) v${plugin.version} — ${plugin.name}",
                    color = colors.inkPrimary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun PluginPingCard(
    input: String,
    output: String,
    canPing: Boolean,
    onInputChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onPing: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenSurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item)) {
            Text(
                text = "WASM Component Ping (Host Kit)",
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkPrimary,
            )
            RavenTextField(
                value = input,
                onValueChange = onInputChange,
                label = "Input URL",
                placeholder = "https://example.com/path",
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Item)) {
                RavenPrimaryButton(text = "Ping WASM", onClick = onPing, enabled = canPing)
                RavenSecondaryButton(text = "Refresh Core", onClick = onRefresh)
            }
            Spacer(modifier = Modifier.height(RavenSpacing.TextTight))
            Text(
                text = output,
                color = colors.inkSecondary,
                style = MaterialTheme.typography.bodySmall.tabular(),
            )
        }
    }
}
