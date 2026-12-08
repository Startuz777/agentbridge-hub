package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.core.HubServerStatus
import com.ridmark.agentbridgehub.core.OrchestratorBridge
import com.ridmark.agentbridgehub.data.AgentKey
import com.ridmark.agentbridgehub.data.Message
import com.ridmark.agentbridgehub.data.Task
import com.ridmark.agentbridgehub.ui.components.CounterTile
import com.ridmark.agentbridgehub.ui.components.EmptyRow
import com.ridmark.agentbridgehub.ui.components.InfoCard
import com.ridmark.agentbridgehub.ui.components.KeyValueRow
import com.ridmark.agentbridgehub.ui.components.SectionTitle
import com.ridmark.agentbridgehub.ui.components.StatusChip
import com.ridmark.agentbridgehub.ui.components.StatusDot
import com.ridmark.agentbridgehub.ui.components.VSpace
import com.ridmark.agentbridgehub.ui.components.formatTimestamp
import com.ridmark.agentbridgehub.ui.theme.HubColors

/**
 * 「Хаб / Обзор」 — the dashboard.
 *
 * Live server status with start/stop control, the three hub counters, then compact previews
 * of the most recently active agents and the newest messages. Everything comes from Room
 * flows, so an agent talking to `/agent/{key}/messages` updates this screen immediately.
 */
@Composable
fun HubOverviewScreen(
    status: HubServerStatus,
    agents: List<AgentKey>,
    tasks: List<Task>,
    messages: List<Message>,
    agentCount: Int,
    taskCount: Int,
    messageCount: Int,
    /** Running total of agents the heartbeat decay has flipped offline (liveness indicator). */
    autoOfflineCount: Int = 0,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenAgents: () -> Unit,
    onOpenChat: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ServerCard(
                status = status,
                autoOfflineCount = autoOfflineCount,
                onStart = onStart,
                onStop = onStop
            )
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CounterTile(
                    modifier = Modifier.weight(1f),
                    value = agentCount,
                    caption = "агентов",
                    accent = HubColors.Accent
                )
                CounterTile(
                    modifier = Modifier.weight(1f),
                    value = taskCount,
                    caption = "задач",
                    accent = HubColors.Warning
                )
                CounterTile(
                    modifier = Modifier.weight(1f),
                    value = messageCount,
                    caption = "сообщений",
                    accent = MaterialTheme.colorScheme.primary
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onOpenAgents) { Text("Агенты и задачи") }
                TextButton(onClick = onOpenChat) { Text("Открыть чат") }
            }
        }

        item { SectionTitle("Последние агенты", agents.size) }
        if (agents.isEmpty()) {
            item { EmptyRow("Нет подключённых агентов. Выдайте агенту URL из настроек.") }
        } else {
            items(agents.take(5), key = { "agent-${it.id}" }) { agent -> AgentPreviewRow(agent) }
        }

        item { SectionTitle("Последние сообщения", messages.size) }
        if (messages.isEmpty()) {
            item { EmptyRow("Сообщений в базе нет. Отправьте первое из чата.") }
        } else {
            items(messages.take(5), key = { "msg-${it.id}" }) { message -> MessagePreviewRow(message) }
        }

        item { SectionTitle("Последние задачи", tasks.size) }
        if (tasks.isEmpty()) {
            item { EmptyRow("Задач в базе нет — они появятся при первом сообщении агента.") }
        } else {
            items(tasks.take(5), key = { "task-${it.id}" }) { task -> TaskPreviewRow(task) }
        }
    }
}

@Composable
private fun ServerCard(
    status: HubServerStatus,
    autoOfflineCount: Int,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(if (status.running) HubColors.Success else HubColors.Error, 10.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (status.running) "Сервер запущен" else "Сервер остановлен",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "порт ${status.port}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }

        VSpace(10.dp)
        if (status.lanAvailable) {
            KeyValueRow("LAN", status.lanUrl)
        } else {
            KeyValueRow("LAN", "LAN недоступен (нет Wi-Fi)")
            VSpace(2.dp)
            Text(
                text = "С другого устройства подключиться нельзя, доступен только этот " +
                    "телефон. На мобильном интернете подключение с ноутбука невозможно — " +
                    "нужен Wi-Fi в одной сети.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        KeyValueRow("Локально", status.localUrl)
        if (status.running) {
            VSpace(2.dp)
            Text(
                text = "Авто-ОФФЛАЙН: отключено $autoOfflineCount",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (status.lastError != null) {
            VSpace(6.dp)
            Text(
                text = "Ошибка: ${status.lastError}",
                style = MaterialTheme.typography.bodySmall,
                color = HubColors.Error
            )
        }

        VSpace(12.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onStart,
                enabled = !status.running,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("Запустить")
            }
            OutlinedButton(onClick = onStop, enabled = status.running) {
                Text("Остановить")
            }
        }
    }
}

@Composable
private fun AgentPreviewRow(agent: AgentKey) {
    val blocked = agent.status == OrchestratorBridge.STATUS_BLOCKED
    val color = when {
        blocked -> HubColors.Error
        agent.isOnline -> HubColors.Success
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(color, 8.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = agent.displayName.ifBlank { agent.agentId },
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            StatusChip(
                text = when {
                    blocked -> "ЗАБЛОКИРОВАН"
                    agent.isOnline -> "ОНЛАЙН"
                    else -> "ОФФЛАЙН"
                },
                color = color
            )
        }
        Text(
            text = "активность ${formatTimestamp(agent.lastSeenAt)} · ключ ${agent.hubKeyMasked.ifBlank { "—" }}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MessagePreviewRow(message: Message) {
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = message.sender,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = formatTimestamp(message.timestamp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        VSpace(4.dp)
        Text(
            text = message.content,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TaskPreviewRow(task: Task) {
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = task.taskId,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            StatusChip(task.status, MaterialTheme.colorScheme.primary)
        }
        Text(
            text = "seq ${task.seqNum} · обновлено ${formatTimestamp(task.updatedAt)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
