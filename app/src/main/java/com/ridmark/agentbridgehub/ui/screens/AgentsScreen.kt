package com.ridmark.agentbridgehub.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import com.ridmark.agentbridgehub.ui.components.HubOutlinedButton
import com.ridmark.agentbridgehub.ui.components.HubTextButton
import com.ridmark.agentbridgehub.core.AgentEngines
import com.ridmark.agentbridgehub.core.AgentGroups
import com.ridmark.agentbridgehub.core.AgentRoles
import com.ridmark.agentbridgehub.core.AgentTaskBrief
import com.ridmark.agentbridgehub.core.ConnectionCheck
import com.ridmark.agentbridgehub.core.ConnectionCheckItem
import com.ridmark.agentbridgehub.core.ConnectionPackage
import com.ridmark.agentbridgehub.core.HubServerStatus
import com.ridmark.agentbridgehub.core.MemoryNotebook
import com.ridmark.agentbridgehub.core.OrchestratorBridge
import com.ridmark.agentbridgehub.data.AgentGroupView
import com.ridmark.agentbridgehub.data.AgentKey
import com.ridmark.agentbridgehub.data.GroupMemberView
import com.ridmark.agentbridgehub.data.GroupOverview
import com.ridmark.agentbridgehub.data.HubKeyStore
import com.ridmark.agentbridgehub.data.KeyEvent
import com.ridmark.agentbridgehub.data.LlmStore
import com.ridmark.agentbridgehub.data.MemoryNote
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How many notebook records the agent card previews (the API default is the same number). */
private const val NOTEBOOK_PREVIEW = 5

/**
 * «Агенты» — the registry screen.
 *
 * Each agent card shows the live Room record (status / online flag / masked key / activity)
 * and expands into the full detail: identity, registration and heartbeat times, the last IP,
 * the exact endpoint URLs for that agent, plus block/unblock and a shortcut into the chat.
 *
 * The agent list flows straight from Room, so an agent registering via `/agent/{key}/card`
 * appears here without a refresh. The internal per-agent task row is never shown as a section:
 * it is bookkeeping the user cannot act on — it is used only for the agent's own brief and is
 * deleted together with the agent (or from «Настройки → Хранилище и очистка»).
 */
