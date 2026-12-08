package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.core.HubServerStatus
import com.ridmark.agentbridgehub.core.OrchestratorBridge
import com.ridmark.agentbridgehub.data.AgentKey
import com.ridmark.agentbridgehub.data.Task
import com.ridmark.agentbridgehub.ui.components.EmptyRow
import com.ridmark.agentbridgehub.ui.components.InfoCard
import com.ridmark.agentbridgehub.ui.components.KeyValueRow
import com.ridmark.agentbridgehub.ui.components.SectionTitle
import com.ridmark.agentbridgehub.ui.components.StatusChip
import com.ridmark.agentbridgehub.ui.components.StatusDot
import com.ridmark.agentbridgehub.ui.components.VSpace
import com.ridmark.agentbridgehub.ui.components.formatTimestamp
import com.ridmark.agentbridgehub.ui.theme.HubColors
import kotlinx.coroutines.launch

/**
 * «Агенты и задачи» — the registry screen.
 *
 * Each agent card shows the live Room record (status / online flag / masked key / activity)
 * and expands into the full detail: identity, registration and heartbeat times, the last IP,
 * the exact endpoint URLs for that agent, plus block/unblock and a shortcut into the chat.
 *
 * The agent list flows straight from Room, so an agent registering via `/agent/{key}/card`
 * appears here without a refresh.
 */
@Composable
fun AgentsScreen(
    agents: List<AgentKey>,
    tasks: List<Task>,
    status: HubServerStatus,
    bridge: OrchestratorBridge,
    onOpenChat: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var expandedAgent by rememberSaveable { mutableStateOf<String?>(null) }
    var actionError by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { SectionTitle("Агенты", agents.size) }
        if (agents.isEmpty()) {
            item {
                EmptyRow(
                    "Нет зарегистрированных агентов. Агент появляется здесь после первого " +
                        "запроса к /agent/<key>/card или /agent/<key>/register."
                )
            }
        } else {
            items(agents, key = { it.id }) { agent ->
                AgentCard(
                    agent = agent,
                    status = status,
                    expanded = expandedAgent == agent.agentId,
                    onToggleExpand = {
                        expandedAgent = if (expandedAgent == agent.agentId) null else agent.agentId
                    },
                    onToggleBlock = {
                        val blocked = agent.status == OrchestratorBridge.STATUS_BLOCKED
                        scope.launch {
                            val ok = bridge.setBlocked(agent.agentId, !blocked)
                            actionError = if (ok) null else "Не удалось изменить статус агента ${agent.agentId}"
                        }
                    },
                    onOpenChat = { onOpenChat(agent.agentId) }
                )
            }
        }

        actionError?.let { message ->
            item {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = HubColors.Error
                )
            }
        }

        item { SectionTitle("Задачи", tasks.size) }
        if (tasks.isEmpty()) {
            item {
                EmptyRow(
                    "Задач в базе нет. Строка задачи создаётся автоматически при первом " +
                        "сообщении агента."
                )
            }
        } else {
            items(tasks, key = { it.id }) { task -> TaskCard(task) }
        }
    }
}

@Composable
private fun AgentCard(
    agent: AgentKey,
    status: HubServerStatus,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onToggleBlock: () -> Unit,
    onOpenChat: () -> Unit
) {
    val blocked = agent.status == OrchestratorBridge.STATUS_BLOCKED
    val statusColor = when {
        blocked -> HubColors.Error
        agent.isOnline -> HubColors.Success
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusText = when {
        blocked -> "ЗАБЛОКИРОВАН"
        agent.isOnline -> "ОНЛАЙН"
        else -> "ОФФЛАЙН"
    }
    val base = status.lanUrl
    val agentBase = "$base/agent/${agent.agentId}"

    InfoCard(modifier = Modifier.clickable(onClick = onToggleExpand)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(statusColor, 9.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = agent.displayName.ifBlank { agent.agentId },
                style = MaterialTheme.typography.bodyLarge,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            StatusChip(statusText, statusColor)
        }
        VSpace(4.dp)
        Text(
            text = "id ${agent.agentId} · ключ ${agent.hubKeyMasked.ifBlank { "—" }}",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "активность ${formatTimestamp(agent.lastSeenAt)} · ${if (expanded) "свернуть" else "подробнее"}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (expanded) {
            VSpace(8.dp)
            KeyValueRow("Статус", agent.status)
            KeyValueRow("Проект", agent.projectId)
            KeyValueRow("Задача", agent.taskId)
            KeyValueRow("Зарегистр.", formatTimestamp(agent.registeredAt))
            KeyValueRow("Последний IP", agent.lastIp.ifBlank { "—" })
            VSpace(6.dp)
            Text(
                text = "Эндпоинты агента",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            KeyValueRow("Poll", "$agentBase/poll?hubKey=…")
            KeyValueRow("SSE", "$agentBase/sse?hubKey=…")
            KeyValueRow("POST", "$agentBase/messages?hubKey=…")
            KeyValueRow("Register", "$agentBase/register?hubKey=…")
            VSpace(8.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpenChat) { Text("Открыть чат") }
                OutlinedButton(onClick = onToggleBlock) {
                    Text(if (blocked) "Разблокировать" else "Заблокировать")
                }
            }
        }
    }
}

@Composable
private fun TaskCard(task: Task) {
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
        VSpace(4.dp)
        Text(
            text = "seq ${task.seqNum} · проект ${task.projectId} · обновлено ${formatTimestamp(task.updatedAt)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
