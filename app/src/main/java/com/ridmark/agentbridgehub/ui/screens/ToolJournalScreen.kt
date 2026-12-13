package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import android.content.Intent
import android.provider.Settings
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.ui.components.HubOutlinedButton
import com.ridmark.agentbridgehub.ui.components.HubTextButton
import com.ridmark.agentbridgehub.core.ToolCallJournal
import com.ridmark.agentbridgehub.core.tools.ApprovalGate
import com.ridmark.agentbridgehub.data.ToolsPrefs
import com.ridmark.agentbridgehub.ui.components.formatTimestamp
import kotlinx.coroutines.launch

/**
 * «Настройки → Журнал инструментов» (Ф0).
 *
 * Shows the rows the single helper [ToolCallJournal] writes: who called what, with which
 * arguments, what came back, how long it took and whether it failed. The screen says out loud
 * what the journal is and is not: until Ф1 (the tool registry) the only real tool calls are the
 * bridge dispatches (`POST /bridges/execute` → Termux / Shizuku / Tasker), so an empty journal
 * means «ничего не вызывали», not «функция не работает».
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolJournalScreen(onBack: () -> Unit) {
    val entries by remember { ToolCallJournal.recentFlow() }.collectAsState(initial = emptyList())
    val pending by ApprovalGate.pending.collectAsState()
    val context = LocalContext.current
    var toolsEnabled by remember { mutableStateOf(ToolsPrefs.enabled()) }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }

    Scaffold(topBar = { TopAppBar(
                title = { Text("Журнал инструментов") },
                navigationIcon = {
                    // Кнопка «назад» видна всегда, а не только в конце прокрутки.
                    IconButton(onClick = onBack) {
                        Text("‹", style = MaterialTheme.typography.titleLarge)
                    }
                }
            ) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Инструменты включены", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "агент может вызывать shell.exec / fs.* / http.* / memory.* / hub.status; " +
                            "опасный вызов ждёт вашего подтверждения",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = toolsEnabled,
                    onCheckedChange = {
                        toolsEnabled = it
                        ToolsPrefs.setEnabled(it)
                        status = if (it) "Инструменты включены" else "Инструменты выключены"
                    }
                )
            }
            HubTextButton(onClick = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                status = "Открыты настройки доступности — включите «AgentBridge Hub»"
            }) { Text("Android-инструменты: включить службу доступности") }
            if (pending.isNotEmpty()) {
                Text(
                    "Ждут решения: ${pending.size} — подтверждение действует только на один вызов",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 6.dp)
                )
                pending.take(4).forEach { item ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        ),
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                    ) {
                        Column(Modifier.padding(9.dp)) {
                            Text(
                                "${item.tool} · ${item.actor}",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                item.args,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                HubTextButton(onClick = {
                                    if (ApprovalGate.approve(item.id)) status = "Подтверждено: ${item.tool}"
                                }) { Text("Подтвердить") }
                                HubTextButton(onClick = {
                                    if (ApprovalGate.deny(item.id)) status = "Отклонено: ${item.tool}"
                                }) { Text("Отклонить") }
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.fillMaxWidth()) {
                HubOutlinedButton(onClick = {
                    val text = entries.joinToString("\n") { e ->
                        buildString {
                            append(formatTimestamp(e.createdAt))
                            append(" · ")
                            append(e.tool)
                            append(" · ")
                            append(if (e.success) "OK" else "ОШИБКА")
                            append(" · ")
                            append(e.durationMs)
                            append(" мс · ")
                            append(e.actor)
                            append(" · ")
                            append(e.argsJson)
                            append(" → ")
                            append(e.error ?: e.resultSummary)
                        }
                    }
                    clipboard.setText(AnnotatedString(text.ifBlank { "Журнал пуст." }))
                    status = "Скопировано записей: ${entries.size}"
                }) { Text("Копировать") }
                HubOutlinedButton(onClick = {
                    scope.launch {
                        val removed = ToolCallJournal.clear()
                        status = "Журнал очищен: удалено $removed"
                    }
                }) { Text("Очистить") }
            }
            Text(
                text = status ?: if (entries.isEmpty()) {
                    "Журнал пуст — ни один инструмент ещё не вызывался. " +
                        "До Ф1 журнал пополняется вызовами мостов (Termux / Shizuku / Tasker)."
                } else {
                    "Записей: ${entries.size} · новые сверху"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 6.dp)
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(entries, key = { it.id }) { entry ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(9.dp)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = entry.tool,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (entry.success) "успех" else "ошибка",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (entry.success) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    }
                                )
                            }
                            Text(
                                text = "кто: " + entry.actor.ifBlank { "—" } +
                                    " · " + entry.durationMs + " мс" +
                                    " · " + formatTimestamp(entry.createdAt) +
                                    (if (entry.projectId.isBlank()) "" else " · проект " + entry.projectId),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (entry.argsJson.isNotBlank()) {
                                Text(
                                    text = "аргументы: " + entry.argsJson,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = (entry.error ?: entry.resultSummary).ifBlank { "—" },
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = if (entry.error != null) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
