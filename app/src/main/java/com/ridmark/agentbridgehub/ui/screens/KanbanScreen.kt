package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.ui.components.HubTextButton
import com.ridmark.agentbridgehub.data.AgentKey
import com.ridmark.agentbridgehub.core.tasks.TaskService
import com.ridmark.agentbridgehub.core.tasks.TaskStatuses
import com.ridmark.agentbridgehub.data.Task
import com.ridmark.agentbridgehub.data.TaskEvent
import com.ridmark.agentbridgehub.data.TaskReport
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * Kanban of hub tasks (Ф3 «рабочее пространство»).
 *
 * Columns are the statuses the database already keeps for a task; moving a card writes the new
 * status through the same DAO the orchestrator uses, so the board is a view and never a second
 * source of truth. A human can create a task and fill the fields a board needs — title, owner,
 * priority, deadline — with the same rows the orchestrator later picks up.
 */
private data class BoardColumn(
    val status: String,
    val title: String,
    val tint: Color,
    val aliases: Set<String>
)

/**
 * The board speaks the lifecycle of [com.ridmark.agentbridgehub.core.tasks.TaskStatuses]: a card
 * goes ожидает → принята → в работе → отчёт → готово, and every column matches through the same
 * canonicalisation the service uses. A status nobody defined still lands in «Прочие» instead of
 * disappearing.
 */
private val BOARD = listOf(
    BoardColumn(
        "ASSIGNED", "Ожидают", Color(0xFF64748B),
        setOf("DRAFT", "ASSIGNED")
    ),
    BoardColumn(
        "IN_PROGRESS", "В работе", Color(0xFF2563EB),
        setOf("ACCEPTED", "IN_PROGRESS")
    ),
    BoardColumn(
        "REPORT", "Отчёт", Color(0xFF7C3AED),
        setOf("REPORT", "REVIEW")
    ),
    BoardColumn(
        "DONE", "Готово", Color(0xFF16A34A),
        setOf("DONE")
    ),
    BoardColumn(
        "FAILED", "Ошибки", Color(0xFFDC2626),
        setOf("FAILED", "CANCELLED")
    )
)

private val OTHER_COLUMN = BoardColumn("OTHER", "Прочие", Color(0xFF6B7280), emptySet())

private val PRIORITIES = listOf("low" to "низкий", "normal" to "обычный", "high" to "высокий")

private fun BoardColumn.matches(task: Task): Boolean =
    TaskStatuses.bucket(task.status) == TaskStatuses.bucket(status)
private fun priorityLabel(value: String): String =
    PRIORITIES.firstOrNull { it.first == value }?.second ?: value

private fun priorityTint(value: String): Color = when (value) {
    "high" -> Color(0xFFDC2626)
    "low" -> Color(0xFF64748B)
    else -> Color(0xFF2563EB)
}

private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM HH:mm")

