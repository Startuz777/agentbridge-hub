package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.core.AutoResponder
import com.ridmark.agentbridgehub.core.OrchestratorBridge
import com.ridmark.agentbridgehub.data.AgentKey
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.data.LlmStore
import com.ridmark.agentbridgehub.data.Message
import com.ridmark.agentbridgehub.ui.components.EmptyRow
import com.ridmark.agentbridgehub.ui.components.formatShortTimestamp
import com.ridmark.agentbridgehub.ui.theme.HubColors
import kotlinx.coroutines.launch

/**
 * 「Чат / Сообщения」 — the conversation screen.
 *
 * Left-to-right behaviour:
 *   - a filter chip row picks one agent (or "Все агенты" = read-only overview of every message);
 *   - the message list is a Room `Flow`, so both directions appear live: an agent message
 *     written by `POST /agent/{key}/messages` and a hub message written here;
 *   - the composer stores the text through [OrchestratorBridge.sendFromHub], which persists it
 *     in Room *and* pushes an event into the agent delivery queue consumed by `/poll` and `/sse`.
 *
 * Sending requires a selected agent: a hub → agent message has no meaning without a recipient.
 */
@Composable
fun ChatScreen(
    agents: List<AgentKey>,
    selectedAgent: String?,
    onSelectAgent: (String?) -> Unit,
    database: AppDatabase,
    bridge: OrchestratorBridge
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var input by rememberSaveable { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var statusLine by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val responderState by AutoResponder.state.collectAsState()

    // A failure belongs to the agent it happened for: drop it when the user switches agent.
    LaunchedEffect(selectedAgent) { AutoResponder.reset() }

    val messages by remember(selectedAgent) {
        if (selectedAgent.isNullOrBlank()) {
            database.messageDao().getAllMessagesFlow()
        } else {
            database.messageDao().getByTaskIdFlow(OrchestratorBridge.taskIdFor(selectedAgent))
        }
    }.collectAsState(initial = emptyList())

    // Keep the newest message visible as the conversation grows.
    LaunchedEffect(messages.size, selectedAgent) {
        if (messages.isNotEmpty()) {
            runCatching { listState.animateScrollToItem(messages.lastIndex) }
        }
    }

    fun send() {
        val agent = selectedAgent?.takeIf { it.isNotBlank() } ?: return
        val text = input.trim()
        if (text.isEmpty() || sending) return
        sending = true
        scope.launch {
            val result = runCatching { bridge.sendFromHub(agent, text) }
            sending = false
            val hubResult = result.getOrNull()
            when {
                hubResult == null -> {
                    statusIsError = true
                    statusLine = "Не удалось отправить: ${result.exceptionOrNull()?.message ?: "неизвестная ошибка"}"
                }
                hubResult.isSuccess -> {
                    input = ""
                    statusIsError = false
                    if (LlmStore.enabled()) {
                        // Mode A: the app answers as the agent (see core/AutoResponder).
                        statusLine = "Отправлено агенту «$agent» — агент отвечает…"
                        AutoResponder.reply(agent, bridge)
                    } else {
                        statusLine = "Отправлено агенту «$agent» — сохранено в Room и поставлено " +
                            "в очередь доставки. Авто-ответ выключен («Настройки»)."
                    }
                }
                else -> {
                    statusIsError = true
                    statusLine = "Ошибка ${hubResult.code}: ${hubErrorText(hubResult.json)}"
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        AgentFilterRow(
            agents = agents,
            selectedAgent = selectedAgent,
            onSelectAgent = { key ->
                onSelectAgent(key)
                statusLine = null
            }
        )

        if (!selectedAgent.isNullOrBlank() && messages.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = { confirmClear = true }) {
                    Text("Очистить историю", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (messages.isEmpty()) {
                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    EmptyRow(
                        if (agents.isEmpty()) {
                            "Агентов пока нет — сообщений тоже. Сначала выдайте агенту URL из настроек."
                        } else if (selectedAgent.isNullOrBlank()) {
                            "Сообщений в базе нет. Выберите агента и отправьте первое сообщение."
                        } else {
                            "История с «$selectedAgent» пуста. Отправьте первое сообщение."
                        }
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(messages, key = { it.id }) { message ->
                        MessageBubble(message = message, showAgent = selectedAgent.isNullOrBlank())
                    }
                }
            }
        }

        responderText(responderState, selectedAgent)?.let { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                color = if (responderState is AutoResponder.State.Failed) HubColors.Error
                else HubColors.Warning,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
            )
        }

        statusLine?.let { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                color = if (statusIsError) HubColors.Error else HubColors.Success,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
            )
        }

        ComposerRow(
            enabled = !selectedAgent.isNullOrBlank(),
            sending = sending,
            value = input,
            onValueChange = { input = it },
            onSend = { send() },
            hint = if (selectedAgent.isNullOrBlank()) {
                "Выберите агента, чтобы отправить сообщение"
            } else {
                null
            }
        )
    }

    val agent = selectedAgent
    if (confirmClear && !agent.isNullOrBlank()) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Очистить историю?") },
            text = {
                Text(
                    text = "Будут удалены все сообщения переписки с «$agent» " +
                        "(${messages.size} шт.). Агент, его ключ и журнал ключа останутся. " +
                        "Действие необратимо.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        scope.launch {
                            val removed = runCatching {
                                database.messageDao().clearTask(OrchestratorBridge.taskIdFor(agent))
                            }
                            statusIsError = removed.isFailure
                            statusLine = removed.fold(
                                onSuccess = { "История очищена: удалено $it сообщений." },
                                onFailure = { "Не удалось очистить историю: ${it.message}" }
                            )
                        }
                    }
                ) { Text("Удалить") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Отмена") }
            }
        )
    }
}

