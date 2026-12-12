package com.ridmark.agentbridgehub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ridmark.agentbridgehub.core.HubLog

/**
 * Raw hub journal: what the server, the agents and the model responder actually did.
 * It exists so a failure can be read instead of guessed — the screen shows the same entries
 * that are persisted to hub.log, and they can be selected-by-eye and copied out.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogsScreen(onBack: () -> Unit) {
    var version by remember { mutableStateOf(0) }
    var level by remember { mutableStateOf<String?>(null) }
    val line = { version; HubLog.lines(400) }()
    val shown = remember(version, level) {
        if (level == null) line else line.filter { it.contains(" $level ") || it.contains("[${level}]") }
    }
    val clipboard = LocalClipboardManager.current

    Scaffold(topBar = { TopAppBar(title = { Text("Логи хаба") }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { version++ }) { Text("Обновить") }
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(HubLog.lines(400).joinToString("\n"))) }) {
                    Text("Копировать")
                }
                OutlinedButton(onClick = { HubLog.clear(); version++ }) { Text("Очистить") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(null, "INFO", "WARN", "ERROR").forEach { l ->
                    FilterChip(selected = level == l, onClick = { level = l }, label = { Text(l ?: "Все") })
                }
            }
            Text(
                text = if (shown.isEmpty()) "Журнал пуст — событий ещё не было." else "Записей: ${shown.size}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(shown) { entry ->
                    Text(
                        text = entry,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = if (entry.contains("[ERROR]")) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            TextButton(onClick = onBack) { Text("‹ Назад") }
        }
    }
}