private fun dueText(task: Task): String? {
    val due = task.dueAt ?: return null
    val date = Instant.ofEpochMilli(due).atZone(ZoneId.systemDefault())
    val overdue = due < System.currentTimeMillis() && task.status.uppercase() !in
        setOf("DONE", "COMPLETED", "FAILED", "CANCELLED")
    return (if (overdue) "просрочено " else "срок ") + date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KanbanScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember {
        runCatching {
            (context.applicationContext as com.ridmark.agentbridgehub.AgentBridgeHubApplication).database()
        }.getOrNull()
    }
    val tasks by remember {
        db?.taskDao()?.getRecentTasksFlow(100) ?: flowOf(emptyList<Task>())
    }.collectAsState(initial = emptyList())
    val agents by remember {
        db?.agentKeyDao()?.getAllAgentsFlow() ?: flowOf(emptyList<AgentKey>())
    }.collectAsState(initial = emptyList())
    var message by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Task?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Task?>(null) }
    // Кто сейчас держит карточку: захваты живут в БД, доска их только показывает.
    val holders by produceState(initialValue = emptyMap<String, String>(), tasks) {
        value = runCatching { TaskService.activeHolders(200) }.getOrDefault(emptyMap())
    }

    fun saveNew(title: String, startStatus: String, assignee: String, priority: String, dueAt: Long?) {
        scope.launch {
            try {
                // TaskService is the single writer: it puts the card in the right column and
                // records a history row, so the trail is complete for humans and agents alike.
                val row = TaskService.create(
                    projectId = "default",
                    title = title.ifBlank { "Задача" },
                    assignee = assignee,
                    priority = priority,
                    dueAt = dueAt,
                    actor = "человек",
                    status = startStatus
                )
                message = "Задача создана: ${row.title}"
            } catch (e: Exception) {
                message = "Не удалось создать задачу: ${e.message}"
            }
        }
    }

    fun saveEdit(task: Task, title: String, assignee: String, priority: String, dueAt: Long?) {
        scope.launch {
            try {
                TaskService.move(
                    task = task,
                    toStatus = task.status,
                    actor = "человек",
                    note = "правка карточки",
                    title = title,
                    assignee = assignee,
                    priority = priority,
                    dueAt = dueAt
                )
                message = "Сохранено: ${title.ifBlank { task.taskId }}"
            } catch (e: Exception) {
                message = "Не сохранилось: ${e.message}"
            }
        }
    }

    /**
     * Снять задачу с доски вместе с историей, отчётами, захватами и перепиской задачи.
     * Отдельного «мягкого» удаления нет: плата за это — нет и восстановления.
     */
    fun deleteTask(task: Task) {
        scope.launch {
            val failed = try {
                !TaskService.delete(task.taskId)
            } catch (e: Exception) {
                message = "Не удалилось: ${e.message}"
                return@launch
            }
            message = if (failed) "Задача уже удалена" else
                "Задача удалена: ${task.title.ifBlank { task.taskId }}"
        }
    }

    Scaffold(contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0)) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // Кнопка шапки переехала в тело: второй шапки у экрана больше нет.
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.End
            ) {
                HubTextButton(onClick = { creating = true }) { Text("＋ Задача") }
            }
            message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            if (tasks.isEmpty()) {
                Text(
                    "Задач нет. «＋ Задача» создаёт карточку вручную, а агент добавляет свою, когда берёт работу.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp)
                )
                return@Column
            }
            val moveCard: (Task, String) -> Unit = { task, next ->
                scope.launch {
                    try {
                        TaskService.move(task, next, actor = "человек", note = "с доски")
                        message = "${task.title.ifBlank { task.taskId }} → " +
                            TaskStatuses.label(next)
                    } catch (e: Exception) {
                        message = "Статус не изменён: ${e.message}"
                    }
                }
            }

            // Действия карточки идут через TaskService: захват, отчёт, приёмка. Права проверяет
            // сервис, поэтому доска не может сделать больше, чем позволено человеку с пульта.
            val runAction: (Task, String) -> Unit = { task, action ->
                scope.launch {
                    val result = when (action) {
                        "claim" -> TaskService.claim(task.taskId, "человек")
                        "start" -> TaskService.start(task.taskId, "человек")
                        "report" -> TaskService.report(task.taskId, "человек", "отчёт с доски")
                        "accept" -> TaskService.review(task.taskId, "человек", true)
                        "changes" -> TaskService.review(task.taskId, "человек", false)
                        else -> Result.failure(IllegalStateException("неизвестное действие $action"))
                    }
                    message = result.fold(
                        onSuccess = { t ->
                            "${task.title.ifBlank { task.taskId }}: ${TaskStatuses.label(t.status)}"
                        },
                        onFailure = { e -> "Не вышло: ${e.message}" }
                    )
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BOARD.forEach { column ->
                    val bucket = tasks.filter { column.matches(it) }
                    item(key = "head-${column.status}") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(column.tint.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                column.title,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                "  ${bucket.size}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    items(bucket.size, key = { i -> "${column.status}-${bucket[i].id}" }) { index ->
                        val task = bucket[index]
                        TaskCard(
                            task = task,
                            holder = holders[task.taskId],
                            onMove = { next -> moveCard(task, next) },
                            onEdit = { editing = task },
                            onDelete = { deleting = task },
                            onAction = { action -> runAction(task, action) }
                        )
                    }
                }
                val others = tasks.filter { task -> BOARD.none { it.matches(task) } }
                if (others.isNotEmpty()) {
                    item(key = "head-${OTHER_COLUMN.status}") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(OTHER_COLUMN.tint.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                OTHER_COLUMN.title,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text("  ${others.size}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    items(others.size, key = { i -> "${OTHER_COLUMN.status}-${others[i].id}" }) { index ->
                        val task = others[index]
                        TaskCard(
                            task = task,
                            holder = holders[task.taskId],
                            onMove = { next -> moveCard(task, next) },
                            onEdit = { editing = task },
                            onDelete = { deleting = task },
                            onAction = { action -> runAction(task, action) }
                        )
                    }
                }
            }
        }
    }

    if (creating) {
        TaskDialog(
            task = null,
            agents = agents,
            onDismiss = { creating = false },
            onSave = { title, assignee, priority, due ->
                creating = false
                saveNew(title, "ASSIGNED", assignee, priority, due)
            }
        )
    }
    val current = editing
    if (current != null) {
        TaskDialog(
            task = current,
            agents = agents,
            onDismiss = { editing = null },
            onSave = { title, assignee, priority, due ->
                editing = null
                saveEdit(current, title, assignee, priority, due)
            }
        )
    }
    val doomed = deleting
    if (doomed != null) {
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Удалить задачу?") },
            text = {
                Text(
                    "«${doomed.title.ifBlank { doomed.taskId }}» уйдёт с доски вместе с историей, " +
                        "отчётами и перепиской задачи. Вернуть её будет нечем."
                )
            },
            confirmButton = {
                HubTextButton(onClick = {
                    deleting = null
                    deleteTask(doomed)
                }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                HubTextButton(onClick = { deleting = null }) { Text("Отмена") }
            }
        )
    }
}

