package com.raven.app.feature.reader.novel

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenStyledTextField
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextFieldConfig
import com.raven.app.core.designsystem.component.RavenTextFieldVariant
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.security.NovelTtsSourceConfig
import com.raven.app.core.security.NovelTtsSourceKind
import com.raven.app.core.security.NovelTtsSourceStore
import kotlinx.coroutines.launch

/** 阅读设置「音源」页：系统默认朗读 / 第三方 API 音源配置。 */
@Composable
internal fun NovelTtsSourceTab() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { NovelTtsSourceStore(context) }
    val loaded = remember { store.load() }
    var useApiSource by remember { mutableStateOf(loaded?.isConfigured == true) }
    var draft by remember { mutableStateOf(loaded ?: NovelTtsSourceConfig()) }
    var apiKeyInput by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RavenGroupedSection(
            title = "朗读来源",
            footer = "支持内置免费 Edge 神经语音或第三方 HTTPS 音源。第三方 Key 保存在本机加密存储，不随备份导出；合成失败时自动回退系统朗读。",
        ) {
            RavenGroupedSwitchRow(
                title = "使用在线神经语音音源",
                subtitle = if (useApiSource) "当前：${draft.kind.label}" else "当前：系统默认 TTS",
                checked = useApiSource,
                onCheckedChange = { enabled ->
                    useApiSource = enabled
                    if (!enabled) {
                        store.clear()
                        feedback = "已切换为系统默认朗读"
                    }
                },
            )
        }
        if (useApiSource) {
            NovelTtsSourceForm(draft, apiKeyInput) { next, nextKey ->
                draft = next
                apiKeyInput = nextKey
            }
            RavenTextButton(
                text = "保存音源配置",
                onClick = {
                    scope.launch {
                        feedback = runCatching {
                            val saved = store.save(draft, apiKeyInput.takeIf(String::isNotBlank))
                            draft = saved
                            apiKeyInput = ""
                            "已保存（${saved.kind.label} · 音色 ${saved.selectedVoiceId.ifBlank { "未选择" }}）"
                        }.getOrElse { it.message ?: "保存失败" }
                    }
                },
            )
        }
        feedback?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
        }
    }
}

@Composable
private fun NovelTtsSourceForm(
    draft: NovelTtsSourceConfig,
    apiKeyInput: String,
    onDraftChange: (NovelTtsSourceConfig, String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RavenGroupedSection(title = "来源类型") {
            NovelTtsSourceKind.entries.forEachIndexed { index, kind ->
                if (index > 0) RavenGroupedDivider()
                RavenGroupedSwitchRow(
                    title = kind.label,
                    checked = draft.kind == kind,
                    onCheckedChange = { enabled ->
                        if (enabled) {
                            val nextDraft = if (kind == NovelTtsSourceKind.EDGE_TTS) {
                                draft.copy(
                                    kind = kind,
                                    endpointUrl = "",
                                    sealedApiKey = "",
                                    voiceIds = NovelTtsSourceStore.DEFAULT_EDGE_VOICES,
                                    selectedVoiceId = draft.selectedVoiceId.takeIf { it in NovelTtsSourceStore.DEFAULT_EDGE_VOICES }
                                        ?: NovelTtsSourceStore.DEFAULT_EDGE_VOICE_ID,
                                )
                            } else {
                                draft.copy(kind = kind)
                            }
                            onDraftChange(nextDraft, "")
                        }
                    },
                )
            }
        }
        if (draft.kind == NovelTtsSourceKind.EDGE_TTS) {
            val edgeVoices = draft.voiceIds.map(String::trim).filter(String::isNotEmpty)
                .ifEmpty { NovelTtsSourceStore.DEFAULT_EDGE_VOICES }
            RavenGroupedSection(
                title = "内置 Edge 神经语音音色",
                footer = "无需填写地址或 API Key，连接微软 Read Aloud 神经语音服务；不可用时自动回退系统朗读。",
            ) {
                VoiceChipRow(edgeVoices, draft.selectedVoiceId.ifBlank { NovelTtsSourceStore.DEFAULT_EDGE_VOICE_ID }) { id ->
                    onDraftChange(draft.copy(voiceIds = edgeVoices, selectedVoiceId = id), "")
                }
            }
            return@Column
        }
        RavenGroupedSection(title = "连接配置") {
            RavenStyledTextField(
                value = draft.endpointUrl,
                onValueChange = { url -> onDraftChange(draft.copy(endpointUrl = url), apiKeyInput) },
                variant = RavenTextFieldVariant.Url,
                config = RavenTextFieldConfig(
                    label = when (draft.kind) {
                        NovelTtsSourceKind.OPENAI_COMPATIBLE -> "API 地址（https://…/v1/audio/speech）"
                        NovelTtsSourceKind.QWEN -> "Base 地址（…/compatible-mode/v1/audio/speech）"
                        NovelTtsSourceKind.FISH_AUDIO -> "合成地址（https://api.fish.audio/v1/tts）"
                        NovelTtsSourceKind.MINIMAX -> "合成地址（https://api.minimax.chat/v1/t2a_v2）"
                        NovelTtsSourceKind.EDGE_TTS -> ""
                    },
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            )
            RavenStyledTextField(
                value = apiKeyInput,
                onValueChange = { key -> onDraftChange(draft, key) },
                variant = RavenTextFieldVariant.Password,
                config = RavenTextFieldConfig(
                    label = if (draft.sealedApiKey.isBlank()) "API Key" else "API Key（留空保留已保存的 Key）",
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
        RavenGroupedSection(
            title = "音色列表",
            footer = "每行一个音色：OpenAI 兼容填 voice 名（如 alloy）；Fish 填 reference_id；MiniMax/Qwen 填音色 ID。",
        ) {
            RavenStyledTextField(
                value = draft.voiceIds.joinToString("\n"),
                onValueChange = { raw ->
                    val lines = raw.lines()
                    onDraftChange(
                        draft.copy(
                            voiceIds = lines,
                            selectedVoiceId = lines.map(String::trim).firstOrNull(String::isNotEmpty) ?: "",
                        ),
                        apiKeyInput,
                    )
                },
                variant = RavenTextFieldVariant.MultiLine,
                config = RavenTextFieldConfig(label = "音色 ID（每行一个）"),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            )
            val voices = draft.voiceIds.map(String::trim).filter(String::isNotEmpty)
            if (voices.isNotEmpty()) {
                VoiceChipRow(voices, draft.selectedVoiceId) { id ->
                    onDraftChange(draft.copy(selectedVoiceId = id), apiKeyInput)
                }
            }
        }
    }
}

@Composable
private fun VoiceChipRow(
    voiceIds: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
        voiceIds.forEach { id ->
            val isSelected = id == selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RavenShapes.ControlShape)
                    .clickable { onSelect(id) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = id,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isSelected) colors.crimson else colors.inkPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (isSelected) "已选" else "选择",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) colors.crimson else colors.inkSecondary,
                )
            }
        }
    }
}
