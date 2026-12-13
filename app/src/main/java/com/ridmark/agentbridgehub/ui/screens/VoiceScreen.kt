package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.ui.components.HubOutlinedButton
import com.ridmark.agentbridgehub.data.VoicePrefs
import com.ridmark.agentbridgehub.ui.components.BackRow
import com.ridmark.agentbridgehub.ui.components.InfoCard
import com.ridmark.agentbridgehub.ui.components.KeyValueRow
import com.ridmark.agentbridgehub.ui.components.VSpace
import com.ridmark.agentbridgehub.ui.theme.HubColors
import com.ridmark.agentbridgehub.voice.VoiceEngine

/**
 * 「Настройки → Голос и распознавание」 — the two switches behind §10 that used to be fixed.
 *
 * - Auto-OCR: whether an uploaded image is recognised right away or lazily on first read.
 *   Turning it off does not disable OCR, it only moves when it happens — the screen says so.
 * - TTS mode: no «🔊» button, button only, or every agent reply spoken aloud.
 * - «Проверить синтез» really calls the engine and reports what it said, never a fake success.
 */
@Composable
fun VoiceScreen(onBack: () -> Unit) {
    var ocrAuto by remember { mutableStateOf(VoicePrefs.ocrAuto()) }
    var ttsMode by remember { mutableStateOf(VoicePrefs.ttsMode()) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeIsError by remember { mutableStateOf(false) }

    fun report(ok: Boolean, line: String) {
        noticeIsError = !ok
        notice = line
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item { BackRow(onBack) }
        item {
            Column {
                Text(
                    text = "Голос и распознавание",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Распознавание текста на картинках и озвучка ответов агентов.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            InfoCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Распознавать текст сразу",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (ocrAuto) {
                                "Загруженная картинка распознаётся сразу: агент получает текст " +
                                    "без второго запроса."
                            } else {
                                "Распознавание отложено до первого чтения текста агентом. " +
                                    "Сам OCR не выключен — меняется только момент запуска."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = ocrAuto,
                        onCheckedChange = {
                            ocrAuto = it
                            VoicePrefs.setOcrAuto(it)
                        }
                    )
                }
                VSpace(6.dp)
                Text(
                    text = "Распознавание работает на телефоне (ML Kit), без сети и ключей.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Озвучка ответов (TTS)",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(2.dp)
                Text(
                    text = "Сейчас: " + VoicePrefs.ttsModeHint(ttsMode),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(6.dp)
                ttsOptionRow(
                    selected = ttsMode == VoicePrefs.TTS_OFF,
                    title = "Выключена",
                    hint = "кнопки «🔊» у сообщений нет",
                    onClick = {
                        ttsMode = VoicePrefs.TTS_OFF
                        VoicePrefs.setTtsMode(VoicePrefs.TTS_OFF)
                    }
                )
                ttsOptionRow(
                    selected = ttsMode == VoicePrefs.TTS_BUTTON,
                    title = "По кнопке «🔊»",
                    hint = "озвучивается только сообщение, которое вы нажали",
                    onClick = {
                        ttsMode = VoicePrefs.TTS_BUTTON
                        VoicePrefs.setTtsMode(VoicePrefs.TTS_BUTTON)
                    }
                )
                ttsOptionRow(
                    selected = ttsMode == VoicePrefs.TTS_AUTO,
                    title = "Автоматически",
                    hint = "каждый новый ответ агента читается вслух",
                    onClick = {
                        ttsMode = VoicePrefs.TTS_AUTO
                        VoicePrefs.setTtsMode(VoicePrefs.TTS_AUTO)
                    }
                )
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Проверка синтеза",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                KeyValueRow("Движок готов", if (VoiceEngine.isReady()) "да" else "ещё нет / недоступен")
                VSpace(6.dp)
                HubOutlinedButton(
                    onClick = {
                        val spoken = VoiceEngine.speak("Проверка синтеза речи. Хаб на связи.")
                        report(
                            spoken,
                            if (spoken) {
                                "Фраза отправлена в синтезатор — проверьте звук."
                            } else {
                                "Синтез речи недоступен: в системе нет готового TTS-движка."
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Проверить синтез") }
                VSpace(4.dp)
                HubOutlinedButton(
                    onClick = {
                        VoiceEngine.stop()
                        report(true, "Озвучка остановлена.")
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Остановить озвучку") }
                VSpace(4.dp)
                Text(
                    text = "Используется системный синтезатор телефона (Android TTS), сначала " +
                        "русский голос, иначе системный. Если русского голоса нет, это видно в " +
                        "журнале хаба.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        notice?.let { line ->
            item {
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (noticeIsError) HubColors.Error else HubColors.Success
                )
            }
        }
    }
}

/** One radio-style line of the TTS mode picker. */
@Composable
private fun ttsOptionRow(
    selected: Boolean,
    title: String,
    hint: String,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
    ) {
        Text(
            text = (if (selected) "● " else "○ ") + title,
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 18.dp)
        )
    }
}