/** Last few status moves of a task — the same trail agents and the planner write into. */
@Composable
private fun TaskHistory(taskId: String) {
    val events by produceState(initialValue = emptyList<TaskEvent>(), taskId) {
        value = runCatching { TaskService.history(taskId, 6) }.getOrDefault(emptyList())
    }
    if (events.isEmpty()) {
        Text(
            "История пуста.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    events.forEach { event ->
        val time = event.at.atZone(ZoneId.systemDefault()).format(TIME_FMT)
        Text(
            buildString {
                append(time).append(" · ").append(event.actor).append(": ")
                append(event.fromStatus?.lowercase() ?: "—")
                append(" → ")
                append(event.toStatus?.lowercase() ?: "—")
                if (event.note.isNotBlank()) append(" · ").append(event.note)
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Card of one task: title, owner, priority, deadline; expands into the moves and the editor. */
@Composable
private fun TaskCard(
    task: Task,
    holder: String?,
    onMove: (String) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onAction: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val status = TaskStatuses.canonical(task.status)
    // Последний отчёт — объект, а не строка чата: карточка показывает версию, вердикт и текст.
    val report by produceState<TaskReport?>(initialValue = null, task.taskId, task.updatedAt) {
        value = runCatching { TaskService.latestReport(task.taskId) }.getOrNull()
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }
    ) {
        Column(Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    task.title.ifBlank { task.taskId },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    priorityLabel(task.priority),
                    style = MaterialTheme.typography.labelSmall,
                    color = priorityTint(task.priority)
                )
            }
            Text(
                buildString {
                    append(task.assignee.ifBlank { "не назначен" })
                    dueText(task)?.let { append(" · ").append(it) }
                    append(" · ").append(TaskStatuses.label(status))
                    holder?.let { append(" · держит ").append(it) }
                    val updated = task.updatedAt.atZone(ZoneId.systemDefault())
                    append(" · ").append(updated.format(TIME_FMT))
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (expanded) {
                // Кнопки показывают только возможные шаги этой карточки, а не весь словарь
                // статусов: нажимать «готово» на черновике бессмысленно.
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    when (status) {
                        TaskStatuses.DRAFT, TaskStatuses.ASSIGNED ->
                            HubTextButton(onClick = { onAction("claim") }) { Text("Взять") }
                        TaskStatuses.ACCEPTED ->
                            HubTextButton(onClick = { onAction("start") }) { Text("В работу") }
                        TaskStatuses.IN_PROGRESS ->
                            HubTextButton(onClick = { onAction("report") }) { Text("Отчёт") }
                        TaskStatuses.REPORT, TaskStatuses.REVIEW -> {
                            HubTextButton(onClick = { onAction("accept") }) { Text("Принять") }
                            HubTextButton(onClick = { onAction("changes") }) { Text("Правки") }
                        }
                        else -> Unit
                    }
                    HubTextButton(onClick = onEdit) { Text("Изменить") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (status != TaskStatuses.IN_PROGRESS && status != TaskStatuses.DONE) {
                        HubTextButton(onClick = { onMove(TaskStatuses.IN_PROGRESS) }) { Text("в работу") }
                    }
                    if (status != TaskStatuses.DONE) {
                        HubTextButton(onClick = { onMove(TaskStatuses.DONE) }) { Text("готово") }
                    }
                    if (status != TaskStatuses.FAILED) {
                        HubTextButton(onClick = { onMove(TaskStatuses.FAILED) }) { Text("сбой") }
                    }
                    HubTextButton(onClick = onDelete) {
                        Text("Удалить", color = MaterialTheme.colorScheme.error)
                    }
                }
                report?.let { r ->
                    Text(
                        buildString {
                            append("отчёт v").append(r.version).append(" · ")
                            append(
                                when (r.status) {
                                    "ACCEPTED" -> "принят"
                                    "CHANGES" -> "нужны правки"
                                    else -> "на проверке"
                                }
                            )
                            append(" · ").append(r.agentId)
                            if (r.attachments.isNotBlank()) append(" · файлы: ").append(r.attachments)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        r.text.take(300),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TaskHistory(task.taskId)
            }
        }
    }
}

/** Create/edit dialog: title, owner (agent chips or free text), priority, deadline. */
@Composable
private fun TaskDialog(
    task: Task?,
    agents: List<AgentKey>,
    onDismiss: () -> Unit,
    onSave: (String, String, String, Long?) -> Unit
) {
    var title by remember { mutableStateOf(task?.title.orEmpty()) }
    var assignee by remember { mutableStateOf(task?.assignee.orEmpty()) }
    var priority by remember { mutableStateOf(task?.priority ?: "normal") }
    var dueText by remember {
        mutableStateOf(
            task?.dueAt?.let {
                Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())
                    .toLocalDate().toString()
            }.orEmpty()
        )
    }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (task == null) "Новая задача" else "Задача ${task.taskId}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("название") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Кто отвечает", style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    HubTextButton(onClick = { assignee = "" }) {
                        Text(if (assignee.isEmpty()) "• не назначен" else "не назначен")
                    }
                    HubTextButton(onClick = { assignee = "human" }) {
                        Text(if (assignee == "human") "• человек" else "человек")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    agents.take(3).forEach { agent ->
                        HubTextButton(onClick = {
                            assignee = agent.agentId
                        }) {
                            val name = agent.displayName.ifBlank { agent.agentId }
                            Text(if (assignee == agent.agentId) "• $name" else name)
                        }
                    }
                }
                OutlinedTextField(
                    value = assignee,
                    onValueChange = { assignee = it },
                    label = { Text("id агента вручную") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Приоритет", style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    PRIORITIES.forEach { (value, label) ->
                        HubTextButton(onClick = { priority = value }) {
                            Text(if (priority == value) "• $label" else label)
                        }
                    }
                }
                OutlinedTextField(
                    value = dueText,
                    onValueChange = { dueText = it },
                    label = { Text("срок ГГГГ-ММ-ДД (пусто — без срока)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = {
            HubTextButton(onClick = {
                val due = dueText.trim().let { text ->
                    if (text.isEmpty()) {
                        null
                    } else {
                        val date = runCatching { LocalDate.parse(text) }.getOrNull()
                        if (date == null) {
                            error = "срок не разобран: нужен формат ГГГГ-ММ-ДД"
                            return@HubTextButton
                        }
                        date.atTime(23, 59).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    }
                }
                error = null
                onSave(title.trim(), assignee.trim(), priority, due)
            }) { Text("Сохранить") }
        },
        dismissButton = {
            HubTextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}
