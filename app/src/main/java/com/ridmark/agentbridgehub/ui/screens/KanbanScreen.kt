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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.data.Task
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * Kanban of hub tasks (Ф3 «рабочее пространство»).
 *
 * Columns are the statuses the database already keeps for a task; moving a card writes the new
 * status through the same DAO the orchestrator uses, so the board is a view and never a second
 * source of truth. A card expands to reveal the three moves.
 */
private data class BoardColumn(
    val status: String,
    val title: String,
    val tint: Color,
    val aliases: Set<String>
)

/**
 * The orchestrator writes RUNNING and COMPLETED, older rows may carry PENDING/DONE. Columns match
 * through aliases so no task disappears from the board just because of a status spelling; anything
 * unmatched still shows up in the last «Прочие» column instead of being hidden.
 */
private val BOARD = listOf(
    BoardColumn(
        "PENDING", "Ожидают", Color(0xFF64748B),
        setOf("PENDING", "QUEUED", "NEW", "TODO", "WAITING", "IDLE")
    ),
    BoardColumn(
        "ACTIVE", "В работе", Color(0xFF2563EB),
        setOf("ACTIVE", "RUNNING", "IN_PROGRESS", "WORKING", "BUSY")
    ),
    BoardColumn(
        "DONE", "Готово", Color(0xFF16A34A),
        setOf("DONE", "COMPLETED", "FINISHED", "OK", "SUCCESS")
    ),
    BoardColumn(
        "FAILED", "Ошибки", Color(0xFFDC2626),
        setOf("FAILED", "ERROR", "BLOCKED", "CANCELLED", "ABORTED")
    )
)

private val OTHER_COLUMN = BoardColumn("OTHER", "Прочие", Color(0xFF6B7280), emptySet())

private fun BoardColumn.matches(task: Task): Boolean =
    task.status.uppercase() in aliases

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
    var message by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Доска задач") },
                navigationIcon = { IconButton(onClick = onBack) { Text("‹") } }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
            if (tasks.isEmpty()) {
                Text(
                    "Задач нет: карточка появится, когда агент получит задачу.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp)
                )
                return@Column
            }
            val moveCard: (Task, String) -> Unit = { task, next ->
                scope.launch {
                    val dao = db?.taskDao()
                    if (dao == null) {
                        message = "База недоступна"
                    } else {
                        val changed = dao.updateStatus(task.taskId, next, Instant.now())
                        message = if (changed > 0) {
                            "${task.taskId} → $next"
                        } else {
                            "Статус ${task.taskId} не изменён"
                        }
                    }
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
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
                        TaskCard(task) { next -> moveCard(task, next) }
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
                        TaskCard(task) { next -> moveCard(task, next) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskCard(task: Task, onMove: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clickable { expanded = !expanded },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(10.dp)) {
            Text(task.taskId, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                "проект: ${task.projectId.ifBlank { "—" }} · ${shortTime(task.updatedAt)} · ${task.status}",
                style = MaterialTheme.typography.bodySmall
            )
            if (expanded) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    listOf("PENDING", "ACTIVE", "DONE", "FAILED").forEach { status ->
                        if (status != task.status.uppercase()) {
                            TextButton(onClick = { onMove(status) }) { Text(status.lowercase()) }
                        }
                    }
                }
            }
        }
    }
}

private fun shortTime(instant: Instant): String =
    DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(ZoneId.systemDefault()).format(instant)
