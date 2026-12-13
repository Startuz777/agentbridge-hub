package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.ui.components.HubOutlinedButton
import com.ridmark.agentbridgehub.core.HubServerStatus
import com.ridmark.agentbridgehub.data.LlmStore
import com.ridmark.agentbridgehub.data.TurnPrefs
import com.ridmark.agentbridgehub.ui.components.BackRow
import com.ridmark.agentbridgehub.ui.components.InfoCard
import com.ridmark.agentbridgehub.ui.components.VSpace
import com.ridmark.agentbridgehub.ui.theme.HubColors

/**
 * «Авто-ответ агента» — the one place that decides **who answers** an agent in this hub.
 *
 * There are three honest answers, and the user picks between them here:
 *  - [LlmStore.ResponderMode.BUILTIN] — a model from the provider list, called by this app;
 *  - [LlmStore.ResponderMode.APP] — an agent running in another app on this phone;
 *  - [LlmStore.ResponderMode.LAPTOP] — an agent running on a computer in the same Wi-Fi.
 *
 * The last two are not settings but a handover: the app stops answering and the external agent
 * does it, so the screen shows exactly what has to be sent to that agent's chat and which address
 * it should use. Only the built-in mode needs a provider and a system prompt.
 */
@Composable
fun AutoReplyScreen(
    status: HubServerStatus,
    onBack: () -> Unit,
    onOpenProviders: () -> Unit,
    onOpenGroups: () -> Unit,
    onOpenAgents: () -> Unit
) {
    var mode by remember { mutableStateOf(LlmStore.responderMode()) }
    var enabled by remember { mutableStateOf(LlmStore.enabled()) }
    var systemPrompt by remember { mutableStateOf(LlmStore.systemPrompt()) }
    var notice by remember { mutableStateOf<String?>(null) }

    val active = LlmStore.activeProvider()
    val ready = LlmStore.config() != null

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item { BackRow(onBack) }
        item {
            Column {
                Text(
                    text = "Авто-ответ агента",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Кто отвечает на сообщение агента: модель внутри приложения или агент, " +
                        "запущенный в другом приложении либо на ноутбуке. Отвечает всегда кто-то один.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Кто отвечает",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = mode == LlmStore.ResponderMode.BUILTIN,
                        onClick = {
                            mode = LlmStore.ResponderMode.BUILTIN
                            LlmStore.setResponderMode(mode)
                            notice = "Отвечает модель внутри приложения."
                        },
                        label = { Text("Встроенная модель") }
                    )
                    FilterChip(
                        selected = mode == LlmStore.ResponderMode.APP,
                        onClick = {
                            mode = LlmStore.ResponderMode.APP
                            LlmStore.setResponderMode(mode)
                            notice = "Приложение больше не отвечает само — отвечает агент из другого приложения."
                        },
                        label = { Text("Другое приложение") }
                    )
                    FilterChip(
                        selected = mode == LlmStore.ResponderMode.LAPTOP,
                        onClick = {
                            mode = LlmStore.ResponderMode.LAPTOP
                            LlmStore.setResponderMode(mode)
                            notice = "Приложение больше не отвечает само — отвечает агент на ноутбуке."
                        },
                        label = { Text("Ноутбук по Wi-Fi") }
                    )
                }
                VSpace(4.dp)
                Text(
                    text = when (mode) {
                        LlmStore.ResponderMode.BUILTIN ->
                            "Телефон сам обращается к провайдеру из списка провайдеров."
                        LlmStore.ResponderMode.APP ->
                            "Агент в другом приложении на этом телефоне сам забирает сообщения с хаба."
                        LlmStore.ResponderMode.LAPTOP ->
                            "Агент на компьютере в той же сети сам забирает сообщения с хаба."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Реплик агентов подряд",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                Text(
                    text = "Сколько реплик агентов подряд комната принимает, прежде чем слово " +
                        "переходит к человеку. Меньше — раньше вмешательство, больше — длиннее " +
                        "автономная цепочка. Действует сразу.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(6.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    var turnCap by remember { mutableStateOf(TurnPrefs.maxAgentReplies()) }
                    (TurnPrefs.MIN_REPLIES..TurnPrefs.MAX_REPLIES).forEach { value ->
                        FilterChip(
                            selected = turnCap == value,
                            onClick = {
                                TurnPrefs.setMaxAgentReplies(value)
                                turnCap = value
                                notice = "Лимит реплик подряд: $value"
                            },
                            label = { Text(value.toString()) }
                        )
                    }
                }
            }
        }

        if (mode == LlmStore.ResponderMode.BUILTIN) {
            item {
                InfoCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Отвечать автоматически",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (enabled) "включено" else "выключено",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = enabled,
                            onCheckedChange = {
                                enabled = it
                                LlmStore.setEnabled(it)
                                notice = if (it) "Авто-ответ включён." else "Авто-ответ выключен."
                            }
                        )
                    }
                }
            }

            item {
                InfoCard {
                    val group = LlmStore.activeGroup()
                    Text(
                        text = "Кто отвечает",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (group != null) {
                        Text(
                            text = "Группа «" + group.name.ifBlank { group.id } + "»",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = group.summary(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            text = active?.let { it.title.ifBlank { it.preset.title } } ?: "не выбран",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = active?.let { LlmStore.effectiveModel(it) + " · " + it.preset.title }
                                ?: "Добавьте провайдера, чтобы было чем отвечать.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!ready) {
                        Text(
                            text = "Не хватает: " + LlmStore.missingReason(),
                            style = MaterialTheme.typography.bodySmall,
                            color = HubColors.Error
                        )
                    }
                    VSpace(6.dp)
                    HubOutlinedButton(onClick = onOpenProviders, modifier = Modifier.fillMaxWidth()) {
                        Text("Открыть провайдеры")
                    }
                    VSpace(6.dp)
                    HubOutlinedButton(onClick = onOpenGroups, modifier = Modifier.fillMaxWidth()) {
                        Text(if (group == null) "Выбрать группу моделей" else "Другая группа моделей")
                    }
                }
            }

            item {
                InfoCard {
                    Text(
                        text = "Характер агента",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    OutlinedTextField(
                        value = systemPrompt,
                        onValueChange = { systemPrompt = it },
                        label = { Text("Системный промпт") },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "Это первая строка запроса к модели. В комнате к ней добавляется имя " +
                            "агента и название комнаты, чтобы модель понимала, кто она и где.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    VSpace(6.dp)
                    Button(
                        onClick = {
                            LlmStore.setSystemPrompt(systemPrompt)
                            systemPrompt = LlmStore.systemPrompt()
                            notice = "Системный промпт сохранён."
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Сохранить промпт") }
                }
            }
        } else {
            item {
                InfoCard {
                    Text(
                        text = "Приложение само не отвечает",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "В этом режиме авто-ответ внутри приложения выключен: отвечает " +
                            "внешний агент. Иначе на одно сообщение пришло бы два разных ответа.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item {
                InfoCard {
                    Text(
                        text = "Как подключить агента",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    VSpace(4.dp)
                    Text(
                        text = "1. Откройте вкладку «Агенты» и карточку нужного агента.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "2. Нажмите «Скопировать пакет подключения» — в нём ключ доступа и " +
                            "инструкция для агента.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (mode == LlmStore.ResponderMode.APP) {
                            "3. Отправьте пакет в чат того приложения на этом телефоне — агент " +
                                "подключится к хабу и начнёт отвечать."
                        } else {
                            "3. Отправьте пакет агенту на компьютере — он подключится к хабу по " +
                                "адресу ниже и начнёт отвечать."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    VSpace(6.dp)
                    val address = if (mode == LlmStore.ResponderMode.APP) {
                        status.localUrl
                    } else {
                        if (status.lanAvailable) status.lanUrl else null
                    }
                    Text(
                        text = "Адрес для подключения:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = address ?: "LAN недоступен (нет Wi-Fi)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        color = if (address != null) MaterialTheme.colorScheme.onSurface else HubColors.Warning
                    )
                    if (mode == LlmStore.ResponderMode.LAPTOP && !status.lanAvailable) {
                        Text(
                            text = "Подключите телефон и компьютер к одной сети Wi-Fi — тогда появится " +
                                "адрес, по которому компьютер увидит хаб.",
                            style = MaterialTheme.typography.bodySmall,
                            color = HubColors.Warning
                        )
                    }
                    VSpace(6.dp)
                    HubOutlinedButton(onClick = onOpenAgents, modifier = Modifier.fillMaxWidth()) {
                        Text("Открыть «Агенты»")
                    }
                }
            }
        }

        notice?.let { line ->
            item {
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
