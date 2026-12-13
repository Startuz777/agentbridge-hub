package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.ui.components.HubTextButton
import com.ridmark.agentbridgehub.AgentBridgeHubApplication
import com.ridmark.agentbridgehub.core.Planner
import com.ridmark.agentbridgehub.data.AgentKey
import com.ridmark.agentbridgehub.data.PlannerPrefs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * «Расписания» — внутренний планировщик хаба (Ф4).
 *
 * Расписание не будит систему: при работающей службе хаба тик раз в минуту проверяет сроки,
 * создаёт задачу на доске и отправляет агенту prompt. Здесь видно, что запланировано и когда
 * оно сработает — раньше расписания можно было завести только инструментом и увидеть лишь в API.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchedulesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as AgentBridgeHubApplication
    val scope = rememberCoroutineScope()
    var schedules by remember { mutableStateOf(PlannerPrefs.all()) }
    var agents by remember { mutableStateOf(emptyList<AgentKey>()) }
    var creating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun reload() {
        schedules = PlannerPrefs.all()
    }

    LaunchedEffect(Unit) {
        agents = runCatching { app.database().agentKeyDao().getAllAgentsFlow().first() }
            .getOrDefault(emptyList())
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Расписания") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Назад")
                    }
                },
                actions = {
                    IconButton(onClick = { creating = true }) {
                        Icon(Icons.Default.Add, contentDescription = "Добавить")
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (message != null) {
                Text(
                    message!!,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                "Служба хаба раз в минуту проверяет сроки: создаёт задачу на доске и отправляет " +
                    "агенту запрос. Без включённой службы расписания не срабатывают.",
                modifier = Modifier.padding(horizontal = 12.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (schedules.isEmpty()) {
                Text(
                    "Пока пусто. Нажмите «+», выберите агента и напишите, что он должен делать.",
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            LazyColumn(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                items(schedules, key = { it.id }) { schedule ->
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        schedule.agentId,
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        "каждые ${schedule.everyMinutes} мин · " +
                                            "следующий ${formatTime(schedule.nextRunAt)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = schedule.enabled,
                                    onCheckedChange = { on ->
                                        PlannerPrefs.setEnabled(schedule.id, on)
                                        reload()
                                    }
                                )
                                IconButton(onClick = {
                                    PlannerPrefs.remove(schedule.id)
                                    reload()
                                    message = "Расписание удалено"
                                }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Удалить")
                                }
                            }
                            Text(schedule.prompt, style = MaterialTheme.typography.bodyMedium)
                            if (schedule.lastStatus.isNotBlank()) {
                                Text(
                                    "последний запуск ${formatTime(schedule.lastRunAt)}: ${schedule.lastStatus}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            HubTextButton(onClick = {
                                PlannerPrefs.runNow(schedule.id)
                                scope.launch {
                                    // tick() returns Unit, so the only honest signal is whether it
                                    // threw: the database may be closed while the service is down.
                                    val ran = runCatching { Planner.tick(app.database()) }.isSuccess
                                    reload()
                                    message = if (ran) {
                                        "Запущено сейчас — задача появится на доске"
                                    } else {
                                        "Служба хаба не запущена — включите её в шапке"
                                    }
                                }
                            }) {
                                Text("Выполнить сейчас")
                            }
                        }
                    }
                }
                if (schedules.isNotEmpty()) {
                    item { Spacer(Modifier.size(24.dp)) }
                }
            }
        }
    }

    if (creating) {
        ScheduleDialog(
            agents = agents,
            onDismiss = { creating = false },
            onSave = { agentId, prompt, every ->
                PlannerPrefs.add(agentId, prompt, every)
                creating = false
                reload()
                message = "Расписание создано: раз в $every мин"
            }
        )
    }
}

@Composable
private fun ScheduleDialog(
    agents: List<AgentKey>,
    onDismiss: () -> Unit,
    onSave: (String, String, Int) -> Unit
) {
    var agentId by remember { mutableStateOf(agents.firstOrNull()?.agentId ?: "") }
    var prompt by remember { mutableStateOf("") }
    var every by remember { mutableStateOf("30") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новое расписание") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Агент", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    agents.take(3).forEach { agent ->
                        FilterChip(
                            selected = agent.agentId == agentId,
                            onClick = { agentId = agent.agentId },
                            label = { Text(agent.agentId.take(12)) }
                        )
                    }
                    if (agents.isEmpty()) Text("нет агентов", style = MaterialTheme.typography.labelSmall)
                }
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("Что делать") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = every,
                    onValueChange = { every = it.filter { c -> c.isDigit() }.take(4) },
                    label = { Text("Раз в N минут (мин. 5)") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            HubTextButton(
                onClick = {
                    val minutes = every.toIntOrNull() ?: 30
                    onSave(agentId, prompt, minutes)
                },
                enabled = agentId.isNotBlank() && prompt.isNotBlank()
            ) { Text("Создать") }
        },
        dismissButton = { HubTextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

private val PLANNER_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM HH:mm")

private fun formatTime(millis: Long): String {
    if (millis <= 0L) return "—"
    return Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(PLANNER_TIME)
}
