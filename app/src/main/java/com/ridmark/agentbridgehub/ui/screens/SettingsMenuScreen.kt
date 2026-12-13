package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.ui.components.HubTextButton
import com.ridmark.agentbridgehub.BuildConfig
import com.ridmark.agentbridgehub.core.HubServerStatus
import com.ridmark.agentbridgehub.data.LlmStore
import com.ridmark.agentbridgehub.bridges.SystemBridges
import com.ridmark.agentbridgehub.data.NetworkPrefs
import com.ridmark.agentbridgehub.data.ThemePrefs
import com.ridmark.agentbridgehub.data.VoicePrefs
import com.ridmark.agentbridgehub.ui.components.MenuRow

/**
 * «Настройки» — a short menu, not a page.
 *
 * Each row is a different question the user can have: which models are available, who answers the
 * agents, what is stored on the device, and what this build is. The server state and the addresses
 * live on the «Хаб» screen, the per-agent key and instructions live in the agent card —
 * duplicating either here is what made the old single settings page unreadable.
 */
@Composable
fun SettingsMenuScreen(
    status: HubServerStatus,
    onOpenProviders: () -> Unit,
    onOpenGroups: () -> Unit,
    onOpenAutoReply: () -> Unit,
    onOpenBridges: () -> Unit,
    onOpenVoice: () -> Unit,
    onOpenStorage: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenWorkspace: () -> Unit,
    onOpenKanban: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenSkills: () -> Unit,
    onOpenSchedules: () -> Unit,
    onOpenAbout: () -> Unit
) {
    val providers = LlmStore.providers()
    val active = LlmStore.activeProvider()
    val themeMode by ThemePrefs.mode.collectAsState()
    var themeDialog by remember { mutableStateOf(false) }
    var networkDialog by remember { mutableStateOf(false) }
    if (networkDialog) {
        var lan by remember { mutableStateOf(NetworkPrefs.lanEnabled()) }
        AlertDialog(
            onDismissRequest = { networkDialog = false },
            title = { Text("Доступ к хабу по сети") },
            text = {
                Column {
                    Text(
                        text = if (lan) {
                            "Доступен из локальной сети: агенты на ноутбуке и других телефонах " +
                                "подключаются по Wi-Fi-адресу телефона. Порт открыт для всей сети " +
                                "и защищён ключами агентов."
                        } else {
                            "Только этот телефон: сервер слушает 127.0.0.1 и недоступен по Wi-Fi. " +
                                "Подойдёт, если все агенты запущены на самом телефоне."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Изменение применится после перезапуска приложения (хаб " +
                            "перезапускается вместе с ним).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    Text(
                        text = if (lan) "● Доступ из локальной сети" else "○ Доступ из локальной сети",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                lan = true
                                NetworkPrefs.setLanEnabled(true)
                                networkDialog = false
                            }
                            .padding(vertical = 12.dp)
                    )
                    Text(
                        text = if (!lan) "● Только этот телефон" else "○ Только этот телефон",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                NetworkPrefs.setLanEnabled(false)
                                networkDialog = false
                            }
                            .padding(vertical = 12.dp)
                    )
                }
            },
            confirmButton = {
                HubTextButton(onClick = { networkDialog = false }) { Text("Закрыть") }
            }
        )
    }
    if (themeDialog) {
        AlertDialog(
            onDismissRequest = { themeDialog = false },
            title = { Text("Тема оформления") },
            text = {
                Column {
                    ThemePrefs.Mode.values().forEach { mode ->
                        Text(
                            text = (if (mode == themeMode) "● " else "○ ") + themeModeTitle(mode),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.fillMaxWidth()
                                .clickable { ThemePrefs.set(mode); themeDialog = false }
                                .padding(vertical = 12.dp)
                        )
                    }
                }
            },
            confirmButton = {
                HubTextButton(onClick = { themeDialog = false }) { Text("Закрыть") }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Column {
                Text(
                    text = "Настройки",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Состояние сервера и адреса — на экране «Хаб», ключ и инструкция агента — " +
                        "в его карточке на экране «Агенты».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            MenuRow(
                title = "Провайдеры моделей",
                subtitle = if (providers.isEmpty()) {
                    "не добавлено ни одного — добавьте облачный сервис или свой адрес"
                } else {
                    val name = active?.let { it.title.ifBlank { it.preset.title } } ?: "не выбран"
                    providers.size.toString() + " шт. · активен: " + name
                },
                trailing = "›",
                onClick = onOpenProviders
            )
        }

        item {
            MenuRow(
                title = "Группы моделей",
                subtitle = groupSubtitle(),
                trailing = "›",
                onClick = onOpenGroups
            )
        }

        item {
            MenuRow(
                title = "Авто-ответ агента",
                subtitle = autoReplySubtitle(),
                trailing = "›",
                onClick = onOpenAutoReply
            )
        }

        item {
            MenuRow(
                title = "Доступ к хабу по сети",
                subtitle = networkSubtitle(),
                trailing = "›",
                onClick = { networkDialog = true }
            )
        }

        item {
            MenuRow(
                title = "Мосты с системой",
                subtitle = bridgesSubtitle(),
                trailing = "›",
                onClick = onOpenBridges
            )
        }

        item {
            MenuRow(
                title = "Голос и распознавание",
                subtitle = voiceSubtitle(),
                trailing = "›",
                onClick = onOpenVoice
            )
        }

        item {
            MenuRow(
                title = "Логи хаба",
                subtitle = "что происходило с сервером, агентами и ответами",
                trailing = "›",
                onClick = onOpenLogs
            )
        }

        item {
            MenuRow(
                title = "Рабочее пространство",
                subtitle = "файлы, которые агент видит через fs.* — тот же корень и та же защита путей",
                trailing = "›",
                onClick = onOpenWorkspace
            )
        }

        item {
            MenuRow(
                title = "Доска задач",
                subtitle = "канбан по статусам: ожидают, в работе, готово, ошибки",
                trailing = "›",
                onClick = onOpenKanban
            )
        }

        item {
            MenuRow(
                title = "Терминал",
                subtitle = "команда через Shizuku или Termux: вывод, stderr и код возврата",
                trailing = "›",
                onClick = onOpenTerminal
            )
            MenuRow(
                title = "Навыки",
                subtitle = "что агент знает помимо инструментов: папки в filesDir/skills",
                trailing = "›",
                onClick = onOpenSkills
            )
            MenuRow(
                title = "Расписания",
                subtitle = "что агент делает по времени: тик службы, задача на доске, запрос агенту",
                trailing = "›",
                onClick = onOpenSchedules
            )
        }

        item {
            MenuRow(
                title = "Журнал инструментов",
                subtitle = "кто и что вызывал: результат, ошибка, длительность — пишет один хелпер",
                trailing = "›",
                onClick = onOpenTools
            )
        }

        item {
            MenuRow(
                title = "Тема оформления",
                subtitle = themeModeTitle(themeMode) + themeModeHint(themeMode),
                trailing = "›",
                onClick = { themeDialog = true }
            )
        }

        item {
            MenuRow(
                title = "Резервная копия",
                subtitle = "снимок хаба: база, настройки, файлы и навыки — и восстановление из него",
                trailing = "›",
                onClick = onOpenBackup
            )
        }

        item {
            MenuRow(
                title = "Хранилище и очистка",
                subtitle = "переписка, задачи, журнал и полный сброс",
                trailing = "›",
                onClick = onOpenStorage
            )
        }

        item {
            MenuRow(
                title = "О приложении",
                subtitle = "v" + BuildConfig.VERSION_NAME + " (build " + BuildConfig.VERSION_CODE + ")" +
                    " · сервер " + if (status.running) "запущен" else "остановлен",
                trailing = "›",
                onClick = onOpenAbout
            )
        }
    }
}

/** One line telling the user who will answer, without opening the section. */
private fun autoReplySubtitle(): String {
    val provider = LlmStore.activeProvider()
    return when (LlmStore.responderMode()) {
        LlmStore.ResponderMode.APP -> "отвечает агент из другого приложения на телефоне"
        LlmStore.ResponderMode.LAPTOP -> "отвечает агент на ноутбуке по Wi-Fi"
        LlmStore.ResponderMode.BUILTIN -> {
            val model = provider?.let { LlmStore.effectiveModel(it) } ?: "провайдер не выбран"
            (if (LlmStore.enabled()) "включён · " else "выключен · ") + model
        }
    }
}

/** One line about the bind mode: who can reach the hub. */
private fun networkSubtitle(): String =
    if (NetworkPrefs.lanEnabled()) {
        "доступен из локальной сети (0.0.0.0) · сейчас: " + (HubServerRuntimeLan() ?: "LAN-адрес не найден")
    } else {
        "только этот телефон (127.0.0.1) · применится после перезапуска"
    }

/** Current LAN address the hub advertises, if any. */
private fun HubServerRuntimeLan(): String? =
    com.ridmark.agentbridgehub.core.HubServerRuntime.status.value.lanIp

/** One line about the system bridges: whether they are on and what is installed. */
private fun bridgesSubtitle(): String {
    if (!SystemBridges.enabled()) return "выключены — агенты не могут вызывать Termux, Tasker, Shizuku"
    val status = SystemBridges.status()
    val present = buildList {
        if (status.termuxInstalled) add("Termux")
        if (status.taskerInstalled) add("Tasker")
        if (status.shizukuInstalled) add("Shizuku")
    }
    return if (present.isEmpty()) {
        "включены, но на телефоне нет ни Termux, ни Tasker, ни Shizuku"
    } else {
        "включены · на телефоне: " + present.joinToString(", ")
    }
}

/** One line about voice and OCR: what TTS mode is set and whether uploads are recognised at once. */
private fun voiceSubtitle(): String {
    val tts = when (VoicePrefs.ttsMode()) {
        VoicePrefs.TTS_OFF -> "озвучка выключена"
        VoicePrefs.TTS_AUTO -> "озвучка автоматически"
        else -> "озвучка по кнопке"
    }
    val ocr = if (VoicePrefs.ocrAuto()) "распознавание сразу" else "распознавание при первом чтении"
    return tts + " · " + ocr
}

/** One line about groups: how many exist and which one answers right now. */
private fun groupSubtitle(): String {
    val groups = LlmStore.groups()
    val active = LlmStore.activeGroup()
    return when {
        groups.isEmpty() -> "нет групп — отвечает один активный провайдер"
        active != null -> groups.size.toString() + " шт. · отвечает: " + active.name.ifBlank { active.id }
        else -> groups.size.toString() + " шт. · ни одна не выбрана"
    }
}

/** Human name of a theme mode, used both by the row subtitle and the picker dialog. */
private fun themeModeTitle(mode: ThemePrefs.Mode): String = ThemePrefs.title(mode)

/** A short, true explanation under the row — no invented promises. */
private fun themeModeHint(mode: ThemePrefs.Mode): String = when (mode) {
    ThemePrefs.Mode.SYSTEM -> " — меняется вместе с телефоном"
    ThemePrefs.Mode.DARK -> ""
    ThemePrefs.Mode.LIGHT -> ""
}
