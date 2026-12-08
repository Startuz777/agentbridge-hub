package com.ridmark.agentbridgehub.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.core.AgentTaskBrief
import com.ridmark.agentbridgehub.core.ConnectionCheck
import com.ridmark.agentbridgehub.core.ConnectionCheckItem
import com.ridmark.agentbridgehub.core.ConnectionPackage
import com.ridmark.agentbridgehub.core.HubServerStatus
import com.ridmark.agentbridgehub.core.OrchestratorBridge
import com.ridmark.agentbridgehub.data.AgentKey
import com.ridmark.agentbridgehub.data.HubKeyStore
import com.ridmark.agentbridgehub.data.KeyEvent
import com.ridmark.agentbridgehub.data.Task
import com.ridmark.agentbridgehub.external.LanIpDetector
import com.ridmark.agentbridgehub.ui.components.EmptyRow
import com.ridmark.agentbridgehub.ui.components.InfoCard
import com.ridmark.agentbridgehub.ui.components.KeyValueRow
import com.ridmark.agentbridgehub.ui.components.SectionTitle
import com.ridmark.agentbridgehub.ui.components.StatusChip
import com.ridmark.agentbridgehub.ui.components.StatusDot
import com.ridmark.agentbridgehub.ui.components.VSpace
import com.ridmark.agentbridgehub.ui.components.formatTimestamp
import com.ridmark.agentbridgehub.ui.theme.HubColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var createdAgentId by rememberSaveable { mutableStateOf<String?>(null) }
    var createdKey by rememberSaveable { mutableStateOf<String?>(null) }
    var revealTitle by rememberSaveable { mutableStateOf("Агент создан") }
    var rotateTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteTarget by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { SectionTitle("Агенты", agents.size) }
        item {
            OutlinedButton(
                onClick = { showCreateDialog = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("＋ Добавить агента")
            }
        }
        if (agents.isEmpty()) {
            item {
                EmptyRow(
                    "Агентов пока нет. Нажмите «＋ Добавить агента», чтобы создать нового, " +
                        "или агент появится здесь сам после первого запроса к " +
                        "/agent/<key>/card или /agent/<key>/register."
                )
            }
        } else {
            items(agents, key = { "agent-${it.id}" }) { agent ->
                AgentCard(
                    agent = agent,
                    task = tasks.firstOrNull { it.taskId == agent.taskId },
                    status = status,
                    bridge = bridge,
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
                    onOpenChat = { onOpenChat(agent.agentId) },
                    onRotate = { rotateTarget = agent.agentId },
                    onDelete = { deleteTarget = agent.agentId }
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
            items(tasks, key = { "task-${it.id}" }) { task -> TaskCard(task) }
        }
    }

    if (showCreateDialog) {
        CreateAgentDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name ->
                showCreateDialog = false
                scope.launch {
                    val created = runCatching { bridge.createAgent(name) }.getOrNull()
                    if (created == null) {
                        actionError = "Не удалось создать агента"
                    } else {
                        actionError = null
                        revealTitle = "Агент создан"
                        createdAgentId = created.record.agentId
                        createdKey = created.hubKey
                    }
                }
            }
        )
    }

    // Rotating a key reuses the same one-time reveal dialog: a rotation ends exactly like a
    // creation — with a fresh plaintext key that must be captured now.
    rotateTarget?.let { target ->
        ConfirmDialog(
            title = "Ротировать ключ?",
            message = "Для агента $target будет сгенерирован новый ключ. Старый ключ сразу " +
                "перестанет работать (ответ 401 hub_key_mismatch), агент должен " +
                "переподключиться с новым. Идентификатор агента и история сообщений сохранятся.",
            confirmLabel = "Ротировать",
            onConfirm = {
                rotateTarget = null
                scope.launch {
                    val rotated = runCatching { bridge.rotateKey(target) }.getOrNull()
                    if (rotated == null) {
                        actionError = "Не удалось ротировать ключ агента $target"
                    } else {
                        actionError = null
                        revealTitle = "Ключ ротирован"
                        createdAgentId = rotated.record.agentId
                        createdKey = rotated.hubKey
                    }
                }
            },
            onDismiss = { rotateTarget = null }
        )
    }

    deleteTarget?.let { target ->
        ConfirmDialog(
            title = "Удалить агента?",
            message = "Агент $target будет удалён из реестра вместе с сохранённым ключом — " +
                "действие необратимо. История сообщений и задач при этом сохраняется. Если " +
                "агент снова обратится к своей карточке, он зарегистрируется как новый.",
            confirmLabel = "Удалить",
            onConfirm = {
                deleteTarget = null
                scope.launch {
                    val ok = runCatching { bridge.deleteAgent(target) }.getOrDefault(false)
                    actionError = if (ok) null else "Не удалось удалить агента $target"
                    if (ok && expandedAgent == target) expandedAgent = null
                }
            },
            onDismiss = { deleteTarget = null }
        )
    }

    val revealKey = createdKey
    if (revealKey != null) {
        CreatedAgentDialog(
            title = revealTitle,
            agentId = createdAgentId.orEmpty(),
            hubKey = revealKey,
            status = status,
            onDismiss = {
                createdKey = null
                createdAgentId = null
            }
        )
    }
}