@Composable
fun AgentsScreen(
    agents: List<AgentKey>,
    status: HubServerStatus,
    bridge: OrchestratorBridge,
    onOpenChat: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var expandedAgent by rememberSaveable { mutableStateOf<String?>(null) }
    var actionError by rememberSaveable { mutableStateOf<String?>(null) }
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var showGroupDialog by rememberSaveable { mutableStateOf(false) }
    var createdAgentId by rememberSaveable { mutableStateOf<String?>(null) }
    var createdKey by rememberSaveable { mutableStateOf<String?>(null) }
    var revealTitle by rememberSaveable { mutableStateOf("Агент создан") }
    var rotateTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var roleTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var engineTarget by rememberSaveable { mutableStateOf<String?>(null) }

    // Groups own the shared notebooks, so they live on the same screen as the agents that fill
    // them. The list comes straight from Room: a new group appears without a manual refresh.
    val groups: List<GroupOverview> by remember { bridge.groupsFlow() }
        .collectAsState(initial = emptyList())

    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item { SectionTitle("Агенты", agents.size) }
        item {
            HubOutlinedButton(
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
                    onEditRole = { roleTarget = agent.agentId },
                    onEditEngine = { engineTarget = agent.agentId },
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

        item { SectionTitle("Группы", groups.size) }
        item {
            HubOutlinedButton(
                onClick = { showGroupDialog = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("＋ Создать группу")
            }
        }
        if (groups.isEmpty()) {
            item {
                EmptyRow(
                    "Групп пока нет. Группа — это общая тетрадь нескольких агентов (а дальше и " +
                        "общий чат): участники видят записи группы, а писать в неё может тот, " +
                        "кому дано право слова."
                )
            }
        } else {
            items(groups, key = { "group-${it.groupId}" }) { group ->
                GroupCard(
                    group = group,
                    agents = agents,
                    bridge = bridge,
                    onMessage = { actionError = it }
                )
            }
        }
    }

    if (showCreateDialog) {
        CreateAgentDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name, engine, providerId ->
                showCreateDialog = false
                scope.launch {
                    val created = runCatching {
                        bridge.createAgent(name, engine, providerId)
                    }.getOrNull()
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

    if (showGroupDialog) {
        CreateGroupDialog(
            onDismiss = { showGroupDialog = false },
            onCreate = { name ->
                showGroupDialog = false
                scope.launch {
                    val created = runCatching { bridge.createGroup(name) }.getOrNull()
                    actionError = if (created == null) {
                        "Не удалось создать группу: имя не может быть пустым"
                    } else {
                        null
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
                "действие необратимо. История сообщений и задач при этом сохраняется, но " +
                "личная тетрадь агента удаляется вместе с ключом (прочитать её станет некому) " +
                "и он выходит из всех групп; общие записи, оставленные им в тетрадях групп, " +
                "остаются. Если агент снова обратится к своей карточке, он зарегистрируется " +
                "как новый.",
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
    if (revealKey != null) {        CreatedAgentDialog(
            title = revealTitle,
            agentId = createdAgentId.orEmpty(),
            displayName = agents.firstOrNull { it.agentId == createdAgentId }
                ?.displayName.orEmpty(),
            roleTitle = agents.firstOrNull { it.agentId == createdAgentId }
                ?.let { roleLabel(it) }.orEmpty(),
            hubKey = revealKey,
            status = status,
            builtin = agents.firstOrNull { it.agentId == createdAgentId }
                ?.let { AgentEngines.isBuiltin(it.engine) } ?: false,
            onDismiss = {
                createdKey = null
                createdAgentId = null
            }
        )
    }

    // Role editor: the role carries rights, so it is edited in its own dialog with the effect of
    // each choice spelled out — never as a bare dropdown in a long card.
    val roleAgent = agents.firstOrNull { it.agentId == roleTarget }
    if (roleAgent != null) {
        RoleDialog(
            agent = roleAgent,
            onSave = { kind, title ->
                val target = roleAgent.agentId
                roleTarget = null
                scope.launch {
                    val ok = runCatching { bridge.setRole(target, kind, title) }.getOrDefault(false)
                    actionError = if (ok) null else "Не удалось сохранить роль агента $target"
                }
            },
            onDismiss = { roleTarget = null }
        )
    }

    val engineAgent = agents.firstOrNull { it.agentId == engineTarget }
    if (engineAgent != null) {
        EngineDialog(
            agent = engineAgent,
            onSave = { engine, providerId ->
                val target = engineAgent.agentId
                engineTarget = null
                scope.launch {
                    val ok = runCatching {
                        bridge.setAgentEngine(target, engine, providerId)
                    }.getOrDefault(false)
                    actionError = if (ok) null else "Не удалось сохранить движок агента $target"
                }
            },
            onDismiss = { engineTarget = null }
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
            HubTextButton(onClick = onConfirm) { Text(confirmLabel) }
        },
        dismissButton = {
            HubTextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

/** Name prompt opened by «＋ Добавить агента». */
@Composable
private fun EngineDialog(
    agent: AgentKey,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var engine by remember(agent.agentId) { mutableStateOf(AgentEngines.fromId(agent.engine)) }
    var providerId by remember(agent.agentId) { mutableStateOf(agent.providerId) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Кто отвечает") },
        text = {
            Column {
                EnginePicker(
                    engine = engine,
                    providerId = providerId,
                    onEngine = { engine = it },
                    onProvider = { providerId = it }
                )
            }
        },
        confirmButton = {
            HubTextButton(onClick = { onSave(engine, providerId) }) { Text("Сохранить") }
        },
        dismissButton = {
            HubTextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

/**
 * Role editor for one agent.
 *
 * The role is a permission, not a label, so the dialog spells out what each choice does instead of
 * leaving the user to guess: a coordinator may hand out work («@имя» opens the floor for the member
 * it names), an observer only reads.
 */
@Composable
private fun RoleDialog(
    agent: AgentKey,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var kind by remember(agent.agentId) { mutableStateOf(AgentRoles.fromId(agent.roleKind)) }
    var title by remember(agent.agentId) {
        mutableStateOf(agent.roleTitle.ifBlank { AgentRoles.defaultTitle(agent.roleKind) })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Роль агента") },
        text = {
            Column {
                Text(
                    text = "Роль даёт права: координатор может давать задания другим агентам, " +
                        "наблюдатель только читает. Человек сохраняет все права при любой роли.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(8.dp)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AgentRoles.ORDER.forEach { id ->
                        FilterChip(
                            selected = kind == id,
                            onClick = {
                                val previousDefault = AgentRoles.defaultTitle(kind)
                                kind = id
                                if (title.isBlank() || title == previousDefault) {
                                    title = AgentRoles.defaultTitle(id)
                                }
                            },
                            label = { Text(AgentRoles.label(id), maxLines = 1) }
                        )
                    }
                }
                VSpace(6.dp)
                Text(
                    text = AgentRoles.hint(kind),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(8.dp)
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Название роли") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            HubTextButton(onClick = { onSave(kind, title) }) { Text("Сохранить") }
        },
        dismissButton = {
            HubTextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

@Composable
private fun CreateAgentDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String, String) -> Unit
) {
    var name by rememberSaveable { mutableStateOf("") }
    var engine by rememberSaveable { mutableStateOf(AgentEngines.EXTERNAL) }
    var providerId by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новый агент") },
        text = {
            Column {
                Text(
                    text = "Имя — им же вы адресуете агента в комнате: «@имя».",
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
                VSpace(12.dp)
                EnginePicker(
                    engine = engine,
                    providerId = providerId,
                    onEngine = { engine = it },
                    onProvider = { providerId = it }
                )
            }
        },
        confirmButton = {
            HubTextButton(
                onClick = { onCreate(name, engine, providerId) },
                enabled = name.isNotBlank()
            ) { Text("Создать") }
        },
        dismissButton = {
            HubTextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

/**
 * Picks who answers for an agent: an external agent that polls the hub itself, or a cloud model of
 * this app that the app answers for. A built-in agent additionally picks its provider.
 *
 * This is the answer to «зачем нам провайдеры, если я не могу добавить их в чат»: a provider is no
 * longer only a setting of the in-app responder — it can back a normal agent that shows up in the
 * chat and can be put in a room.
 */
@Composable
private fun EnginePicker(
    engine: String,
    providerId: String,
    onEngine: (String) -> Unit,
    onProvider: (String) -> Unit
) {
    val providers = remember { LlmStore.providers() }
    Text(
        text = "Кто отвечает",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    VSpace(6.dp)
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AgentEngines.ORDER.forEach { id ->
            FilterChip(
                selected = engine == id,
                onClick = { onEngine(id) },
                label = { Text(AgentEngines.label(id), maxLines = 1) }
            )
        }
    }
    VSpace(6.dp)
    Text(
        text = AgentEngines.hint(engine),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (AgentEngines.isBuiltin(engine)) {
        VSpace(8.dp)
        Text(
            text = "Модель агента",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (providers.isEmpty()) {
            Text(
                text = "Провайдеров нет. Добавьте модель в «Настройки → Провайдеры моделей»; " +
                    "пока агент будет отвечать активной моделью.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            providers.forEach { provider ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onProvider(provider.id) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = providerId == provider.id,
                        onClick = { onProvider(provider.id) }
                    )
                    Text(
                        text = provider.title + " · " + provider.model,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                text = "Если не выбирать — агент отвечает активной моделью.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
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
    displayName: String,
    roleTitle: String,
    hubKey: String,
    status: HubServerStatus,
    builtin: Boolean = false,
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
                    text = if (builtin) {
                        "Это облачная модель: за агента отвечает само приложение, подключать " +
                            "ничего не нужно. Ключ ниже служебный — он нужен только на случай, " +
                            "если вы позже переведёте агента на внешний движок."
                    } else {
                        "Ключ показывается один раз, но хранится зашифрованно на устройстве " +
                            "(Android Keystore), поэтому скопировать его или пакет подключения можно " +
                            "и позже — из карточки агента."
                    },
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
                HubTextButton(
                    onClick = {
                        copyToClipboard(context, "AgentBridge hub key", hubKey)
                        copiedKey = true
                    }
                ) { Text("Скопировать ключ") }
                HubTextButton(
                    onClick = {
                        copyToClipboard(
                            context,
                            "AgentBridge connection package",
                            buildConnectionPackage(
                                agentId,
                                displayName,
                                roleTitle,
                                hubKey,
                                status,
                                builtin = builtin
                            )
                        )
                        copiedPackage = true
                    }
                ) { Text("Скопировать пакет") }
            }
        },
        dismissButton = {
            HubTextButton(onClick = onDismiss) { Text("Готово") }
        }
    )
}

/**
 * Builds the ready-to-paste connection package for [agentId], resolving the LAN address at call
 * time and falling back to the address reported by the running server.
 */
private fun buildConnectionPackage(
    agentId: String,
    displayName: String,
    roleTitle: String,
    hubKey: String,
    status: HubServerStatus,
    builtin: Boolean = false
): String {
    val lanIp = LanIpDetector.getLanIp() ?: status.lanIp
    return ConnectionPackage.build(
        agentId,
        displayName,
        roleTitle,
        hubKey,
        lanIp,
        status.port,
        builtin
    )
}

/** Role label of an agent for the UI: the operator's text, or the role's default name. */
private fun roleLabel(agent: AgentKey): String =
    agent.roleTitle.ifBlank { AgentRoles.defaultTitle(agent.roleKind) }

/** One line saying who answers for an agent: an external app, or one of this app's models. */
private fun engineSummary(agent: AgentKey): String {
    if (!AgentEngines.isBuiltin(agent.engine)) return AgentEngines.label(agent.engine)
    val title = LlmStore.providers().firstOrNull { it.id == agent.providerId }?.title
    return AgentEngines.label(agent.engine) + " · " + (title ?: "активная модель")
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
    status: HubServerStatus,
    bridge: OrchestratorBridge,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onToggleBlock: () -> Unit,
    onOpenChat: () -> Unit,
    onEditRole: () -> Unit,
    onEditEngine: () -> Unit,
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
            text = "роль: ${roleLabel(agent)} (${AgentRoles.label(agent.roleKind)})",
            style = MaterialTheme.typography.bodySmall,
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
            KeyValueRow("Роль", roleLabel(agent) + " · " + AgentRoles.label(agent.roleKind))
            HubOutlinedButton(onClick = onEditRole, modifier = Modifier.fillMaxWidth()) {
                Text("Изменить роль")
            }
            KeyValueRow("Отвечает", engineSummary(agent))
            KeyValueRow(
                "Доступ",
                if (agent.scope == "agent") {
                    "агентский: переписка, свои задачи и отчёты; без файлов хаба и настроек"
                } else {
                    "операторский: полный доступ"
                }
            )
            HubOutlinedButton(onClick = onEditEngine, modifier = Modifier.fillMaxWidth()) {
                Text("Изменить движок")
            }
            KeyValueRow("Зарегистр.", formatTimestamp(agent.registeredAt))
            KeyValueRow("Последний IP", agent.lastIp.ifBlank { "—" })
            VSpace(6.dp)
            AgentGroupsSection(bridge = bridge, agentId = agent.agentId)
            VSpace(8.dp)
            AgentNotebookSection(bridge = bridge, agentId = agent.agentId)
            VSpace(8.dp)
            Text(
                text = "Эндпоинты агента",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            KeyValueRow("Poll", "$agentBase/poll?hubKey=…")
            KeyValueRow("SSE", "$agentBase/sse?hubKey=…")
            KeyValueRow("POST", "$agentBase/messages?hubKey=…")
            KeyValueRow("Memory GET", "$agentBase/memory?hubKey=…&limit=10")
            KeyValueRow("Memory POST", "$agentBase/memory?hubKey=…")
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
                    HubOutlinedButton(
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
                                        buildConnectionPackage(
                                            agent.agentId,
                                            agent.displayName,
                                            roleLabel(agent),
                                            key,
                                            status,
                                            builtin = AgentEngines.isBuiltin(agent.engine)
                                        )
                                    )
                                    "Пакет подключения скопирован в буфер обмена."
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Скопировать пакет подключения") }
                    VSpace(6.dp)
                    HubOutlinedButton(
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
            HubOutlinedButton(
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
            HubOutlinedButton(
                onClick = {
                    scope.launch {
                        val key = withContext(Dispatchers.IO) { HubKeyStore.get(agent.agentId) }
                        copyToClipboard(
                            context,
                            "AgentBridge agent task brief",
                            AgentTaskBrief.build(
                                agentId = agent.agentId,
                                displayName = agent.displayName,
                                roleTitle = roleLabel(agent),
                                lanIp = LanIpDetector.getLanIp() ?: status.lanIp,
                                port = status.port,
                                hubKey = key,
                                builtin = AgentEngines.isBuiltin(agent.engine)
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
                HubOutlinedButton(onClick = onOpenChat, modifier = Modifier.weight(1f)) {
                    Text("Открыть чат")
                }
                HubOutlinedButton(onClick = onToggleBlock, modifier = Modifier.weight(1f)) {
                    Text(if (blocked) "Разблокировать" else "Заблокировать")
                }
            }
            VSpace(6.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HubOutlinedButton(onClick = onRotate, modifier = Modifier.weight(1f)) {
                    Text("Ротировать ключ")
                }
                HubOutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f)) {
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

/**
 * «Группы агента»: the groups the agent belongs to, with its right to speak in each of them.
 *
 * The right to speak is the same permission that allows appending to the group's shared notebook,
 * so this is the block to look at when a shared record comes back `403 read_only_member`.
 */
@Composable
private fun AgentGroupsSection(bridge: OrchestratorBridge, agentId: String) {
    val flow = remember(agentId) { bridge.agentGroupsFlow(agentId) }
    val groups: List<AgentGroupView> by flow.collectAsState(initial = emptyList())
    Text(
        text = "Группы агента",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface
    )
    if (groups.isEmpty()) {
        Text(
            text = "Агент не входит ни в одну группу: его тетрадь только личная.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else {
        groups.forEach { group ->
            Text(
                text = "${group.name} · ${group.groupId} · ${AgentGroups.describe(group.speakMode)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * «Тетрадь агента»: the last few records of the agent, personal and shared alike, newest first.
 *
 * Read-only by design. The notebook is append-only and the hub is only its store — the records are
 * written by the agent through `POST /agent/{key}/memory`; this block exists so the human can see
 * the thread an agent carries from one session to the next.
 */
@Composable
private fun AgentNotebookSection(bridge: OrchestratorBridge, agentId: String) {
    val personalFlow = remember(agentId) { bridge.agentNotebookFlow(agentId, NOTEBOOK_PREVIEW) }
    val personal: List<MemoryNote> by personalFlow.collectAsState(initial = emptyList())
    val membershipsFlow = remember(agentId) { bridge.agentGroupsFlow(agentId) }
    val memberships: List<AgentGroupView> by membershipsFlow.collectAsState(initial = emptyList())

    // The shared half follows the membership list, so joining or leaving a group re-subscribes
    // without any manual refresh.
    val sharedFlow = remember(agentId, memberships) {
        if (memberships.isEmpty()) {
            flowOf(emptyList<MemoryNote>())
        } else {
            combine(memberships.map { bridge.groupNotebookFlow(it.groupId, NOTEBOOK_PREVIEW) }) {
                it.toList().flatten()
            }
        }
    }
    val shared: List<MemoryNote> by sharedFlow.collectAsState(initial = emptyList())
    val records = (personal + shared).sortedByDescending { it.id }.take(NOTEBOOK_PREVIEW)

    Text(
        text = "Тетрадь агента",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface
    )
    if (records.isEmpty()) {
        Text(
            text = "Записей нет. Агент дописывает их сам через POST /agent/<id>/memory " +
                "(kind=note|summary|handoff); записи только добавляются, хранится до 500 штук.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    records.forEach { note ->
        Text(
            text = notebookScopeLabel(note, memberships) + " · " + note.kind + " · " +
                formatTimestamp(note.createdAt),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = note.content,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )
        VSpace(4.dp)
    }
}

/** Scope tag of one notebook record: personal, or the group that owns it. */
private fun notebookScopeLabel(note: MemoryNote, groups: List<AgentGroupView>): String =
    if (note.scope == MemoryNotebook.SCOPE_SHARED) {
        val name = groups.firstOrNull { it.groupId == note.groupId }?.name
        "общее · " + (name ?: note.groupId)
    } else {
        "личное"
    }

/**
 * One group: its members, each with the mode that decides whether it may speak — and therefore
 * whether it may write into the shared notebook.
 */
@Composable
private fun GroupCard(
    group: GroupOverview,
    agents: List<AgentKey>,
    bridge: OrchestratorBridge,
    onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val membersFlow = remember(group.groupId) { bridge.groupMembersFlow(group.groupId) }
    val members: List<GroupMemberView> by membersFlow.collectAsState(initial = emptyList())
    var showAddDialog by rememberSaveable(group.groupId) { mutableStateOf(false) }
    var confirmDelete by rememberSaveable(group.groupId) { mutableStateOf(false) }

    InfoCard {
        Text(
            text = group.name,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = "${group.groupId} · участников: ${group.memberCount} · общая тетрадь",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        VSpace(6.dp)
        if (members.isEmpty()) {
            Text(
                text = "Участников нет. Добавьте агента — он увидит общую тетрадь группы.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            members.forEach { member ->
                GroupMemberRow(
                    groupId = group.groupId,
                    member = member,
                    bridge = bridge,
                    onMessage = onMessage
                )
            }
        }
        VSpace(6.dp)
        HubOutlinedButton(
            onClick = { showAddDialog = true },
            modifier = Modifier.fillMaxWidth()
        ) { Text("＋ Добавить участника") }
        VSpace(6.dp)
        HubOutlinedButton(
            onClick = { confirmDelete = true },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Удалить группу") }
    }

    if (showAddDialog) {
        AddGroupMemberDialog(
            groupName = group.name,
            candidates = agents.filter { agent -> members.none { it.agentId == agent.agentId } },
            onAdd = { agentId ->
                scope.launch { onMessage(bridge.addGroupMember(group.groupId, agentId).message) }
            },
            onDismiss = { showAddDialog = false }
        )
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = "Удалить группу?",
            message = "Группа «${group.name}» будет удалена вместе со своей общей тетрадью — " +
                "действие необратимо. Личные тетради участников не затрагиваются.",
            confirmLabel = "Удалить",
            onConfirm = {
                confirmDelete = false
                scope.launch { onMessage(bridge.deleteGroup(group.groupId).message) }
            },
            onDismiss = { confirmDelete = false }
        )
    }
}

/** One member of a group: its mode selector and the way out of the group. */
@Composable
private fun GroupMemberRow(
    groupId: String,
    member: GroupMemberView,
    bridge: OrchestratorBridge,
    onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var menuOpen by remember { mutableStateOf(false) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = member.displayName?.ifBlank { member.agentId } ?: member.agentId,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            HubTextButton(
                onClick = {
                    scope.launch {
                        onMessage(bridge.removeGroupMember(groupId, member.agentId).message)
                    }
                }
            ) { Text("Убрать") }
        }
        Box {
            HubOutlinedButton(onClick = { menuOpen = true }) {
                Text(
                    text = "Режим: " + modeShortLabel(member.speakMode),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                AgentGroups.MODE_ORDER.forEach { mode ->
                    DropdownMenuItem(
                        text = { Text(modeMenuItemLabel(mode)) },
                        onClick = {
                            menuOpen = false
                            scope.launch {
                                onMessage(
                                    bridge.setMemberMode(groupId, member.agentId, mode).message
                                )
                            }
                        }
                    )
                }
            }
        }
        VSpace(4.dp)
    }
}

/** Name prompt opened by «＋ Создать группу». */
@Composable
private fun CreateGroupDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новая группа") },
        text = {
            Column {
                Text(
                    text = "Группа даёт общую тетрадь своим участникам. Создаёт группы и выдаёт " +
                        "право слова только человек: агент не может ни создать группу, ни " +
                        "пригласить другого.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(10.dp)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("Название группы") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            HubTextButton(onClick = { onCreate(name) }, enabled = name.isNotBlank()) {
                Text("Создать")
            }
        },
        dismissButton = {
            HubTextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

/**
 * Picks agents to add to a group. The dialog stays open, so several agents can be added in a row —
 * the candidate list shrinks as the member list grows.
 */
@Composable
private fun AddGroupMemberDialog(
    groupName: String,
    candidates: List<AgentKey>,
    onAdd: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Участники «$groupName»") },
        text = {
            Column {
                Text(
                    text = "Новый участник получает режим «" +
                        AgentGroups.describe(AgentGroups.DEFAULT_MODE) +
                        "»: право слова — это и право писать в общую тетрадь группы.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VSpace(8.dp)
                if (candidates.isEmpty()) {
                    Text(
                        text = "Добавлять некого: все зарегистрированные агенты уже в группе.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    candidates.forEach { agent ->
                        HubOutlinedButton(
                            onClick = { onAdd(agent.agentId) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = agent.displayName.ifBlank { agent.agentId },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        VSpace(4.dp)
                    }
                }
            }
        },
        confirmButton = {
            HubTextButton(onClick = onDismiss) { Text("Готово") }
        }
    )
}

/** Short label of a speak mode for the selector button. */
private fun modeShortLabel(mode: String): String = when (mode) {
    AgentGroups.MODE_ACTIVE -> "активный"
    AgentGroups.MODE_MENTION_ONLY -> "по обращению"
    AgentGroups.MODE_READ_ONLY -> "только чтение"
    else -> mode
}

/** Full label of a speak mode inside the dropdown. */
private fun modeMenuItemLabel(mode: String): String = when (mode) {
    AgentGroups.MODE_ACTIVE -> "активный — отвечает на любую реплику"
    AgentGroups.MODE_MENTION_ONLY -> "по обращению — только на @имя"
    AgentGroups.MODE_READ_ONLY -> "только чтение — не пишет и в тетрадь группы"
    else -> mode
}
