package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import com.ridmark.agentbridgehub.bridges.SystemBridges
import com.ridmark.agentbridgehub.ui.components.BackRow
import com.ridmark.agentbridgehub.ui.components.InfoCard
import com.ridmark.agentbridgehub.ui.components.KeyValueRow
import com.ridmark.agentbridgehub.ui.components.VSpace
import com.ridmark.agentbridgehub.ui.theme.HubColors

/**
 * 「Настройки → Мосты с системой」 — what the phone actually has and what the hub may do with it.
 *
 * Every switch here is a permission the operator hands to the agents: with the master switch off
 * `POST /bridges/execute` refuses everything. The screen never promises more than the bridge can
 * do — Shizuku says outright that command execution is not wired in this build.
 */
@Composable
fun BridgesScreen(onBack: () -> Unit) {
    var status by remember { mutableStateOf(SystemBridges.status()) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeIsError by remember { mutableStateOf(false) }

    fun refresh() {
        status = SystemBridges.status()
    }

    fun report(outcome: SystemBridges.Outcome) {
        noticeIsError = outcome.code !in 200..299
        notice = outcome.message
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { BackRow(onBack) }
        item {
            Column {
                Text(
                    text = "Мосты с системой",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Termux, Tasker и Shizuku: что установлено на телефоне и что разрешено агентам.",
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
                            text = if (status.enabled) "Мосты включены" else "Мосты выключены",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (status.enabled) {
                                "Агенты могут вызывать разрешённые действия (POST /bridges/execute)."
                            } else {
                                "Выключено: любой вызов моста получает отказ (403)."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = status.enabled,
                        onCheckedChange = {
                            SystemBridges.setEnabled(it)
                            refresh()
                        }
                    )
                }
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Termux",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                KeyValueRow("Установлен", if (status.termuxInstalled) "да" else "нет")
                KeyValueRow(
                    "Разрешение RUN_COMMAND",
                    if (status.termuxPermission) "выдано" else "не выдано"
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Разрешён агентам",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = status.termuxAllowed,
                        onCheckedChange = {
                            SystemBridges.setBridgeAllowed(SystemBridges.KIND_TERMUX, it)
                            refresh()
                        }
                    )
                }
                VSpace(6.dp)
                Text(
                    text = "Белый список: " + status.allowlist.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(6.dp)
                OutlinedButton(
                    onClick = { report(SystemBridges.runTermux("uname", listOf("-a"), background = true)) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Проверить Termux (uname -a)") }
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Tasker",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                KeyValueRow("Установлен", if (status.taskerInstalled) "да" else "нет")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Разрешён агентам",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = status.taskerAllowed,
                        onCheckedChange = {
                            SystemBridges.setBridgeAllowed(SystemBridges.KIND_TASKER, it)
                            refresh()
                        }
                    )
                }
                VSpace(6.dp)
                Text(
                    text = "Агент передаёт имя задачи и два параметра (par1/par2). Tasker не " +
                        "возвращает подтверждение, поэтому ответ моста — «отправлено», а не «выполнено».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Shizuku",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                VSpace(4.dp)
                KeyValueRow("Установлен", if (status.shizukuInstalled) "да" else "нет")
                KeyValueRow(
                    "Служба запущена",
                    when {
                        status.shizukuRunning -> "да"
                        !status.shizukuInstalled -> "—"
                        else -> "нет (или проверка недоступна на этой прошивке)"
                    }
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Разрешён агентам",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = status.shizukuAllowed,
                        onCheckedChange = {
                            SystemBridges.setBridgeAllowed(SystemBridges.KIND_SHIZUKU, it)
                            refresh()
                        }
                    )
                }
                VSpace(6.dp)
                Text(
                    text = "Выполнение привилегированных команд через Shizuku не подключено: для " +
                        "этого нужна библиотека rikka.shizuku (API V23), которой в этой сборке нет. " +
                        "Определение состояния работает честно.",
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