/** Horizontal chip row: "Все агенты" plus one chip per registered agent. */
@Composable
private fun AgentFilterRow(
    agents: List<AgentKey>,
    selectedAgent: String?,
    onSelectAgent: (String?) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilterChip(
            selected = selectedAgent.isNullOrBlank(),
            onClick = { onSelectAgent(null) },
            label = { Text("Все агенты") }
        )
        agents.forEach { agent ->
            val blocked = agent.status == OrchestratorBridge.STATUS_BLOCKED
            FilterChip(
                selected = selectedAgent == agent.agentId,
                onClick = { onSelectAgent(agent.agentId) },
                label = {
                    Text(
                        text = agent.displayName.ifBlank { agent.agentId } + if (blocked) " · блок" else "",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            )
        }
    }
}

@Composable
private fun MessageBubble(message: Message, showAgent: Boolean) {
    val outgoing = message.sender == OrchestratorBridge.HUB_SENDER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (outgoing) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surface
                )
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = when {
                        outgoing -> "хаб → ${message.taskId.removePrefix("task-")}"
                        showAgent -> message.sender
                        else -> "агент"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (outgoing) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = formatShortTimestamp(message.timestamp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = message.content,
                style = MaterialTheme.typography.bodyMedium,
                color = if (outgoing) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "#${message.id}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ComposerRow(
    enabled: Boolean,
    sending: Boolean,
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    hint: String?
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.weight(1f),
                enabled = enabled && !sending,
                maxLines = 4,
                placeholder = { Text(hint ?: "Сообщение агенту…") }
            )
            Spacer(modifier = Modifier.width(8.dp))
            IconButton(
                onClick = onSend,
                enabled = enabled && !sending && value.isNotBlank()
            ) {
                Icon(
                    imageVector = Icons.Filled.Send,
                    contentDescription = "Отправить",
                    tint = if (enabled && value.isNotBlank()) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Text(
            text = if (sending) "Отправка…" else "Доставка: long-polling / SSE (порт 8080)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * One line describing what the in-app auto-responder is doing for the *currently selected*
 * agent, or `null` when there is nothing to say (idle, or the state belongs to another agent).
 */
private fun responderText(state: AutoResponder.State, agent: String?): String? = when (state) {
    is AutoResponder.State.Thinking -> if (state.agentId == agent) "Агент отвечает…" else null
    is AutoResponder.State.Failed ->
        if (state.agentId == agent) "Ответ агента не получен: ${state.reason}" else null
    AutoResponder.State.Idle -> null
}

/** Extracts the `message` field of the hub error envelope, falling back to the raw JSON. */
internal fun hubErrorText(json: String): String {
    val match = Regex("\"message\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json)
    return match?.groupValues?.getOrNull(1)?.replace("\\\"", "\"") ?: json
}
