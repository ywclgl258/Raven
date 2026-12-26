package com.raven.app.feature.reader.novel

import android.speech.tts.TextToSpeech
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.theme.LocalRavenColors
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private data class TtsEngineVoice(val name: String, val display: String)

/**
 * 系统默认音色 + 当前 TTS 引擎可用音色列表，选中后持久化到 NovelTypographySettings.ttsVoiceName。
 * 空字符串表示跟随系统默认（不调用 setVoice）。
 */
@Composable
internal fun NovelTtsVoiceSection(
    selectedVoiceName: String,
    onVoiceSelected: (String) -> Unit,
) {
    val context = LocalContext.current
    val colors = LocalRavenColors.current
    var voices by remember { mutableStateOf<List<TtsEngineVoice>>(emptyList()) }
    var engineOk by remember { mutableStateOf<Boolean?>(null) }

    DisposableEffect(context) {
        val disposed = AtomicBoolean(false)
        var tts: TextToSpeech? = null
        tts = TextToSpeech(context) { status ->
            val engine = tts
            if (disposed.get() || status != TextToSpeech.SUCCESS) {
                if (!disposed.get()) engineOk = false
                runCatching { engine?.shutdown() }
                return@TextToSpeech
            }
            val list = engine?.voices.orEmpty()
                .filter { it.locale.language == Locale.SIMPLIFIED_CHINESE.language || Locale.getDefault().language == it.locale.language }
                .sortedBy { it.name }
                .distinctBy { it.name }
                .map { TtsEngineVoice(it.name, "${it.locale.displayName} · ${it.name}") }
            if (!disposed.get()) {
                voices = list
                engineOk = true
            }
            runCatching { engine?.shutdown() }
        }
        onDispose {
            disposed.set(true)
            runCatching { tts.stop(); tts.shutdown() }
        }
    }

    RavenGroupedSection(title = "听书音色") {
        VoiceOptionRow(
            title = "系统默认",
            subtitle = "跟随手机 TTS 设置中的音色",
            selected = selectedVoiceName.isBlank(),
            onClick = { onVoiceSelected("") },
        )
        when (engineOk) {
            null -> Text(
                text = "正在读取可用音色…",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
            false -> Text(
                text = "无法读取音色列表，请检查系统 TTS 引擎",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
            else -> voices.forEach { voice ->
                VoiceOptionRow(
                    title = voice.name,
                    subtitle = voice.display,
                    selected = voice.name == selectedVoiceName,
                    onClick = { onVoiceSelected(voice.name) },
                )
            }
        }
    }
}

@Composable
private fun VoiceOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (selected) colors.crimson else colors.inkPrimary,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkSecondary,
            )
        }
        Text(
            text = if (selected) "✓" else "",
            style = MaterialTheme.typography.titleMedium,
            color = colors.crimson,
        )
    }
}
