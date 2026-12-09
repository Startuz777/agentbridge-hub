package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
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
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.data.LlmStore
import com.ridmark.agentbridgehub.ui.components.BackRow
import com.ridmark.agentbridgehub.ui.components.InfoCard
import com.ridmark.agentbridgehub.ui.components.VSpace
import com.ridmark.agentbridgehub.ui.theme.HubColors

/**
 * «Авто-ответ агента» — the on/off switch, which provider answers, and the agent's character.
 *
 * Its own screen (Commit 34): the switch and the provider choice answer different questions, and
 * both used to be buried at the bottom of one long page.
 */
@Composable
fun AutoReplyScreen(onBack: () -> Unit, onOpenProviders: () -> Unit) {
    var enabled by remember { mutableStateOf(LlmStore.enabled()) }
    var systemPrompt by remember { mutableStateOf(LlmStore.systemPrompt()) }
    var notice by remember { mutableStateOf<String?>(null) }

    val active = LlmStore.activeProvider()
    val ready = LlmStore.config() != null

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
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
                    text = "Когда включено, приложение само отвечает в чате от имени агента: " +
                        "после вашего сообщения уходит запрос в выбранный провайдер, а ответ " +
                        "сохраняется как сообщение агента. В комнате отвечают только участники, " +
                        "у которых сейчас слово.",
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
                            text = "Отвечать автоматически",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = when {
                                !enabled -> "выключено — агенты отвечают только по вашему сообщению"
                                !ready -> "включено, но провайдер не настроен"
                                else -> "включено"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                enabled && !ready -> HubColors.Error
                                enabled -> HubColors.Success
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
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
                Text(
                    text = "Провайдер",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                if (active == null) {
                    Text(
                        text = "Провайдеров нет. Добавьте хотя бы один — иначе отвечать нечем.",
                        style = MaterialTheme.typography.bodySmall,
                        color = HubColors.Error
                    )
                } else {
                    Text(
                        text = active.title.ifBlank { active.preset.title },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = LlmStore.effectiveModel(active).ifBlank { "модель не задана" } +
                            " · " + if (active.isLocal) "локальная" else "облачная",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!ready) {
                        VSpace(4.dp)
                        Text(
                            text = "Не хватает: ${LlmStore.missingReason()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = HubColors.Error
                        )
                    }
                }
                VSpace(8.dp)
                OutlinedButton(onClick = onOpenProviders, modifier = Modifier.fillMaxWidth()) {
                    Text("Открыть провайдеры")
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
                VSpace(6.dp)
                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    label = { Text("Системный промпт") },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                VSpace(4.dp)
                Text(
                    text = "Это первая строка запроса к модели. В комнате к ней добавляется имя " +
                        "агента и название комнаты.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(8.dp)
                Button(
                    onClick = {
                        LlmStore.setSystemPrompt(systemPrompt)
                        systemPrompt = LlmStore.systemPrompt()
                        notice = "Промпт сохранён."
                    }
                ) { Text("Сохранить промпт") }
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