/** Generic confirm/cancel dialog used by the irreversible agent actions. */
@Composable
private fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

/** Name prompt opened by «＋ Добавить агента». */
@Composable
private fun CreateAgentDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новый агент") },
        text = {
            Column {
                Text(
                    text = "Укажите имя. Ключ доступа AGENTBRIDGE_… будет сгенерирован " +
                        "автоматически и показан один раз.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(10.dp)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("Имя агента") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onCreate(name) }, enabled = name.isNotBlank()) {
                Text("Создать")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

/**
 * Reveal of a freshly generated hub key.
 *
 * The Room row only ever holds the SHA-256 digest and the masked form, but the plaintext is now
 * kept in the Keystore-backed [HubKeyStore], so both the key and the full connection package
 * stay copyable after this dialog is dismissed.
 */
@Composable
private fun CreatedAgentDialog(
    title: String = "Агент создан",
    agentId: String,
    hubKey: String,
    status: HubServerStatus,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var copiedKey by rememberSaveable { mutableStateOf(false) }
    var copiedPackage by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(
                    text = "Ключ показывается один раз, но хранится зашифрованно на устройстве " +
                        "(Android Keystore), поэтому скопировать его или пакет подключения можно " +
                        "и позже — из карточки агента.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(10.dp)
                KeyValueRow("ID агента", agentId)
                VSpace(6.dp)
                Text(
                    text = hubKey,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (copiedKey || copiedPackage) {
                    VSpace(8.dp)
                    Text(
                        text = buildString {
                            if (copiedKey) append("Ключ скопирован в буфер обмена.")
                            if (copiedKey && copiedPackage) append(' ')
                            if (copiedPackage) append("Пакет подключения скопирован в буфер обмена.")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = HubColors.Success
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = {
                        copyToClipboard(context, "AgentBridge hub key", hubKey)
                        copiedKey = true
                    }
                ) { Text("Скопировать ключ") }
                TextButton(
                    onClick = {
                        copyToClipboard(
                            context,
                            "AgentBridge connection package",
                            buildConnectionPackage(agentId, hubKey, status)
                        )
                        copiedPackage = true
                    }
                ) { Text("Скопировать пакет") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Готово") }
        }
    )
}

/**
 * Builds the ready-to-paste connection package for [agentId], resolving the LAN address at call
 * time and falling back to the address reported by the running server.
 */
private fun buildConnectionPackage(
    agentId: String,
    hubKey: String,
    status: HubServerStatus
): String {
    val lanIp = LanIpDetector.getLanIp() ?: status.lanIp
    return ConnectionPackage.build(agentId, hubKey, lanIp, status.port)
}

/** Copies [text] to the system clipboard under [label]. */
private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
private fun AgentCard(
    agent: AgentKey,
    task: Task?,
    status: HubServerStatus,
    bridge: OrchestratorBridge,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onToggleBlock: () -> Unit,
    onOpenChat: () -> Unit,
    onRotate: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var keyPresent by remember(agent.agentId) { mutableStateOf<Boolean?>(null) }
    var copyNotice by remember(agent.agentId) { mutableStateOf<String?>(null) }
    var checking by remember(agent.agentId) { mutableStateOf(false) }
    var checkResults by remember(agent.agentId) {
        mutableStateOf<List<ConnectionCheckItem>?>(null)
    }

    // The plaintext key lives in the encrypted store, so the check is done off the main thread.
    LaunchedEffect(agent.agentId) {
        keyPresent = withContext(Dispatchers.IO) { HubKeyStore.has(agent.agentId) }
    }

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
            if (!status.lanAvailable) {
                Text(
                    text = "LAN-адрес недоступен (нет Wi-Fi): адреса выше работают только на " +
                        "этом телефоне, с другого устройства подключиться нельзя.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            VSpace(8.dp)
            Text(
                text = "Подключение",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            when (keyPresent) {
                true -> {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val key = withContext(Dispatchers.IO) {
                                    HubKeyStore.get(agent.agentId)
                                }
                                copyNotice = if (key.isNullOrBlank()) {
                                    "Ключ недоступен."
                                } else {
                                    copyToClipboard(
                                        context,
                                        "AgentBridge connection package",
                                        buildConnectionPackage(agent.agentId, key, status)
                                    )
                                    "Пакет подключения скопирован в буфер обмена."
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Скопировать пакет подключения") }
                    VSpace(6.dp)
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val key = withContext(Dispatchers.IO) {
                                    HubKeyStore.get(agent.agentId)
                                }
                                copyNotice = if (key.isNullOrBlank()) {
                                    "Ключ недоступен."
                                } else {
                                    copyToClipboard(context, "AgentBridge hub key", key)
                                    "Ключ скопирован в буфер обмена."
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Скопировать ключ") }
                }

                false -> Text(
                    text = "Ключ известен только в момент создания (или будущей ротации). " +
                        "Агент, зарегистрировавшийся сам, свой ключ не раскрывает, поэтому " +
                        "пакет подключения для него недоступен.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                null -> Unit
            }
            copyNotice?.let { notice ->
                VSpace(6.dp)
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodySmall,
                    color = HubColors.Success
                )
            }
            VSpace(8.dp)
            Text(
                text = "Проверка подключения",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            OutlinedButton(
                onClick = {
                    scope.launch {
                        checking = true
                        checkResults = withContext(Dispatchers.IO) {
                            ConnectionCheck.run(agent.agentId)
                        }
                        checking = false
                    }
                },
                enabled = !checking,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (checking) "Проверка…" else "Проверить подключение") }
            if (!checking && checkResults == null) {
                Text(
                    text = "Локальная самодиагностика: сервер, ключ, /health, /card и LAN. " +
                        "Проверка /card переводит агента в ОНЛАЙН (сбросится по таймауту ~90 с).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            checkResults?.let { results ->
                VSpace(4.dp)
                results.forEach { item ->
                    Text(
                        text = (if (item.ok) "✔ " else "✖ ") + item.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (item.ok) HubColors.Success else HubColors.Error
                    )
                    Text(
                        text = item.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            VSpace(8.dp)
            Text(
                text = "Задача для агента",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            OutlinedButton(
                onClick = {
                    scope.launch {
                        val key = withContext(Dispatchers.IO) { HubKeyStore.get(agent.agentId) }
                        copyToClipboard(
                            context,
                            "AgentBridge agent task brief",
                            AgentTaskBrief.build(
                                agentId = agent.agentId,
                                taskId = agent.taskId.ifBlank { OrchestratorBridge.taskIdFor(agent.agentId) },
                                projectId = agent.projectId.ifBlank { OrchestratorBridge.DEFAULT_PROJECT },
                                status = task?.status ?: OrchestratorBridge.STATUS_NONE,
                                seq = task?.seqNum ?: 0L,
                                lanIp = LanIpDetector.getLanIp() ?: status.lanIp,
                                port = status.port,
                                hubKey = key
                            )
                        )
                        copyNotice = if (key.isNullOrBlank()) {
                            "Задача скопирована без ключа — вставьте hubKey вручную."
                        } else {
                            "Задача для агента скопирована в буфер обмена."
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Скопировать задачу для агента") }
            VSpace(8.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpenChat, modifier = Modifier.weight(1f)) {
                    Text("Открыть чат")
                }
                OutlinedButton(onClick = onToggleBlock, modifier = Modifier.weight(1f)) {
                    Text(if (blocked) "Разблокировать" else "Заблокировать")
                }
            }
            VSpace(6.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRotate, modifier = Modifier.weight(1f)) {
                    Text("Ротировать ключ")
                }
                OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f)) {
                    Text("Удалить")
                }
            }
            VSpace(8.dp)
            KeyJournalSection(bridge = bridge, agentId = agent.agentId)
        }
    }
}

/**
 * «Журнал ключа»: the last few key lifecycle events of one agent, newest first.
 *
 * Backed by a Room flow, so a rotation/block/delete performed right here is reflected without
 * any manual refresh. Renders nothing at all for an agent that has no history yet.
 */
@Composable
private fun KeyJournalSection(bridge: OrchestratorBridge, agentId: String) {
    val flow = remember(agentId) { bridge.keyEventsFlow(agentId) }
    val events: List<KeyEvent> by flow.collectAsState(initial = emptyList())
    if (events.isEmpty()) return
    Text(
        text = "Журнал ключа",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface
    )
    events.take(OrchestratorBridge.KEY_JOURNAL_LIMIT).forEach { event ->
        Text(
            text = "${formatTimestamp(event.at)} · ${keyEventLabel(event.event)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** RU label of a journal event; unknown names are shown verbatim rather than hidden. */
private fun keyEventLabel(event: String): String = when (event) {
    OrchestratorBridge.EVENT_CREATED -> "создан"
    OrchestratorBridge.EVENT_ROTATED -> "ключ ротирован"
    OrchestratorBridge.EVENT_DELETED -> "удалён"
    OrchestratorBridge.EVENT_BLOCKED -> "заблокирован"
    OrchestratorBridge.EVENT_UNBLOCKED -> "разблокирован"
    else -> event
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
